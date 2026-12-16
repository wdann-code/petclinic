# Day 5：Spring 事务实验（进行中）

日期：2026-12-14，Asia/Hong_Kong。Day 5 开发与实验完成，等待知识考核；不代表并发安全验收。

## 已完成的学习与实现

- 已审查两个 Service、Repository、异常处理器及现有 MySQL 测试的事务边界；现有数据库测试主要使用外层自动回滚事务。
- 学习者独立实现 `TransactionExperimentHelper.writeThenFail`、`writeTwoThenFail`，并编写异常及数据库计数断言。
- Codex 提供 Spring 测试配置、代理/无外层事务断言、独立查询事务和精确标记清理；修正遗留 fail 占位、变量大小写、未初始化标记和查询错误标记的问题。
- Codex 实现受检异常默认提交与 rollbackFor 回滚对照。
- Codex 新增测试辅助 Bean `TransactionParticipant.java`，实现跨 Bean REQUIRED 传播实验；内层状态确认 isNewTransaction=false，正常返回后外层再抛异常。
- Day 5 新增文件：本报告及测试目录 appointment 下的 `TransactionExperimentHelper.java`、`TransactionParticipant.java`、`TransactionExperimentMySqlTests.java`、`AppointmentCommittedMySqlTests.java`；更新 ARCHITECTURE、PROGRESS 和 INTERVIEW。未修改正式业务 API，未提交或暂存，保留已有 VisitController 等修改。

## 实验边界与结果

### 当前正式代码的事务配置审查

| 方法 | 配置 | 边界 |
| --- | --- | --- |
| ScheduleService.createSchedule | @Transactional，默认 REQUIRED | 校验、查询、保存排班 |
| ScheduleService.findSchedules | @Transactional(readOnly=true) | 医生检查与排班查询 |
| AppointmentService.createAppointment | @Transactional，默认 REQUIRED | 宠物/排班查询、业务预检查、保存 |
| AppointmentService.findAppointment | @Transactional(readOnly=true) | 预约查询 |
| AppointmentService.cancelAppointment | @Transactional，默认 REQUIRED | 读取、校验、条件更新、重新查询 |
| AppointmentService.completeAppointment | @Transactional，默认 REQUIRED | 读取、校验、条件更新、重新查询 |
| AppointmentRepository.updateStatusIfCurrent | @Transactional、@Modifying(flushAutomatically=true, clearAutomatically=true) | 参与 Service 事务；无外层事务时自行开启 |

边界以经过 Spring 代理为前提；有外层 REQUIRED 事务时加入外层，并不在 Service 返回时自行提交。继承的 Repository CRUD 具有默认事务配置，自定义查询没有逐个声明事务，目前由 Service 提供边界。

save 不等于提交；当前 BaseEntity 使用 IDENTITY，插入通常为了获取主键提前执行。saveAndFlush 显式同步待处理修改，也不等于提交。条件更新前 flush、更新后 clear，避免返回旧状态；clear 会让上下文中的其他实体也脱管。

数据库有效预约唯一索引错误由 AppointmentApiExceptionHandler 在 HTTP 层匹配 DataIntegrityViolationException 原因链中的 Hibernate ConstraintViolationException、MySQL 1062 和索引名，转换为 409；其他完整性错误为通用 500。Service 不捕获这些异常，当前两个 Service 未发现自调用事务方法或吞异常。readOnly 是只读意图及优化配置，不是绝对禁止写入的保证。

### 实验验证

测试类使用完整 Spring 上下文、mysql Profile，无测试级 @Transactional；注入真实 Spring 管理的实验 Bean，并断言其为 AOP 代理及调用前无活动事务。实验使用 JdbcTemplate 与当前事务管理器管理的同一数据源。查询和清理使用 REQUIRES_NEW TransactionTemplate。

| 实验 | 预期 | 实际结果（清理前独立查询） |
| --- | --- | --- |
| 单次写入后 RuntimeException | 回滚 | 记录数 0 |
| 两次合法写入后 RuntimeException | 两次都回滚 | first=0、second=0 |
| 写入后 IOException，默认 @Transactional | 提交，异常仍传播 | 记录数 1 |
| 写入后 IOException，rollbackFor=IOException.class | 回滚 | 记录数 0 |
| 外层写 A、跨 Bean REQUIRED 写 B，内层正常返回，外层抛 RuntimeException | 共同回滚 | outer=0、inner=0 |
| 外层写 A、跨 Bean REQUIRES_NEW 写 B，内层提交，外层抛 RuntimeException | A 回滚，B 保留 | outer=0、inner=1 |
| 外层写 A、this 自调用标注 REQUIRES_NEW 的方法写 B，外层抛异常 | 内层注解绕过代理，A/B 共同回滚 | 相同 MySQL connection_id；outer=0、inner=0 |
| 跨 Bean REQUIRED 抛 RuntimeException，外层捕获并返回 | 提交时报告 rollback-only | UnexpectedRollbackException；outer=0、inner=0 |
| 调用真实 AppointmentService 创建预约，正常返回 | 在新事务中读到已提交预约 | 1 条 BOOKED，pet、schedule 和生成列匹配 |
| 已提交预约后强制预检查漏判，重复请求 | 唯一索引拒绝，HTTP 409，原记录保留 | 409；新事务中仍仅有原 BOOKED 记录 |

每个测试生成长度不超过 30 的随机标记，先确认不存在；清理仅匹配本次 first_name 标记和 last_name=TxTest。@AfterEach 在独立事务中清理，再通过新事务确认三个标记计数都为 0。不清空业务表。

预约提交实验先在独立事务中创建并提交随机标记的医生、类型、宠物和未来排班，再无外层测试事务地调用真实 Service 代理；返回后使用独立事务 JDBC 查询。唯一索引测试仅用 Spy 强制预检查漏判，SQL、异常和 HTTP 转换为真实链路；属于顺序实验。清理按本轮主键和关联约束删除，之后新事务逐项核对预约、排班、宠物、类型及医生均不存在。

捕获异常本身不一定造成 UnexpectedRollbackException：本例中，内层 REQUIRED 代理看到运行时异常并将共同事务标记 rollback-only，外层捕获后正常返回并试图提交，才在提交边界报告意外回滚。持久化异常后事务也可能处于不可提交状态，不应在同一事务里假定捕获即可继续成功。

## 执行证据

沿用缓存 Maven 3.9.16 和既有 Windows 加密 MySQL 凭据，不输出或存储明文密码。命令在已设置 MYSQL_USER/MYSQL_PASS 的进程内执行：

```powershell
& $maven -o '-Dspring-javaformat.includes=**/TransactionExperiment*.java' spring-javaformat:apply '-Dpetclinic.mysql.transactions=true' '-Dtest=TransactionExperimentMySqlTests' test
```

- 初次单次回滚：Surefire 1 项通过；PowerShell 将 Mockito 标准错误流警告作为错误处理，完整构建结束日志未收集，不计作脚本成功。
- 原子性轮：`target/day5-atomicity.log`，2 项通过、0 failures/errors/skipped，BUILD SUCCESS。
- 受检异常轮：`target/day5-checked-exceptions.log`，4 项通过、0 failures/errors/skipped，BUILD SUCCESS，2026-12-14 15:28:29 +08:00。不将多轮执行累计成不同测试数。
- REQUIRED 轮：`target/day5-required.log`，5 项通过、0 failures/errors/skipped，BUILD SUCCESS，2026-12-14 15:42:04 +08:00；格式化 includes 增加 `**/TransactionParticipant.java`，其余命令参数相同。清理后的独立查询全部为 0。
- REQUIRES_NEW 轮：`target/day5-requires-new.log`，6 项通过、0 failures/errors/skipped，BUILD SUCCESS，2026-12-14 15:51:26 +08:00；内层 isNewTransaction=true，清理前 outer=0/inner=1，清理后全部为 0。两个写入使用独立医生记录，无相互外键依赖。此轮方法与测试由 Codex 实现。
- 自调用轮：`target/day5-self-invocation.log`，7 项通过、0 failures/errors/skipped，BUILD SUCCESS，2026-12-14 16:03:32 +08:00；同类 this 调用共用 MySQL 连接且两条均回滚，与跨 Bean 调用 B 保留形成对照。清理后的全部标记计数为 0。此轮方法与测试由 Codex 实现。
- 正式 Service 提交与唯一索引轮：`target/day5-appointment-commit.log`，2 项通过，BUILD SUCCESS，清理核对全为 0。
- 最终选定回归：`target/day5-regression.log`，136 项、0 failures/errors/skipped，BUILD SUCCESS，2026-12-14 16:15:14 +08:00。包括 Mock Service/Controller 53 项、自动回滚 MySQL 37 项、真实提交 MySQL 10 项、原 Owner/Vet/H2 36 项；不包含全仓库所有测试。时间边界使用固定 Clock。
- 详细报告：`target/surefire-reports/`；target 内容可能被后续运行覆盖。

最终回归命令（变量与凭据提供方式同上）：

```powershell
& $maven -o '-Dspring-javaformat.includes=**/TransactionExperiment*.java,**/TransactionParticipant.java,**/AppointmentCommittedMySqlTests.java' spring-javaformat:apply '-Dpetclinic.mysql.mapping=true' '-Dpetclinic.mysql.transactions=true' '-Dtest=TransactionExperimentMySqlTests,AppointmentCommittedMySqlTests,AppointmentRestControllerTests,ScheduleRestControllerTests,AppointmentServiceTests,ScheduleServiceTests,AppointmentServiceMySqlTests,ScheduleServiceMySqlTests,AppointmentMySqlMappingTests,AppointmentApiMySqlTests,OwnerRestControllerTests,OwnerControllerTests,ClinicServiceTests,VetControllerTests,VetTests' test
```

## 风险、未覆盖与 Day 6

- 本阶段未发现必须修改的正式事务代码；未改变业务规则。排班重叠预检查仍无法保证并发安全，预约唯一索引只保证其约束范围；异常转换依赖 MySQL 错误码与索引名称。
- 未进行多线程竞争、隔离级别对照、死锁重试、进程重启持久性或所有数据库错误路径测试；不宣称并发安全验收。
- Day 6 可使用独立连接、同步屏障和可控固定时钟验证同排班竞争预约、排班重叠竞态、状态更新竞争；核对每个线程的响应及最终数据库状态，再讨论锁和隔离级别。不要复用外层自动回滚事务掩盖提交。
- Day 5 到此停止，等待知识考核，不自动进入 Day 6。
