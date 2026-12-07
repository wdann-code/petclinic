# 每日进度

## Day 1：已完成（2026-12-02）

- 今日目标：核对本地环境，启动默认 H2 应用，认识目录与请求入口。
- 已完成：读取本地 README、pom、应用配置、入口、部分 Controller/Repository、SQL 和测试；创建项目文档。
- 基线：Git HEAD `500158f`；工作区已有用户修改及未跟踪学习文件，未覆盖。项目版本 `4.0.0-SNAPSHOT`，POM 父版本 Spring Boot `4.1.0`，Java 编译目标 `17`。
- 环境实测：Temurin Java/javac `21.0.13`，JAVA_HOME `D:\jdk`，java 位于 `D:\jdk\bin\java.exe`。
- Wrapper 配置：脚本版本 `3.3.4`，Maven 分发版本 `3.9.16`；用户反馈环境检查与启动正常，未附 Maven 版本完整输出。
- 修改文件：新增 docs/ROADMAP.md、PROGRESS.md、ARCHITECTURE.md、BENCHMARK.md、INTERVIEW.md；未修改业务代码。
- 关键代码与设计：默认 H2；SQL 脚本建表和填充；JPA ddl-auto=none；Controller 直接调用 Repository；已有医生缓存注解。
- 实测命令：`java -version`、`javac -version` 成功；助手环境 ` .\mvnw.cmd -v` 退出码 1，输出 `Cannot index into a null array` 与 `Cannot start maven from wrapper`。尚未执行本次应用启动和自动化测试。
- 助手环境异常：mvnw.cmd 使用 `(Get-Item $MAVEN_M2_PATH).Target[0]`，助手读取的 Target 为 null。用户反馈已成功运行，故此异常不再视为用户当前启动阻塞；未修改 Wrapper。
- 用户验收反馈：默认应用启动成功，首页、主人查询与详情、医生列表正常。针对上一轮测试命令，用户提供结果 `Tests run: 4, Failures: 0, Errors: 0, Skipped: 0`。这是用户执行结果，非助手重新运行。
- 知识点：JDK 与编译目标、Maven Wrapper、Profile、Spring Boot 入口、MVC 视图、JPA 与 SQL 初始化。
- 需要独立解释：见 INTERVIEW.md 的 Day 1 问题。
- 知识验收：学习者正确解释 SQL 初始化与 Hibernate ddl-auto=none 的关系、Runtime Hints 类型元数据、页面与数据响应的区别及 App 使用数据接口的理由；经纠正后正确复述 JDK 21 下按 Java 17 编译不能使用 Java 21 新增语法，目标字节码为 Java 17。main 入口和资源 hints 已讲解，其余问题保留复习，不声称逐题独立复述过。
- 尚未完成：当天约定的开发与学习任务无；未单独提供 /vets 实际响应、完整 Maven 输出与启动日志，作为证据边界保留。完整回归及新增业务尚未开展。
- 潜在风险：4 个选定测试通过不等于完整回归通过；助手 Wrapper 环境异常尚未修复；README 的 H2 Console 描述尚未运行验证。
- Git Commit 建议：验收后仅提交本次选择的文件，建议 `docs: record Day 1 environment and learning baseline`；当前未执行提交。

### Day 1 验收清单

- [x] 用户反馈环境检查正常；本机 JDK 21 已由助手先前实测，Maven 完整输出未附。
- [x] 用户反馈默认 H2 启动成功；未附启动日志和端口明细。
- [x] 用户反馈首页、主人查询与详情、医生列表正常。
- [x] 能从代码解释 `/vets` 与页面响应的差异，并说明 App 使用场景；未单独确认实际请求 /vets 的响应。
- [x] 用户反馈选定测试结果：4 tests，0 failures，0 errors，0 skipped。
- [x] 完成 Day 1 讲解与核心问题复述；独立回答范围见上述知识验收记录。
- [x] 更新当天真实结果后停止，不自动进入 Day 2。

## Day 2：已完成调整后的范围（2026-12-03）

- Day 1 补充验收：用户反馈另一对话独立知识验收 92/100；本对话未重新评分。
- 源码追踪：完成主人查询/详情与新增主人表单链路讲解，覆盖参数绑定、Repository、Entity、Model/ModelAndView、Thymeleaf、校验、save 和重定向。
- 用户手动验证：Davis 返回列表；Franklin 跳转 /owners/1；不存在的姓氏显示查询表单。新增主人 city=A 显示长度错误且地址不变；改为 HK 后保存成功，跳转 /owners/12，用户确认数据正确。以上为用户反馈，非助手浏览器实测。
- 新增 API：GET /api/owners/{id}；成功返回六字段 OwnerDto JSON 和 200，不存在返回空响应体和 404；未修改原页面接口，未新增 Service 层或进行架构重构。
- 用户编写：在助手结构模板基础上填写查询、空结果分支、DTO 转换、成功响应，并在审查提醒后补上 id。不是从零完全独立编写。
- 助手完成：模板、源码讲解与审查；两个新生产文件的格式整理（无业务逻辑修改）；OwnerRestControllerTests 两项测试；本次文档和报告。
- 真实测试：使用缓存 Maven 3.9.16 执行 `-Dtest=OwnerRestControllerTests,OwnerControllerTests test`；BUILD SUCCESS。REST 2 项、原页面 18 项，合计 20 项，Failures 0、Errors 0、Skipped 0。格式校验及编译通过。
- 执行过程：Wrapper 仍报 Cannot index into a null array；直接 Maven 首次因沙箱网络权限无法解析父 POM；允许执行后发现两份新生产文件格式违规，修正格式后重新运行通过。未修改 Wrapper、POM 或依赖版本。
- 测试边界：WebMvcTest + 模拟 OwnerRepository，验证路由、状态码、JSON 六字段、无 pets、404 空响应体及已有页面行为；未运行全量回归或真实数据库 API 集成测试。
- 日志：target/day2-tests.log（Wrapper 错误）、target/day2-format-failure.log（格式错误）、target/day2-tests-direct.log（成功）、target/surefire-reports/（测试报告）。target 为构建产物，清理后可能消失；结果摘要保存在本文件和 DAY2_REPORT.md。
- 断点调试：按用户后续明确要求跳过，未完成亲自调试验收；相关结论仅来自源码，不声称观察过调用栈、运行时对象或 SQL 次数。
- 待巩固：Java 语法和脱离模板编程；绑定、映射继承、级联/加载、DTO、ModelAndView 已讲解但未全部独立复述；MockMvc 测试尚未由用户独立编写。细节见 INTERVIEW.md。
- 完整报告：[Day 2 开发报告](DAY2_REPORT.md)。本次未执行 Git 提交。
- Day 2 在调整后的范围内收尾；停止，不进入 MySQL 迁移或预约模块。

### Day 2 补充验收（2026-12-05 用户提供）

- 独立知识验收 94/100；独立编程补考 28/30。本对话未重新评分。
- 补考代码仅经过静态审查，未实际编译或运行测试；与上述 Day 2 项目 20 项测试通过是不同证据。

## Day 3：已完成当日范围（2026-12-05）

### 1. MySQL 环境配置

- 复用已有 Compose、Profile、JDBC 依赖和 SQL。Docker/Compose 不可用，改用本地 MySQL 8.4.13，端口 3306，petclinic 库和应用账户连接成功。
- 已讲解服务与驱动、镜像/容器/端口/数据卷、连接参数及 Profile。真实密码通过本机会话提供，未写入 Git。

### 2. 现有功能迁移

- 用户使用 MySQL Profile 启动，初始化得到 7 张原有表、10 位主人；确认首页、主人查询/详情、新增主人、GET /api/owners/{id} 正常，重启后新增主人仍存在。
- 复用原有 Entity/Repository；MySQL 日常初始化改为 never，仅首次空库初始化显式使用 always。保留 ddl-auto=none，默认 H2 配置与 SQL 不变。

### 3. 预约数据库模型

- schedules：id、vet_id、start_time、end_time；自增主键、医生外键、非空约束、医生及起止时间联合唯一、结束晚于开始的 CHECK。
- appointments：id、pet_id、schedule_id、status、active_schedule_id；宠物/排班外键，状态为 BOOKED/COMPLETED/CANCELLED。生成列在 BOOKED 时取排班 ID，否则为 NULL，通过唯一索引限制有效预约，保留取消历史并允许重新预约。
- 暂不保存排班状态，不冗余保存主人或预约时间；预约表 schedule_id 不设全局唯一。

### 4. SQL 与实体实践

- 用户先提交设计并编写 SQL、Schedule/Appointment 草稿，助手审查修正后完成；属于指导下实践，不记作完全独立实现。Java 语法、注解及独立编程仍需巩固。
- 表定义保存于 src/main/resources/db/mysql/day3-schema.sql，供新库手动执行一次，不随应用启动运行。两个 Entity 已编译通过，生成列只读映射；未实现预约 Controller/Service。

### 5. 验收与待办

- 用户 MySQL 手动验证通过：重复有效预约被拒绝、取消后重约成功、历史保留、非法起止时间及完全重复排班被拒绝、事务回滚清理测试数据。
- 助手使用 Maven 3.9.16 执行数据层、主人页面和 REST API 测试：32 项全通过，0 failures/errors/skipped，编译和格式检查通过。修正旧 Visit 测试数据以符合现有最小长度约束。日志：target/day3-appointment-tests.log。
- 验证边界：自动化覆盖 H2 原有数据层及模拟 Repository 的页面/API；新表约束仅在 MySQL 手动验证。未测试新 Entity 的 MySQL JPA CRUD、H2 新模块 CRUD 或并发场景；非全量回归。
- 待办：排班防重叠、关闭时段、过期限制和状态转换；外键/状态/非空拒绝行为未逐项实测。复杂并发控制留到 Day 5–6。
- 已更新三份学习文档。保留 Maven Wrapper 异常记录，构建使用 Maven 3.9.16；保留 Day 2 成绩及补考代码仅静态审查、未编译运行的记录。
- Day 3 收尾，无 Git 提交，不自动进入 Day 4。

## Day 4：进行中（2026-12-07）

- 已重新读取 Schedule、Appointment、BaseEntity、Pet、Vet、MySQL 配置及 Day 3 DDL；工作区保留此前未提交修改。
- 静态核对：IDENTITY 主键、LAZY ManyToOne、LocalDateTime 与只读生成列映射已存在；Appointment.status 实际仍为 String，尚未采用枚举。
- 当前教学步骤：由学习者先完成预约状态枚举及 Entity 类型调整，再审查、编译和验证真实 MySQL JPA CRUD。尚未新增 Repository、Service 或预约 REST API。
- 本轮尚未执行测试，不能将 Day 3 的 32 项通过记作 Day 4 结果。真实 MySQL 验证将使用隔离数据或独立测试库，禁止重放业务库初始化脚本或清空已有数据。
- 取消、完成及未来排班时间边界待共同确定；未执行 Git 提交。
- 用户提供知识验收：Day 1 60→92、Day 2 72→94、Day 3 72→92；Day 3 独立 SQL 13/25→20/25。本轮未重新考核。

Day 5–Day 14：未开始。

