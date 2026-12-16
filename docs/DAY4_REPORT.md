# Day 4：预约业务与 Service 分层开发报告

学习周期：2026-12-07 至 2026-12-09（Asia/Hong_Kong）。开发验收完成；未进行单独的 Day 4 闭卷知识评分，不自动进入 Day 5。

## 完成结果

完成真实 MySQL Entity 映射验证、排班/预约 Repository、Service、Request/Response DTO、六个 REST 接口及异常处理。最终选定回归 126 项全部通过，0 failures、0 errors、0 skipped；这不是仓库全部测试，也不是并发测试。

| 方法 | 路径 | 成功响应 |
| --- | --- | --- |
| POST | /api/schedules | 201，ScheduleDto |
| GET | /api/vets/{id}/schedules | 200，ScheduleDto 列表；无匹配为 [] |
| POST | /api/appointments | 201，AppointmentDto |
| GET | /api/appointments/{id} | 200，AppointmentDto |
| POST | /api/appointments/{id}/cancel | 200，CANCELLED AppointmentDto |
| POST | /api/appointments/{id}/complete | 200，COMPLETED AppointmentDto |

医生排班查询默认返回全部；`?availableOnly=true` 只返回开始时间严格晚于当前时间且没有 BOOKED 预约的排班，按开始时间升序。医生不存在为 404，存在但没有匹配排班为 200/[]。

## 设计与业务规则

- 沿用 Owner/Vet 的业务分包、构造器注入及 record DTO 风格；增加具体 Service 类，无 Service 接口/实现双层、通用基类或映射框架。
- Request DTO 使用 @NotNull/@Positive，Controller 以 @Valid 触发入口校验；Service 判断时间及数据库业务规则。Service 参数约定非空，其他调用方也必须满足约定。
- 创建排班要求医生存在、endTime > startTime、startTime > now，且同一医生没有 `existing.startTime < newEndTime AND existing.endTime > newStartTime` 的记录。相邻端点允许；查询后插入仍存在并发竞态。
- 创建预约要求宠物/排班存在、now < startTime、没有 BOOKED 记录，保存新 BOOKED 预约。数据库 active_schedule_id 生成列及唯一索引保留为最终防重约束。
- 只允许 BOOKED→CANCELLED（now < startTime）或 BOOKED→COMPLETED（now >= endTime），不直接恢复终态。取消后重约新增记录，保留历史。
- 统一使用 Asia/Hong_Kong 的 Clock；测试注入固定时钟。LocalDateTime/DATETIME 本身不保存时区。
- 写入 Service 使用 @Transactional，查询使用 readOnly 事务；Repository 条件更新带 @Modifying 和事务，更新前 flush、更新后 clear，以受影响行数判断结果，并重新查询返回实体。
- Appointment.status 采用 EnumType.STRING；生成列只读，保存/更新后需要 refresh 或重新查询才能可靠读取新值。DTO 不包含生成列或 JPA Entity，只返回标量 ID、时间、状态。
- 全局异常处理限于预约模块 Controller，使用 ProblemDetail：请求/业务时间错误 400、资源不存在 404、预约/排班冲突和非法转换 409。
- 数据库冲突只在 Hibernate ConstraintViolationException 同时表明 MySQL 1062、约束名为 active_schedule_id 或 appointments.active_schedule_id 时返回重复预约 409。其他唯一约束、外键和未知完整性错误返回不含内部 SQL 的通用 500。实际 MySQL 唯一索引异常已通过请求链路验证。
- 原 MysqlTestApplication 的容器 bean 增加 petclinic.testcontainers.enabled 条件，默认保留原行为；本地完整上下文测试显式设为 false，避免 Docker 不可用时自动连接容器。生产配置未因此改变。

## 文件清单

生产代码目录前缀：`src/main/java/org/springframework/samples/petclinic/`。

| 文件或分组 | 作用 |
| --- | --- |
| appointment/Appointment.java、AppointmentStatus.java | 本阶段完成状态枚举映射；部分修改已在用户此前提交中，不一定出现在最终工作区差异 |
| appointment/ScheduleRepository.java、AppointmentRepository.java | 派生查询、可预约 JPQL、重叠查询、条件状态更新 |
| appointment/ScheduleService.java、AppointmentService.java | 创建、查询、状态转换与事务边界 |
| appointment/AppointmentTimeConfiguration.java | 香港时区 Clock |
| appointment/CreateScheduleRequest.java、CreateAppointmentRequest.java | 请求结构及字段约束 |
| appointment/ScheduleDto.java、AppointmentDto.java | 标量响应 DTO |
| appointment/ScheduleRestController.java、AppointmentRestController.java | 六个 REST 接口 |
| appointment/InvalidRequestException.java、ResourceNotFoundException.java、BusinessConflictException.java | 业务失败类型 |
| appointment/AppointmentApiExceptionHandler.java | 400/404/409、参数校验与精确完整性错误处理 |
| owner/PetRepository.java | 仅增加按 ID 查询宠物的接口 |
| vet/VetRepository.java | 增加 findById |

测试目录前缀：`src/test/java/org/springframework/samples/petclinic/`。

- 新增 appointment/AppointmentServiceTests.java、ScheduleServiceTests.java。
- 新增 appointment/AppointmentServiceMySqlTests.java、ScheduleServiceMySqlTests.java。
- 新增 appointment/AppointmentRestControllerTests.java、ScheduleRestControllerTests.java。
- 新增 appointment/AppointmentApiMySqlTests.java。
- 修改 appointment/AppointmentMySqlMappingTests.java 与 MysqlTestApplication.java。
- 学习文档：更新 PROGRESS.md、ARCHITECTURE.md、INTERVIEW.md，新增本报告。
- 既有 owner/VisitController.java 工作区修改保留，不计作本次实现，不应未经检查一起暂存。

## 学习者与 Codex 分工

学习者在方法签名/骨架、提示和审查支持下完成：

- AppointmentStatus 和 Appointment 状态类型调整。
- 两个基础派生查询、可预约排班相关 NOT EXISTS 查询、重叠派生查询、条件更新 JPQL。
- 创建排班、查询排班、创建预约、查询预约、取消预约的 Service 核心实现。
- 六个 Controller 接口的 Service 调用、DTO 转换与状态码返回；列表转换是在 Codex 给出 for 循环示例后手动填写。

以上属于指导下实践，存在枚举参数、构造器、Optional、查询参数拼写等多轮纠错，不表述为从零独立无误完成。

Codex 完成：配置与 DTO/异常/注入骨架、PetRepository 样板、imports 与格式修复、全局异常处理、测试基础设施与所有新增自动化测试、凭据连接排障及文档。学习者明确要求后，completeAppointment 的核心实现由 Codex 完成，不能算学习者独立编写。后半程测试由 Codex 使用本地 Windows 加密凭据执行；密码未写入源码、仓库或聊天。

## 最终测试与命令

使用缓存 Maven 3.9.16，Wrapper 已知问题未修改。最终命令在已设置 MYSQL_URL、MYSQL_USER、MYSQL_PASS 的进程中执行；凭据由临时目录的 Windows 加密文件读取，执行后清除密码变量。

```powershell
& $maven '-Dspring-javaformat.includes=**/appointment/*.java,**/MysqlTestApplication.java' spring-javaformat:apply '-Dpetclinic.mysql.mapping=true' '-Dtest=AppointmentRestControllerTests,ScheduleRestControllerTests,AppointmentServiceTests,ScheduleServiceTests,AppointmentServiceMySqlTests,ScheduleServiceMySqlTests,AppointmentMySqlMappingTests,AppointmentApiMySqlTests,OwnerRestControllerTests,OwnerControllerTests,ClinicServiceTests,VetControllerTests,VetTests' test
```

这里 `$maven` 指向本机缓存的 Maven 3.9.16 `bin/mvn.cmd`，不是未修复的 Wrapper。

2026-12-09 14:31:47 +08:00：BUILD SUCCESS，126 项、0 failures/errors/skipped，耗时 46.102 秒。生产和测试编译、格式检查通过；`git diff --check` 通过。

| 测试类 | 类型 | 项数 |
| --- | --- | ---: |
| AppointmentRestControllerTests | MockMvc + 模拟 Service | 21 |
| ScheduleRestControllerTests | MockMvc + 模拟 Service | 13 |
| AppointmentServiceTests | 固定时钟 + Mock Repository 单元测试 | 12 |
| ScheduleServiceTests | 固定时钟 + Mock Repository 单元测试 | 7 |
| AppointmentServiceMySqlTests | 真实 Service/JPA/MySQL，回滚 | 21 |
| ScheduleServiceMySqlTests | 真实 Service/JPA/MySQL，回滚 | 5 |
| AppointmentMySqlMappingTests | 真实 JPA/MySQL 映射及 Repository，回滚 | 4 |
| AppointmentApiMySqlTests | 完整 Spring 上下文 + MockMvc + 真实 MySQL，回滚 | 7 |
| OwnerControllerTests | 原主人页面 MockMvc 回归 | 18 |
| OwnerRestControllerTests | 原主人 REST MockMvc 回归 | 2 |
| ClinicServiceTests | 原 H2 数据层回归 | 12 |
| VetControllerTests | 原医生页面及响应回归 | 3 |
| VetTests | 原医生模型测试 | 1 |
| 合计 | 新模块 90 + 原功能 36 | 126 |

主证据：`target/day4-final-regression.log`、`target/surefire-reports/`。target 为构建产物，可能被 clean 清除，因此结果摘要保存在本报告。此前各阶段日志见 PROGRESS.md，不能把多轮重复执行累加成最终测试数。

## 验收覆盖与边界

已覆盖：正常创建排班、完全重复/普通重叠拒绝、相邻允许；正常预约、重复拒绝、资源不存在、过期/恰好开始拒绝；取消、取消重约和历史保留；完成前/恰好结束/结束后；终态及重复操作拒绝；参数错误和响应状态码；原 Owner/Vet 选定回归。

完整请求测试的 7 个方法包含六个接口的实际 Service/Repository/MySQL 链路。唯一约束兜底测试通过 Spy 强制使预检查漏判，再让真实数据库拒绝第二条 BOOKED；这是可控的顺序兜底验证，不是并发复现。

MySQL 测试禁用 SQL 初始化和自动 DDL，只创建自己的医生、宠物类型、宠物、排班和预约。完整请求测试在 @AfterAll 中通过 JDBC 核对所记录的测试主键已归零，确认测试事务回滚；没有清空业务表或删除既有数据。自增计数可能消耗，不等于残留业务记录。

未覆盖：真实网络服务器/浏览器手动请求、事务实际提交后的重启持久化、所有数据库约束的逐项拒绝、全部异常组合、全仓库测试、并发和负载。完整请求测试使用外层测试事务，不能据此证明生产事务提交或所有延迟加载边界；本阶段已关闭 open-in-view，并只输出标量 DTO。

过程中修正了完整测试上下文扫描旧容器配置、Mock 重设异常行为等测试问题，最终已重跑通过，失败尝试未记作成功。

## 风险、技术债务及 Git

- 排班查询后插入不能防止并发重叠。预约唯一索引限制有效重复，但没有完成并发、幂等或压力测试。
- 接口没有新增认证授权，无法验证请求者是否有权操作某只宠物/预约，不具备完整生产权限控制。
- 默认 H2 初始化没有新增业务表；新模块验收与运行使用已建好表的 mysql Profile，不能宣称默认 H2 支持预约 CRUD。
- Service 入口依赖调用方提供非空值；未来非 HTTP 调用方也需要满足约定或增加方法级校验。
- 精确数据库错误识别与 MySQL 1062 及当前索引名耦合，变更索引名需要同步修改并重测。未知完整性错误保持 500，不伪装成重复预约。
- 持续使用 LocalDateTime 时所有调用方必须遵循香港业务时间约定。未引入跨时区 API 协议。
- 列表暂未分页；重复取消/完成按 409 处理，未承诺幂等成功响应。
- 本地测试暂用 root 账户及 Windows 用户加密凭据；独立的最小权限测试账户/数据库可作为后续环境改进，不将凭据提交。
- BaseEntity.Integer 与 MySQL INT UNSIGNED 的上限差异、Wrapper 问题仍保留。

收尾 Git HEAD：`8ada475`（用户此前提交）。本阶段 Codex 未执行提交或暂存；仍有新文件及修改。建议检查实际差异后形成 `feat: add appointment services and REST APIs` 阶段提交，显式选择文件，避免将既有 VisitController 修改和本地凭据混入。

## Day 5 建议

围绕现有 Service 学习事务提交、回滚及失败路径；补充没有外层测试事务掩盖的事务集成验证，解释批量更新后持久化上下文的状态。继续练习 Optional、枚举、条件判断和 DTO 列表转换。并发排班与预约竞争实验留到 Day 6；本次不自动开始，不引入 Redis、RabbitMQ、分布式锁或 Agent。
