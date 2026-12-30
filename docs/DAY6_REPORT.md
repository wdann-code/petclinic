# Day 6：MySQL 并发控制与业务正确性验证

计划日期：2026-12-15 至 2026-12-17，Asia/Hong_Kong。开发、选定回归及后续核心教学收尾记录于 2026-12-16，等待知识考核。核心安全不变量已有实测证据；原定独立计时练习未验收，不宣称全部教学要求达成。不同医生空范围竞争的死锁可用性限制仍存在，自动重试及部分 P1 后置，不宣称所有并发请求都能成功。

## 学习内容与分工

- 学员在讲解 ExecutorService、Callable、Future、CountDownLatch 后自行编写并补充两线程预约测试和异常分类。Codex 审查后，按学员明确要求修正剩余错误；属于指导下练习，不记为完全独立完成。实际练习分钟数未计时，不能宣称独立计时 10–15 分钟已经验收。
- 学员尝试实现医生锁 Repository，并修改 ScheduleService 调用顺序。初稿误用 READ，后改为 WRITE，两者都是乐观锁别名；Codex 修正为 PESSIMISTIC_WRITE，并审查实体名与导入。Service 调用采用此前讲解的骨架，不能记为完全独立设计。
- Codex 完成隔离测试辅助机制、确定性竞态、连接池及超时保护、修复后矩阵、旧快照回归、10 请求验收、重约、合法取消及 Repository 状态竞争、清理和文档。
- 已结合项目讲解四种隔离级别，脏读/不可重复读/幻读/丢失更新的区别，Check-Then-Act，MVCC/Undo/Read View 的基本关系，快照读/当前读，以及乐观/悲观和 S/X/记录/间隙/临键/意向锁。讲解过不等于学员已独立掌握或通过考核。
- flush 同步待写修改，不等于提交或刷新数据库快照；clear 让实体脱管，不重建 RR Read View。真实状态竞争实验观察到了这一差别。
- 学员要求继续开发并自行额外补隔离知识；完整 RC/RR 对照和深入锁观测后置。未进入 Redis。

### 后续教学收尾与证据边界

前期 Codex 提前实现了较多测试，学员指出这不符合学习驱动要求，之后改为小单元讲解、学员补断言和分析执行时序、单项实测。没有把已存在的完整代码视为学员独立实现，也没有重新计为一次完整开发验收。

- 学员补充医生锁持有期测试，理解在活动事务内暂停线程不会释放数据库锁，并将持锁方改为主动抛 RuntimeException；审查纠正后，真实测试验证回滚后新事务可重新取得锁。
- 学员补写预约竞态的观测断言和最终计数。已纠正 exists 应为 false、连接去重数量的 long 断言、appointments 表名及 SQL 拼写；真实预检查没有被强制伪造。
- 学员正确解释了独立事务结束释放锁、RR 旧快照漏检、区间重叠条件、状态竞争 affected=1/0、clear 不刷新 Read View、死锁与普通等待的区别。不同医生可并行、首尾相接应为两次成功、统一锁顺序等曾答错，经讲解纠正，不记为首次独立答对。
- Codex 按用户要求停止重复口头填空，串讲完整 Repository 实验并单项运行。学员反馈理解不等于闭卷考试通过，Day 6 尚无知识分数。
- 原定约 10–15 分钟独立并发测试编写未计时验收；排班方案有指导下尝试，没有证据证明完整独立设计实现。两项教学要求不勾选为完成。本轮按用户推进收尾的要求记录缺口，不再自行扩展代码或启动新阶段。

## 正式修改与锁方案

当前唯一正式排班创建入口为 ScheduleService.createSchedule，保留 REQUIRED 事务和原时间规则：

1. 校验时间参数。
2. VetRepository.findByIdForUpdate 通过 JPQL + PESSIMISTIC_WRITE 锁对应医生记录。
3. ScheduleRepository.findOverlappingIdsForUpdate 使用原生 SQL `select id ... limit 1 for update` 做重叠当前读。
4. 有重叠抛 BusinessConflictException；否则保存，锁在整个事务结束时释放。加入外层事务时，锁持有至外层结束。

医生锁作为同医生写入的共同协议，不采用所有医生共享的全局互斥锁。源码扫描确认当前正式排班写入只有这一入口。测试夹具和诊断 SQL 会刻意绕过 Service，不能作为生产协议示例；未来新增改期、更新医生、删除或其他写入路径时，须重新审查协议和多医生锁顺序。

**仅加医生锁仍不足**：真实 RR 外层事务先普通读取建立旧快照，另一独立事务创建并提交排班；外层 Service 随后取得医生锁，但普通重叠查询仍读旧快照，曾提交第二条重叠排班。因此新增重叠当前读，保留该回归。

不采用全局 SERIALIZABLE：它会扩大竞争，也不能省掉死锁处理。本次没有修改全局隔离级别、业务时间规则、事务传播或数据库结构；没有引入 Redis 或 @Version。精确唯一键只能限制完全相同的起止时间，不能表达任意区间排斥。

预约仍由生成列唯一索引负责最终防重。AppointmentApiExceptionHandler 仍只将原因链中 MySQL 1062 且指定 active_schedule_id 索引转换为 HTTP 409；死锁和锁超时未伪装成正常业务冲突。Service 层实验没有单独验证死锁的 HTTP 响应。

## 测试基础设施与环境

- Windows、Java 21.0.13、Java 17 编译目标、缓存 Maven 3.9.16、MySQL 8.4.13。
- 实际查询全局及所借会话隔离级别均为 REPEATABLE-READ；不据此宣称其他客户端所有会话都相同。
- 固定 Clock：2030-01-02 10:00，Asia/Hong_Kong。
- Hikari 最大连接数 10，并检查容量。10 工作线程运行时主线程不持有检查事务，也不在屏障期间额外借连接。
- 新公共测试上下文通过连接初始化 SQL，仅将该测试池会话的 innodb_lock_wait_timeout 设为 5 秒；未改服务器全局值。
- 测试无外层自动回滚事务；夹具先提交，每个工作线程调用真实 Spring Service 代理或显式 REQUIRES_NEW TransactionTemplate。
- 启动、关键阶段等待和线程终止均有时限。finally 释放门闩并关闭线程池；超过完成时限记为测试超时，线程未结束时拒绝清理并报告夹具主键。
- 结束后收集每个 Future 的实际返回或异常，分类业务冲突、指定唯一索引冲突、死锁 1213、锁等待超时 1205、NOWAIT 3572、测试超时及其他异常。
- 每轮随机标记和新主键限定夹具范围；新矩阵使用 10 个不同 Owner/Pet。这是不同请求资源，不是已实现认证的用户身份模型。
- 所有线程结束后再用独立事务核对最终记录；只清理本轮新医生的排班及相关预约、宠物、主人、类型和医生，之后逐项查询确认不存在。

## 真实结果

下表主要引用教学补充前的选定回归 `target/day6-final-regression.log`；修复前数据引用历史实验日志。后续单项复测见下节，不把多轮重复执行累计为不同测试数量。

| 场景 | 线程/同步位置 | 实际结果 | 最终数据库核对 |
| --- | --- | --- | --- |
| 同排班、不同 Owner/Pet | 2；Service 前统一启动 | 成功 1，唯一冲突 1 | 总数=1，BOOKED=1 |
| 同排班、不同 Owner/Pet | 10；Service 前统一启动 | 成功 1，业务预检冲突 1，唯一冲突 8，其他 0 | 总数=1，BOOKED=1，生成列匹配 |
| 确定性预约预检查竞态 | 2；真实存在性查询后、保存前 | 连接 511/512，活动事务中两次 exists=false；成功 1，唯一冲突 1 | BOOKED=1 |
| 取消后重约 | 2；新预约 Service 前启动 | 成功 1，唯一冲突 1 | 总数=2；原 CANCELLED=1，新 BOOKED=1；历史生成列 NULL |
| 不同排班预约 | 2；两次真实 INSERT 后、提交前 | 两个事务同时到达门闩，均成功 | 每个排班 BOOKED=1 |
| 合法取消请求 | 2；两次真实读 BOOKED 后、条件更新前 | 成功 1，业务冲突 1；返回 CANCELLED | 原记录 CANCELLED=1，生成列 NULL，无额外历史行 |
| Repository 竞争不同终态 | 2；显式 RR 独立事务，读 BOOKED 后同步 | 两次调用正常返回；affected 分别 1、0，和=1 | 本轮 CANCELLED 胜出，最终总数=1 |
| 同医生部分重叠，修复前 | 2；真实重叠查询后放行保存 | 成功 2，无异常 | 13:00–14:00 与 13:30–14:30 均提交，重叠对数=1 |
| 仅医生锁，已有旧快照 | 2 个独立连接；外层先普通读，内层提交后调用 Service | 第二次创建未被拒绝 | 新排班提交数=2，回归失败，证明确需当前读 |
| 同医生部分重叠，最终修复 | 2；第一事务持医生锁，第二事务尝试同锁后放行 | 成功 1，业务冲突 1 | 新排班=1，重叠对数=0 |
| 同医生完全相同 | 2；同上 | 成功 1，业务冲突 1 | 新排班=1，重叠对数=0 |
| 同医生首尾相接 | 2；同上 | 成功 2，无失败 | 新排班=2，重叠对数=0 |
| 不同医生相同时段 | 2；要求双方同时持有各自医生锁 | 成功 2，无失败 | 每个医生新排班=1 |
| Repository 返回后的锁持有期 | 2；持有方方法返回但事务未结束时 NOWAIT 争锁 | 争锁方 MySQL 3572；持有方提交后再争锁成功 | 锁跨 Repository 返回持续至提交 |
| 已有 RR 旧快照，最终修复 | 2 个独立连接；旧快照仍查到 0，Service 当前读检查 | 第二次创建被业务冲突拒绝 | 仅第一条排班提交 |
| 不同医生空范围死锁诊断 | 2；两个真实空范围当前读后再插入 | 成功 1，MySQL 1213 受害事务 1 | 总提交数=1，无非法重叠；可用性限制仍在 |

预约确定性实验的 Spy 不伪造 false：通过 Spring 为接口 Spy 配置的默认 Answer 委托真实 Spring Data 代理执行查询，再记录实际返回值及连接 ID，随后等待门闩。首版 callRealMethod 对接口方法失败，不能作为竞态证据；修正后 SQL 日志确认两条真实查询均执行。

修复后不再要求同医生两个事务都持锁通过预检查，否则会人为制造相互等待。当前同步点在医生锁获取处。修复前结果保留于日志，旧的“期望双写成功”用例已替换为正确性矩阵。

### 条件更新和 clearAutomatically

正式 Service 的取消和完成时间条件互斥，所以只用合法取消请求验证 Service 竞争；CANCELLED/COMPLETED 对打仅在 Repository 层实验，没有改业务时间规则。

两事务都先读 BOOKED，旧实体最初均受管理；条件 UPDATE 后旧实体均脱管，重查得到不同实例。胜者 affected=1，读到自己写入的终态和 NULL 生成列；败者 affected=0，因 RR 旧快照读到 BOOKED 和旧生成列值。历史回归为 CANCELLED 胜出，教学复测为 COMPLETED 胜出；不固定线程赢家，最后独立事务确认实际终态与赢家一致。clear 不刷新 Read View。

条件 UPDATE 将检查和写入合成一个数据库原子操作，按受影响行数决定胜负，维护 BOOKED 到终态的一次性转换。这一需求不必强行引入 @Version。两个 Repository 调用正常返回，不代表两次状态更新成功。

## 执行记录与回归

沿用 Windows 加密凭据，在运行进程内设置 MYSQL_USER/MYSQL_PASS，执行后清除。不输出密码，不提交临时凭据或 target 日志。

最终回归命令：

```powershell
& $maven -o '-Dpetclinic.mysql.mapping=true' '-Dpetclinic.mysql.transactions=true' '-Dtest=TransactionExperimentMySqlTests,AppointmentCommittedMySqlTests,AppointmentConcurrencyMySqlTests,ScheduleConcurrencyMySqlTests,AppointmentRestControllerTests,ScheduleRestControllerTests,AppointmentServiceTests,ScheduleServiceTests,AppointmentServiceMySqlTests,ScheduleServiceMySqlTests,AppointmentMySqlMappingTests,AppointmentApiMySqlTests,OwnerRestControllerTests,OwnerControllerTests,ClinicServiceTests,VetControllerTests,VetTests' test
```

修改的 Java 文件先执行 spring-javaformat:apply，未跳过编译、格式检查或测试。教学补充前的选定回归为 17 个测试类，**151 项、0 failures/errors/skipped，BUILD SUCCESS**；Maven 总耗时 **49.446 秒**，完成于 **2026-12-16 17:19:38 +08:00**。包括原 Day 4–5 相关测试、新并发用例和原 Owner/Vet/H2 功能，不代表全仓库所有测试。后续学员改动了锁持有期测试，单项验证通过；没有重新执行整套 151 项，不将历史结果冒充当前版本完整重跑结果。

### 教学阶段单项复测（2026-12-16）

| 测试方法 | 最新实际结果 | Maven 总耗时 / 日志 |
| --- | --- | --- |
| ScheduleConcurrencyMySqlTests#doctorLockSurvivesRepositoryReturnUntilTransactionEnds | 2 任务，持锁方主动抛异常回滚；争锁方 3572；回滚后新事务 NOWAIT 加锁成功；夹具清理归零 | 39.637s；target/day6-student-lock-rollback.log |
| AppointmentCommittedMySqlTests#uniqueIndexProtectsBookingAfterBothRealPrechecksReturnFalse | 连接 593/592，均活动事务且实际 exists=false；成功 1、指定唯一冲突 1、BOOKED=1；清理通过 | 38.712s；target/day6-learning-precheck-race.log |
| AppointmentConcurrencyMySqlTests#legalCancellationRequestsCompeteAfterBothReadBooked | 2 线程均实际读 BOOKED 后放行；成功 1、业务冲突 1；原记录 CANCELLED、生成列 NULL、记录数 1；清理归零 | 25.615s；target/day6-learning-legal-cancel.log |
| AppointmentConcurrencyMySqlTests#repositoryConditionalUpdateSelectsOnlyOneTerminalStateAndClearsEntities | 连接 612/613；取消 affected=0，完成 affected=1；旧对象均 BOOKED 且脱管，新实例重读分别 BOOKED/COMPLETED；独立事务确认 COMPLETED、生成列 NULL、记录数 1；清理归零 | 25.602s；target/day6-learning-repository-status.log |

以上每次各运行 1 项，均 0 failures/errors/skipped、BUILD SUCCESS。锁回滚实验中 success=0、OTHER=1 是主动抛出的指定 RuntimeException，另一个失败为 LOCK_NOT_AVAILABLE，不是未知失败被忽略。Repository 实验 success=2 仅表示任务正常返回，实际更新成功次数为 1。

复现命令模板（先按既有策略注入进程测试凭据）：

```powershell
& $maven -o '-Dpetclinic.mysql.transactions=true' '-Dtest=AppointmentConcurrencyMySqlTests#repositoryConditionalUpdateSelectsOnlyOneTerminalStateAndClearsEntities' test
```

其余三项替换 `-Dtest` 为表中完整类名与方法名。预检查复测前曾因其他测试文件格式检查失败而未执行 SQL；仅格式化 ScheduleConcurrencyMySqlTests 后重跑通过，格式日志为 target/day6-learning-format.log。本次收尾仅更新文档，不重复执行数据库实验。

扩展测试分项：AppointmentCommittedMySqlTests 4 项（原 2 项加 2 项预约并发）、AppointmentConcurrencyMySqlTests 6 项、ScheduleConcurrencyMySqlTests 7 项。后者包含已知死锁诊断，不能把“测试通过”解释为两个空范围请求均成功。

主要日志：

- `target/day6-first-concurrency.log`：最初 3 项通过。
- `target/day6-concurrency-verified.log`：单项预约并发验证通过。
- `target/day6-deterministic-races.log`：首版接口 Spy 辅助机制导致 2 项失败，未完成实际查询，清理通过。
- `target/day6-deterministic-races-verified.log`：5 项通过，包含修复前缺陷；Maven 30.550s。
- `target/day6-doctor-lock-first-attempt.log`：测试泛型推断导致编译失败，未执行数据库测试。
- `target/day6-doctor-lock-snapshot-check.log`：6 项中旧快照回归失败，发现仅医生锁仍会双写；其余通过，清理归零。
- `target/day6-p0-validation.log`：当前读修复后 23 项通过，Maven 47.044s。
- `target/day6-schedule-gap-audit.log`：7 项通过，包含空范围死锁诊断，Maven 40.523s。
- `target/day6-final-regression.log`：最终 151 项通过，包含最终状态和清理记录。Surefire 明细在 target/surefire-reports，可能被后续运行覆盖。
- `target/day6-final-database-audit.log`：回归结束后全新只读 JDBC 事务再次核对 Day 6 标记，vets、owners、types、pets、schedules、appointments 六类夹具残留均为 0；未执行额外删除。

实验耗时用于记录复现成本。最终 10 请求竞争为 199ms，不能据此计算 QPS、吞吐量或性能提升；并发正确性测试不是性能压测。

## 实际修改文件

正式代码：

- `src/main/java/org/springframework/samples/petclinic/vet/VetRepository.java`
- `src/main/java/org/springframework/samples/petclinic/appointment/ScheduleService.java`
- `src/main/java/org/springframework/samples/petclinic/appointment/ScheduleRepository.java`

测试：

- `src/test/java/org/springframework/samples/petclinic/appointment/AppointmentCommittedMySqlTests.java`
- `src/test/java/org/springframework/samples/petclinic/appointment/ConcurrentMySqlTestSupport.java`（新增）
- `src/test/java/org/springframework/samples/petclinic/appointment/AppointmentConcurrencyMySqlTests.java`（新增）
- `src/test/java/org/springframework/samples/petclinic/appointment/ScheduleConcurrencyMySqlTests.java`（新增）
- `src/test/java/org/springframework/samples/petclinic/appointment/ScheduleServiceTests.java`（创建入口的 Mock 改用加锁查询）

文档：本报告（新增），`docs/PROGRESS.md`、`docs/ARCHITECTURE.md`、`docs/INTERVIEW.md`。

用户批准的 Day 4–5 阶段提交为 `7f4d634`。Day 6 变更尚未提交；已有 VisitController 暂存改动保留，未混入本次业务修改。没有修改敏感配置或 DDL。

## 未解决事项与 Day 7 建议

1. **已复现的空范围死锁可用性债务**：RR 下不同医生的空范围检查可能持有同一索引间隙锁，后续插入死锁。数据安全不变量保持，但其中一个合法请求失败。当前未实现事务外有限重试、重试耗尽响应或死锁 HTTP 专项验收，不能归为正常 409。已有排班的不同医生并行用例通过，不代表所有不同医生请求都无竞争。
2. Day 7 优先评估减小范围锁影响，以及回滚后在新事务中有限重试。不能在已失败或 rollback-only 的同一事务里重试；须评估重试边界、次数、外层事务及幂等。RC + 医生锁可作候选对照，但必须处理加入外层 RR 的边界，不能只换一个注解就宣称解决。
3. 独立连接 RC/RR 完整对照、锁等待超时专项实验和深入 performance_schema 观测未完成。RR 旧快照、NOWAIT 和死锁已有实验，不等于完整 P1 完成。
4. 当前仅覆盖单应用进程内的真实线程/数据库事务。未验收多应用实例、跨进程网络请求、长时间随机压力或所有数据库异常链版本。
5. 未来新增排班写入必须遵守锁协议；多医生操作须审查锁顺序。原生当前读依赖 MySQL，默认 H2 新业务表支持仍未补齐。
6. 无认证授权和生产级重试/限流。不同 Owner/Pet 夹具不等于真实用户授权验收。
7. 学员尝试和 Codex 修正已区分，独立练习未计时。若严格要求计时，可在考核前补一次 10–15 分钟独立重写，不能把指导练习冒充计时验收。

Day 6 到此停止，等待知识考核。不自动进入 Day 7 或 Redis。
