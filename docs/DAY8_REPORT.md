# Day 8：Redis 与 Cache Aside 实验

日期：2026-12-21 至 2026-12-22（Asia/Hong_Kong）。Day 8 开发与所列选定实验完成；独立知识考核留给原学习对话。Day 7 知识成绩由用户提供为 68→90，Day 6 独立并发编程未考。本报告不把代码通过等同于独立知识考核通过。

## 环境和业务选择

- Spring Boot 4.1.0，Java 编译目标 17，实验运行 JDK 21.0.13；Spring Data Redis 4.1.0、Lettuce 7.5.2.RELEASE。
- Docker Desktop 4.103.0 / Docker Engine 29.10.2，Redis 服务端 7.4.12；专用开发容器发布在 `127.0.0.1:6379`。真实数据库 MySQL 8.4.13；另用隔离内存 H2 2.4.240 验证测试流程。凭据不记录在本报告或源码中。
- 选择基于 `VetRepository.findById` 的独立医生公开资料查询服务；DTO 不包含 JPA 实体。没有新增单医生 HTTP API，原页面和 API 保留。可预约排班变化更频繁；排班写入的医生锁、重叠当前读、预约唯一约束、条件更新和事务重试不由缓存决定。
- 原 `findAll` 列表方法已有 `@Cacheable("vets")`。独立上下文实测原 CacheManager 为 Caffeine；实验 Profile 显式保持 Caffeine，新的查询通过 `StringRedisTemplate` 单独读写 Redis。默认 Profile 不创建 Redis 实验 Bean。

## 约定和实现

- 仅显式激活 `redis-experiment` Profile 时创建服务和 Redis 连接；地址与凭据通过环境变量外置。缓存实验默认关闭。
- Key：`petclinic:day8:vet:public:v1:{id}`；Value：`VetPublicProfile` JSON，字段为 ID、firstName、lastName、specialties 名称列表；TTL 60 秒，仅为实验参数。
- 缓存命中返回反序列化 DTO；未命中调用 Repository，存在则映射并写入，不存在返回 `Optional.empty()` 且不缓存空值。读操作没有 HTTP 入口；异常降级与写入失效尚未实现。
- 用户先编写多版核心方法，经指导修正类型、Redis API、DTO 转换和返回值后完成。Codex 完成依赖、实验配置、DTO 和骨架、代码格式化、单元及集成测试。核心练习未记录实际计时，属于指导下完成，不称为完全独立实现。

## 真实命令与基础实验

用户对独立 Redis 开发容器执行 `PING`、`SET ... EX`、`GET`、`TTL`，观察 `PONG`、`OK`、虚构 Value、TTL 从 55 到 47 秒以及过期后 `(nil)`；早一轮观察到 `TTL=-2`。另用 `EXPIRE` 将 TTL 改为 60 秒后读到 54 秒；已有 Key 上 `SET ... NX` 返回 `(nil)`，原值未变；`DEL` 返回 1，随后读取 `(nil)`。只使用并清理本轮临时 Key，没有使用 FLUSHALL 或 FLUSHDB。

Spring Boot + Redis 连接测试写入独立随机 Key，读回虚构值，TTL 观测 59 秒，并只删除该 Key。首次 MySQL 对照启动时因遗漏关闭 Testcontainers 开关而等待拉取镜像，未作为结果；随后测试配置显式关闭 Testcontainers，使用已有开发 MySQL。

## 测试证据

用户在已配置进程级数据库凭据的 PowerShell 执行：

```powershell
.\mvnw.cmd -o `
  '-Dspring.profiles.include=mysql' `
  '-Dspring.docker.compose.enabled=false' `
  '-Dpetclinic.testcontainers.enabled=false' `
  '-DDAY8_EXPECT_DATABASE=MySQL' `
  '-Dpetclinic.redis.integration-test=true' `
  '-Dpetclinic.mysql.mapping=true' `
  '-Dpetclinic.mysql.transactions=true' `
  '-Dtest=VetPublicProfileIntegrationTests,ScheduleRetryMySqlTests,ScheduleConcurrencyMySqlTests,ScheduleIsolationMySqlTests,AppointmentApiMySqlTests' `
  test 2>&1 | Tee-Object -FilePath target/day8-mysql-final-20261222.log
```

2026-12-22 16:45:20 +08:00 完成，**5 类 41 项、0 failures/errors/skipped，BUILD SUCCESS**，Maven 1 分 39 秒。真实缓存测试 1 项；另 40 项为 MySQL 排班隔离、并发、事务重试和预约 API 选定回归。日志中的 MySQL 1213 是隔离/重试测试有意触发的死锁，相关断言通过；不是本轮回归失败。参见 `target/day8-mysql-final-20261222.log` 和 `target/surefire-reports`，这些构建产物可能被清理或复用。

| 场景 | 样本数 | Repository `findById` 调用 | Hibernate 已准备 SQL 数 | 结果 |
| --- | ---: | ---: | ---: | --- |
| 无缓存基线：直接调用 Repository | 1 | 1 | 1 | 返回医生及专科 |
| 冷缓存，医生 A | 1 | 1 | 1 | 返回与基线一致的 DTO；TTL 59 秒 |
| 热缓存，医生 A | 1 | 0 | 0 | DTO 与基线一致 |
| 不同 ID，医生 B | 1 | 1 | 1 | 不同资料，两个 Key 均存在 |
| A 的 Key 过期后回源 | 1 | 1 | 1 | 返回一致 DTO 并重新设置 TTL |
| 不存在的 ID | 2 | 2 | 2 | 两次均为空，不缓存空值 |

上述六次服务请求实际拦截到 Redis `GET` 结果：**命中 1、未命中 5**；基线是直接 Repository 查询，不是同一 Service 的缓存关闭开关。每次服务调用各自经过事务代理，不用包围整项测试的事务，禁用 Hibernate 二级缓存；Repository 调用由 Spy 记录，SQL 使用 Hibernate `getPrepareStatementCount`，两者分别计数。热缓存 SQL 为 0 不等于已证明不占用数据库连接。Vet 专科为 EAGER 关联，本次夹具中查询观察到 1 条 SQL，不能推断所有数据或查询方式都只有一条。

初始 TTL 为 60 秒，测试读取 59 秒后人为调整为 2 秒，等待过期并验证回源；不称为自然等待 60 秒的业务测试。命中统计通过测试包装实际 Redis ValueOperations 的 GET 返回值获得，不是服务器全局指标。两名测试医生及专科按本轮生成 ID 创建、删除和核对；仅操作本轮确认不存在且写入的缓存 Key。H2 + 真实 Redis 的相同对照流程也通过，但不混同于 MySQL 证据。

另一次默认配置选定回归为 **11 类 104 项通过、0 failures/errors/skipped**，覆盖新增单元测试、原医生页面、预约、排班和重试单元/控制器测试；与上述 41 项是不同范围，不累加为统一全仓库结果。默认配置隔离测试确认不创建实验 Redis 模板或服务，现有 CacheManager 为 Caffeine。单元测试覆盖命中不调用 Repository、未命中写 DTO 与 TTL、无记录不缓存。

## 限制与 Day 9 风险

- 尚未实现数据库提交后失效，医生资料及专科变更的全部写入路径未覆盖；事务提交与失效失败、并发读写中的旧值竞争回填尚未验证。缓存可能返回旧数据，实验 Profile 继续默认关闭。
- Redis 连接失败、JSON 损坏等当前会向调用方传播，尚无故障降级或相关故障注入测试；空结果不缓存，反复查询不存在 ID 会回源。
- 单应用进程、少量顺序请求和特定夹具不是多实例、生产负载或性能压测；未测 QPS、吞吐、延迟收益、内存上限策略、分布式锁或多服务一致性。无缓存对照为直接 Repository 基线，不是同一服务实现的开关对照。
- 本轮没有验证对全部业务 API 的端到端 Redis 接入，也没有改变原医生列表缓存；未覆盖缓存穿透/击穿/雪崩的生产方案。

## 可用于简历的真实项目成果

在 PetClinic 中以实验 Profile 实现医生公开资料 Cache Aside 查询，使用 Spring Data Redis、版本化 Key、DTO JSON 和 TTL；通过 MySQL 8.4.13 + Redis 7.4.12 的受控对照，分别记录冷/热/过期回源及 SQL 次数，热缓存样本中 Repository 调用和 SQL 均为 0。由学习者在指导下编写核心查询；不能宣称生产部署、独立无提示完成或未经验证的性能提升。

## 面试可能追问的问题

1. 为什么选医生公开资料，而不是用缓存判定可预约排班或替代数据库悲观锁？
2. Caffeine 和 Redis 的部署、共享、网络成本及一致性差异是什么？为什么 `@Cacheable` 不必然使用 Redis？
3. Key 为什么带版本与 ID？DTO JSON 为什么比 JPA 实体更适合跨进程缓存？
4. 如何判断缓存命中、Repository 调用和真实 SQL 次数？为什么 EAGER 不代表固定一条 SQL？
5. TTL 为何不能单独保证更新后立即一致？提交后失效、竞争回填及 Redis 不可用分别有什么风险？
6. 为什么这次不缓存空值、有什么穿透风险？单条 Redis 命令原子性与 Redis/MySQL 跨服务原子性有何区别？

下一步：先在独立学习对话完成知识考核；Day 9 再研究提交后失效、竞争回填和故障降级，不自动进入 Day 9。
