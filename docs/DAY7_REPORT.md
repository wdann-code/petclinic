# Day 7：并发优化、事务重试与第一阶段工程验收

计划日期：2026-12-18，Asia/Hong_Kong。Day 7开发与第一阶段工程验收完成，等待独立知识考核。最终22类、209项选定回归全部通过，独立只读数据库审计通过。独立计时和完全独立编程没有验收，不将开发通过等同于全部学习要求达成。未启动Day 8。

## 已验证的隔离对照

用户在配置了进程数据库凭据的 PowerShell 执行，Codex 读取实际日志核对：

| 场景 | 轮数 | 每轮结果 | 最终状态 |
| --- | --- | --- | --- |
| RR，不同医生空范围当前读后同步插入 | 5 | success=1，deadlocks=1，其他=0 | 新排班1条，无非法重叠 |
| RC，同一数据构造/线程数/同步点 | 5 | success=2，deadlocks=0，其他=0 | 新排班2条，无非法重叠 |
| RC，同医生部分重叠 | 5 | success=1，业务冲突1 | 新排班1条，重叠对数0 |
| RC，同医生首尾相接 | 5 | success=2，无失败 | 新排班2条，重叠对数0 |
| REQUIRED 声明 RC 加入外层 RR | 1 | 独立调用RC；加入后内外层均RR | 独立写入保留，加入外层的写入回滚 |

日志 `target/day7-isolation-complete.log`：21 tests，0 failures/errors/skipped，BUILD SUCCESS，测试类耗时24.71秒。每轮工作线程记录连接ID、JDBC隔离常量及会话隔离级别；夹具先提交，结束后独立核对并清理归零。没有更改服务器全局隔离级别，没有根据五轮数据推算性能提升或普遍死锁概率。历史原诊断复跑见 `target/day7-rr-baseline-rerun.log`：1项通过、1成功1真实1213、提交1条、清理归零；首次失败日志为1045登录失败，未执行并发实验。

## 确认采用的方案

用户确认方案 A：创建排班 Controller → ScheduleRetryService（NEVER，拒绝外层事务）→ 原 ScheduleService 的事务代理（REQUIRED，新事务RC）→ 完整排班业务。每次尝试覆盖医生锁、重叠当前读、保存和提交。退避发生在代理调用结束、失败事务清理之后。直接调用原 Service 加入外层 RR 的组合语义保留，不使用无条件 REQUIRES_NEW 隐藏原子性变化。

最多三次总尝试；仅重试明确识别的1213/40001。退避20–30ms、40–50ms，可注入等待策略；中断恢复标记后停止。业务冲突、唯一冲突、1205、未知异常和未知提交结果不自动重试。耗尽/中断映射通用503；识别的原始死锁/锁超时也不伪装成409；其他完整性异常和未知运行时异常提供通用500。指定有效预约唯一索引1062仍为409。

## 学习者与 Codex 分工

用户完成两版核心循环草稿。初稿存在未定义cause、受检中断未处理、非重试异常错误包装、末次仍等待等问题；二稿修正部分分支，但提前递增导致尝试不足，且正常等待后误设中断标记。Codex 先反馈，再按用户明确要求直接修正，加入第三次可成功、中断及不重试分类的验收。没有将最终版本标记为完全独立完成。建议练习时长10–15分钟，实际分钟数未记录，不声称完成了独立计时验收。

Codex 完成对照测试基础设施、异常分类、可替换退避、异常类型、循环最终修正、API接入与响应分类、测试边界适配和后续事务实验入口。用户运行真实MySQL对照并参与分析；没有用用户“理解了”的反馈代替闭卷考核。

## 测试证据

`target/day7-retry-review-final.log`：27项单元测试通过（循环12、分类11、退避4），0 failures/errors/skipped，Maven22.424秒。此版本尚未接入API。分类和循环用Mock，无真实SQL死锁；不能证明数据库恢复。

当前新增两项模拟事务管理器的AOP测试，专门验证提交阶段异常能到达协调层、未知提交结果不重试；它们仍是Mock证据。创建排班API已接入重试，旧API测试改为提交夹具、逐请求事务和独立清理。首次API单元回归73项中有2项测试重新设桩时触发了上一次异常；已改用不会执行旧桩的willThrow方式。修复后的 `target/day7-api-unit-verified.log` 记录73项全部通过、0 failures/errors/skipped，Maven27.475秒，2026-12-18 16:40:44 +08:00结束：AppointmentRestControllerTests 21、ScheduleRestControllerTests 16、ScheduleServiceTests 7、ScheduleRetryServiceTests 14、ScheduleRetryPolicyTests 11、ExponentialScheduleRetryBackoffTests 4。

已执行命令（使用缓存Maven，离线；未连接MySQL）：

```powershell
& $maven -o '-Dtest=ScheduleRetryServiceTests,ScheduleRetryPolicyTests,ExponentialScheduleRetryBackoffTests,ScheduleRestControllerTests,AppointmentRestControllerTests,ScheduleServiceTests' test
```

`target/day7-real-transactions.log`：用户执行后Codex读取核对，40项全部通过，0 failures/errors/skipped，Maven56.644秒，2026-12-18 16:43:19 +08:00结束。AppointmentApiMySqlTests 7项、ScheduleConcurrencyMySqlTests 7项、ScheduleIsolationMySqlTests 21项、ScheduleRetryMySqlTests 5项。真实结果如下：

| 场景 | 实际证据 | 最终核对 |
| --- | --- | --- |
| API创建排班 | HTTP201，真实RC事务已提交 | 独立查询新排班1条 |
| RC真实死锁恢复 | 1次回滚、2次提交、3次事务尝试；受害医生517首次连接683回滚，后续重用连接683但使用新事务上下文 | 两合法请求成功；新排班2条、重叠0、探针0 |
| 回滚与等待顺序 | BACKOFF回调中rollbackComplete=true，transactionResourcesBound=false | 失败事务探针记录已不存在 |
| 真实1213耗尽 | 测试上限1，受害者失败、幸存者提交 | 幸存排班1条、受害者探针0、无非法重叠 |
| 真实1205 | businessAttempts=1、没有调用等待或重试；Spring事务状态为回滚 | 新排班0条、先前探针写入0条 |
| 已有外层事务 | NEVER在业务SQL前拒绝 | 新排班0条 |

全部用例完成后夹具清理核对归零。死锁实验在测试中额外获取另一医生锁、写入临时探针行，第一次后不再使用屏障，生产业务没有反序多医生协议。它与原RR空范围诊断分别报告，不混称同一个锁场景。数据库恢复调用真实事务Service；503的错误响应形状另由模拟Service的MockMvc验收，不能称为真实网络503故障测试。

```powershell
& $maven -o '-Dpetclinic.mysql.transactions=true' '-Dpetclinic.mysql.mapping=true' '-Dtest=ScheduleRetryMySqlTests,ScheduleConcurrencyMySqlTests,ScheduleIsolationMySqlTests,AppointmentApiMySqlTests' test
```

耗尽数据库实验将测试策略临时设为1次，便于不固定MySQL受害者地验收真实失败事务无残留；正式配置仍是3次，其完整次数边界由单元测试验收。等待策略替换为Mock以观察事务结束时机，1213/1205由实际MySQL产生，不由Mock抛出。

### 当前版本最终统一回归

用户在已有进程凭据的PowerShell执行临时入口 `& .\target\day7-acceptance.ps1 -Maven $maven`；Codex读取三个实际日志核对。脚本重新运行Day 6原17个选定类加Day 7五个新增类，并检查本轮Surefire报告数量和时效，结果为**22类、209项、0 failures、0 errors、0 skipped，BUILD SUCCESS**。Maven耗时**1分25秒**，结束于**2026-12-18 17:07:41 +08:00**。这不是全仓库测试，也不是将历史27、73、40等多轮数量累加；Day 6历史151项不再冒充当前版本结果。

| 当前测试组 | 类数 | 本轮测试数 |
| --- | --- | --- |
| Owner/Vet原有功能及H2数据层 | 5 | 36 |
| Appointment Service与REST单元 | 2 | 33 |
| Schedule Service与REST单元（含新增503/500路径） | 2 | 23 |
| MySQL映射、Service与完整API | 4 | 37 |
| 事务传播/回滚实验与提交测试 | 2 | 12 |
| Day 6预约/排班并发 | 2 | 13 |
| Day 7 RC/RR与REQUIRED加入对照 | 1 | 21 |
| 重试循环、异常分类、退避单元 | 3 | 29 |
| Day 7真实MySQL重试与回滚 | 1 | 5 |
| 合计 | 22 | 209 |

实际Maven命令如下，先按既有方式在进程中设置MYSQL_USER/MYSQL_PASS，不写入口令：

```powershell
& $maven -o '-Dpetclinic.mysql.mapping=true' '-Dpetclinic.mysql.transactions=true' '-Dtest=TransactionExperimentMySqlTests,AppointmentCommittedMySqlTests,AppointmentConcurrencyMySqlTests,ScheduleConcurrencyMySqlTests,AppointmentRestControllerTests,ScheduleRestControllerTests,AppointmentServiceTests,ScheduleServiceTests,AppointmentServiceMySqlTests,ScheduleServiceMySqlTests,AppointmentMySqlMappingTests,AppointmentApiMySqlTests,OwnerRestControllerTests,OwnerControllerTests,ClinicServiceTests,VetControllerTests,VetTests,ScheduleIsolationMySqlTests,ScheduleRetryMySqlTests,ScheduleRetryServiceTests,ScheduleRetryPolicyTests,ExponentialScheduleRetryBackoffTests' test
```

最终日志再次保留以下证据：旧RR普通查询仍可读到重叠数0，但Service当前读拒绝第二条非法排班；原RR空范围诊断一成功一1213，绕过重试层；RC真实反序锁冲突回滚后以新事务恢复，两请求成功；1205不重试且先前写入回滚；测试上限1次的真实耗尽无受害者探针残留。预约预检查竞态、并发防重、状态affected=1/0、锁持有期及回滚释放均在原选定类中重新通过。

### 最终独立只读数据库核对

Maven退出后，脚本以全新JDBC连接开启只读事务，读取已知Day 4 API、Day 5提交/事务实验、Day 6/7并发夹具的专用标记，不执行删除或DDL。实际MySQL为8.4.13，全局与该全新会话隔离级别均REPEATABLE-READ；业务RC只作用于相应事务，没有修改全局级别。

| 审计项目 | 实际结果 |
| --- | --- |
| vets / owners / types / pets / schedules / appointments 已知夹具残留 | 六类均0 |
| 同一排班存在多条BOOKED的分组数量 | 0 |
| active_schedule_id与BOOKED生成规则不一致的记录 | 0 |
| active_schedule_id单列唯一索引 | 1 |
| 只读事务 | PASS，正常结束，无数据修改 |

夹具核对按专用名称/标记限定，不表示数据库中没有其他正常业务记录；全库BOOKED防重与生成列一致性另行检查。审计未新增删除来掩盖残留。

日志：`target/day7-final-regression.log`、`target/day7-acceptance-summary.log`、`target/day7-final-database-audit.log`；Surefire明细在`target/surefire-reports`。临时执行器`target/day7-acceptance.ps1`与只读审计源码`target/Day7DatabaseAudit.java`已分别通过PowerShell语法检查和Java 17编译检查；均不含凭据且不提交。target可被clean移除，以上实际统计与审计结果在本报告持久保存。

## 第一阶段工程审查

| 检查项 | 当前结论与证据边界 |
| --- | --- |
| 分层与DTO | Controller负责请求/响应DTO，创建调用重试协调层；Service负责规则和事务，Repository执行数据访问；未暴露Entity JSON |
| AOP与传播 | 独立Bean代理调用，NEVER拒绝外层；新事务RC，直接原Service加入外层RR的语义保留；提交异常和未知结果有独立Mock代理测试 |
| 排班锁协议与区间 | 唯一正式创建路径先锁医生，再重叠当前读；半开区间条件允许首尾相接，RC重复五轮均无非法重叠；历史旧快照和RR空范围诊断保留 |
| 预约约束与状态转换 | 生成列只读映射、唯一索引兜底BOOKED；条件UPDATE带expectedStatus并检查affected=1，不将普通exists当最终防重；状态竞争回归已在最终209项中通过 |
| 异常与HTTP | 400/404/业务409/指定唯一409保留；临时失败503；未知完整性和运行时异常通用500，不向客户端暴露SQL或堆栈；自动重试仅排班创建 |
| Clock | 统一香港时区Clock；创建排班、预约、取消和完成时间规则保留；每次重试重新进入Service校验当前时间 |
| 连接池与线程池 | 并发辅助机制检查池容量至少10，不在屏障期间额外借主线程连接；等待/结束有上限，finally释放门闩并关闭线程池，线程未结束则拒绝清理 |
| 事务资源释放 | 真实回调确认失败事务已ROLLBACK，等待时DataSource与EntityManagerFactory均无绑定资源，探针写入消失；不以连接ID不同作为新事务唯一证据 |
| 测试隔离与清理 | 夹具先提交，每轮按新主键限定；线程全部结束后独立核对与清理；API回归适配NEVER边界；最后新连接只读核对通过 |
| Git与凭据 | 工作区和暂存区已审查；VisitController原暂存内容保留；无新提交或暂存；源码无新增数据库凭据，target工具与日志不提交 |

源码工程审查、当前版本22类选定回归及最终只读审计均已完成。学习者知识考核另行进行，不将工程结果等同于独立学习验收。

## 当前修改范围

- 正式代码：ScheduleRetryService、ScheduleRetryPolicy、ScheduleRetryBackoff、ExponentialScheduleRetryBackoff、ScheduleTemporarilyUnavailableException（新增）；ScheduleRestController、ScheduleService、AppointmentApiExceptionHandler（修改）。
- 测试：ScheduleIsolationMySqlTests、ScheduleRetryServiceTests、ScheduleRetryPolicyTests、ExponentialScheduleRetryBackoffTests、ScheduleRetryMySqlTests（新增）；ScheduleConcurrencyMySqlTests、ScheduleRestControllerTests、AppointmentApiMySqlTests（修改）。
- 文档：本报告、PROGRESS、ARCHITECTURE、INTERVIEW、ROADMAP。
- Day 6 工作区变更保留；用户添加的学习注释保留。VisitController原暂存修改未混入；未提交、重置或删除文件。target内日志、两次学习者草稿备份和临时环境信息不提交，数据库凭据未写入源码。

## 风险、简历表述与后续

可表述已有证据：基于真实MySQL多线程对照定位RR空范围死锁，验证RC与医生锁协议的正确性；实现事务外有限重试，在真实RC死锁回滚后以新事务恢复合法排班，并验证1205不重试和异常回滚。证据限定于单应用测试进程、指定夹具及同步策略；不得写未经验证的QPS、死锁概率或性能提升。

Day 7开发范围内已无待执行的P0验收；仍保留证据边界：未验收跨应用实例、网络故障恢复、认证授权、生产性能或所有数据库异常链；默认H2新业务表支持未补齐；深入锁监控和长时间随机压力后置。真实耗尽测试使用1次上限，正式3次上限的全部分支由单元测试覆盖，不宣称做过连续三次真实死锁耗尽。

最终Git HEAD仍为7f4d634，Day 6/7变更尚未提交；唯一既有暂存修改仍为VisitController。若后续用户授权，建议分别形成`feat: enforce database concurrency invariants`（Day 6）和`feat: retry schedule transactions after deadlocks`（Day 7）。同文件的跨阶段修改需先按差异块整理，不能直接整体暂存混入VisitController；本轮未获提交授权，不执行暂存、提交、重置或删除。

Day 8准备：数据库权威状态、锁协议、状态转换和故障恢复已有第一阶段证据，Day 7 P0工程验收已完成；等待独立知识考核，再由用户明确启动Redis阶段。Day 7到此停止，不自动考试、不自动进入Day 8。
