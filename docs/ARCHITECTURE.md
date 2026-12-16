# 架构与业务设计

## Day 5 事务验证（2026-12-14）

正式 Service 和 Repository 配置未改动；真实 MySQL、无外层测试事务的实验已验证预约 Service 正常提交、唯一索引失败转 409 且先前提交保留。独立测试组件验证运行时异常回滚、两次写入原子性、受检异常默认提交及 rollbackFor、REQUIRED、REQUIRES_NEW、自调用和 rollback-only。具体事务表、清理方式与限制见 [Day 5 报告](DAY5_REPORT.md)。选定回归 136 项通过；不构成并发验收。

## Day 4 当前实现（2026-12-09）

- 新模块沿用业务分包：appointment 包包含 Entity、Repository、Service、Request/Response record DTO、REST Controller 和限定本模块的异常处理器；owner 增加只读 PetRepository，VetRepository 增加 findById。以下 Day 1–3 内容保留为历史记录，当前状态以本节为准。
- HTTP JSON → @Valid Request DTO → Controller → 事务 Service → Repository → JPA/Hibernate → MySQL；Controller 将返回实体转换为标量 DTO。现有 Owner/Vet 页面结构未重构。
- ScheduleService 负责创建及医生排班查询；AppointmentService 负责创建、查询、取消和完成。创建排班校验医生、严格未来时间、结束晚于开始、同医生无重叠；只做单请求正确性，不具备并发防重叠保证。
- Clock 采用 Asia/Hong_Kong；预约/取消均要求开始前，完成允许结束时及之后。预约只从 BOOKED 转到 CANCELLED 或 COMPLETED；取消后新建预约，保留历史。
- 状态为 AppointmentStatus + EnumType.STRING；BOOKED 生成 active_schedule_id 占用唯一值，终态生成 NULL。生成列只读，状态更新后重查/refresh；批量条件更新带 flush/clear，检查受影响行数。
- 六个接口、availableOnly 参数、异常状态码、文件和测试清单见 [Day 4 报告](DAY4_REPORT.md)。字段校验 400、资源不存在 404、业务冲突 409；仅已识别的有效排班唯一索引重复键转 409，其他完整性错误返回通用 500。
- 真实 MySQL JPA、Repository、Service 及完整上下文 MockMvc 请求链路已验证；最终 126 项选定回归通过。数据库测试隔离新增数据并回滚，完整请求测试核对记录主键已不存在。非并发、非完整仓库、非真实网络或生产提交验收。
- 生产仍 ddl-auto=none、MySQL 初始化 never、open-in-view=false。默认 H2 没有新增业务表；测试不改变业务库结构。新接口没有认证授权，不具备完整生产权限控制。
- 尚未展开事务传播/隔离和竞争控制；Day 5–6 继续。学习者与 Codex 分工及具体限制见报告。

## 当前代码事实（Day 1）

单体 Spring Boot 应用，以 Spring MVC + Thymeleaf 提供页面；VetController 的 `/vets` 通过 @ResponseBody 返回数据。入口是 PetClinicApplication。

主代码包 `org.springframework.samples.petclinic` 按业务划分：

- model：BaseEntity、NamedEntity、Person 等基础模型。
- owner：主人、宠物、宠物类型和就诊记录；Controller、Repository、校验器及格式化器。
- vet：医生、专长、查询与缓存注解。
- system：首页、异常示例、Web 与缓存配置；本地另有 ClinicController 学习页面。

现有主要路径是 Controller → Repository → JPA → 数据库，没有统一的独立 Service 层。测试包名 service 不等于生产代码已有 Service 层。

默认 application.properties 使用 H2，SQL 位于 db/h2；ddl-auto=none，建表和初始化由 schema.sql/data.sql 负责。mysql/postgres Profile 有各自数据源配置。open-in-view=false。

现有表：owners、pets、types、visits、vets、specialties、vet_specialties。Visit 是就诊记录，不是排班预约。

已有 Spring Cache、Caffeine 依赖、@EnableCaching 和 VetRepository 的 @Cacheable("vets")；实际 CacheManager 类型需运行确认。Redis 尚未接入。

本地已有 /clinic、/owners/practice 学习路径；已有宠物重名并发测试，不代表已实现预约防超卖。

## 后续设计范围（尚未实现）

### Day 3：MySQL 迁移检查（进行中）

- 公共配置 database=h2；mysql Profile 覆盖 database 和数据源，使用 MYSQL_URL、MYSQL_USER、MYSQL_PASS 环境变量。真实口令只在本机提供，不写入 Git。切换数据源不等于自动迁移 H2 中已有数据。
- MySQL Profile 日常 spring.sql.init.mode=never；全新空库首次启动可单次传入 --spring.sql.init.mode=always，之后移除覆盖。ddl-auto=none 保留，结构由明确 SQL 管理。CREATE TABLE IF NOT EXISTS 不会升级已有表结构。
- 用户已确认原有 7 张表和 10 位初始主人；进一步确认首页、查询/详情、API 正常，新增 Mysql DayThree 主人在去掉初始化参数并重启应用后仍存在。属于用户手动验收，不代表自动化全量回归。
- 当前默认配置未指定持久化 H2 URL，由 Spring Boot 自动配置嵌入式内存数据库（无外部覆盖时）。H2 本身也支持文件持久化；本项目 db/h2/schema.sql 含 DROP TABLE，若以后切换文件模式，还必须调整初始化策略以避免重建表清空数据。本次不修改 H2。
- Owner、Pet、PetType、Visit、Vet、Specialty 及 OwnerRepository、PetTypeRepository、VetRepository 按当前映射/查询可复用，真实 MySQL 兼容性仍待运行验证；无需为切换数据库复制实体或 Repository。
- 原 MySQL user.sql 使用示例密码、通配主机和 utf8/utf8_general_ci；本地部署需按连接范围配置账户，建议新库使用 utf8mb4，不将真实密码写回脚本。旧说明中的 MySQL 5.1 和 docker-compose 命令不作为本次安装依据。
- 默认 H2 配置与 SQL 未改；尚无新增 Entity，本轮没有 H2 回归结果。未来 MySQL 特有约束须注明验证范围；ddl-auto=none 不会自动为新 Entity 创建 H2 表。
- schedules 已由用户在 MySQL 建立并提供 SHOW CREATE TABLE：id INT UNSIGNED 自增主键；vet_id INT UNSIGNED NOT NULL 引用 vets(id)；start_time、end_time DATETIME NOT NULL；联合唯一 (vet_id,start_time,end_time)；CHECK(end_time>start_time)；InnoDB。暂不保存排班状态，不支持关闭时段。该定义不阻止时间重叠，相关控制尚未实现。
- appointments 已由用户建成并提供 SHOW CREATE TABLE：id INT UNSIGNED 自增主键，pet_id/schedule_id INT UNSIGNED NOT NULL 外键引用 pets/schedules，status VARCHAR(20) NOT NULL，CHECK 限定 BOOKED/COMPLETED/CANCELLED。active_schedule_id 为 INT UNSIGNED STORED 生成列，BOOKED 时取 schedule_id，否则 NULL；唯一索引限制同一排班最多一条 BOOKED，同时允许多条历史记录。实际约束行为待验证。
- 预约不重复保存主人与排班时间；有预约历史的排班不直接改时或删除。过去时段不能再次预约、状态转换及排班防重叠尚未实现。暂不新增业务 Controller/Service 或 Entity。

用户已通过单会话事务内 SQL 手动验证有效预约唯一约束：重复 BOOKED 返回 1062；取消后生成列变 NULL，重新预约成功且历史记录保留；最后测试数据计数归零。上述结果补充建表定义证据，不代表多连接并发或完整业务事务验证通过。

排班 CHECK 与联合 UNIQUE 已由用户手动验证：逆序时间返回 3819，合法排班成功，完全重复返回 1062，最后显式回滚。可复现表定义保存在 `src/main/resources/db/mysql/day3-schema.sql`：仅在原有 PetClinic 表已建立且两张新表尚不存在的 MySQL 库中手动执行一次，不自动加载，不包含测试数据。保留 ddl-auto=none；H2 不执行此脚本。

新增排班和预约模块采用 Entity/Repository/Service/Controller/DTO；在 Service 明确事务边界。数据库承担预约正确性与唯一约束；Redis 只缓存展示/查询数据。并发控制、取消、幂等和缓存失效方案在对应开发日通过测试确定。

### Day 3：新增实体映射进展

`appointment.Schedule` 已新增并编译通过，继承 BaseEntity；通过 `ManyToOne(fetch=LAZY, optional=false)` 和 `JoinColumn(vet_id, nullable=false)` 关联 Vet，起止时间使用 LocalDateTime、NotNull 和显式列映射。保留 ddl-auto=none，新表不由 Hibernate 创建。

现有 ClinicServiceTests 在 H2 内存库实测 12 项全通过（旧 Visit 成功路径测试数据已适配现有最小长度校验）。H2 原有表和初始化策略不变；H2 没有新排班/预约表，不能直接调用新模块 CRUD。此次未运行真实 MySQL 的 Schedule JPA 持久化测试。

`appointment.Appointment` 已新增、修正并编译通过，继承 BaseEntity，以两个 LAZY ManyToOne 分别关联 Pet 和 Schedule；status 为 String/NotNull，长度声明 20，数据库 CHECK 承担合法状态限制。activeScheduleId 映射生成列且 insertable=false/updatable=false，只提供 getter；写入或修改状态后如需读取最新生成值，应刷新实体或重新从数据库加载，不能假设对象字段即时同步。

新增两个实体后最终 32 项既有测试全通过（数据层 12、主人页面 18、REST 2）。这是 H2 数据层及模拟 Repository 的 Web 回归，不包含新增实体的 MySQL JPA CRUD。未新增预约 Repository、Service、Controller。既有 BaseEntity 的 Integer 沿用项目约定，其最大值小于 MySQL INT UNSIGNED 上限。Day 3 到此收尾，不启动 Day 4。
