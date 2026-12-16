# 学习与面试问题

## Day 5：已讲解，待知识考核（2026-12-14）

- ACID 的英文和含义；方法返回、SQL 执行、flush、事务提交各有什么区别？
- Spring 代理怎样开启和结束事务？为什么同类 this 调用绕过内层事务配置？
- RuntimeException 与 IOException 的 Java 检查规则及 Spring 默认回滚规则有什么不同？rollbackFor 的作用是什么？
- REQUIRED 与 REQUIRES_NEW 的提交和回滚边界有何不同？事务、线程与数据库连接如何区分？
- 外层捕获内层异常后，什么情况下会出现 UnexpectedRollbackException？
- 如何通过没有外层测试事务的 Spring Service、独立查询及安全清理，验证真实提交与唯一索引冲突？

## Day 4：已讲解与待巩固（2026-12-07 至 2026-12-09）

开发验收完成，最终 126 项选定测试通过；未进行 Day 4 单独知识评分，不以自动化测试替代独立解释能力。

已结合项目讲解：

- DataJpaTest 与 SpringBootTest 的范围、测试事务默认回滚；AutoConfigureTestDatabase(Replace.NONE)、ActiveProfiles 和显式系统属性开关。
- EntityManager 的 persist/find/flush/clear/refresh、受管理实体脏检查；Repository 默认实现通过 EntityManager 操作，继承 JpaRepository 不等于继承 EntityManager。
- 派生查询使用实体属性路径；JPQL 使用实体及 Java 属性，SQL 使用表/列；相关 NOT EXISTS 必须关联外层排班。存在历史 CANCELLED 不代表没有新的 BOOKED。
- 枚举与字符串类型差异、@Param 精确命名、条件更新受影响行数 0 的多种含义、更新后不能直接返回旧对象。
- Request DTO 是请求数据容器，不是额外执行逻辑的一层；Controller 接收/校验/响应，Service 组合业务规则，Repository 查询/保存，Entity 表示持久化关联。
- @Valid 校验当前请求对象；BindingResult 可用于表单错误回显，不能自动判断医生存在或排班重叠。新 REST 使用全局错误处理，不重复把 BindingResult 传到 Service。
- ResponseEntity.ok(dto) 对应 200；创建新资源使用 201；不存在与业务冲突分别用 404/409。
- Optional 在 Repository 边界由 Service 解包；Controller 拿到实体后不再 orElseThrow。ArrayList 必须实例化，for 循环逐条转换 DTO，空列表仍返回 200/[]。

实际编码记录：用户填写 Repository 核心查询、多数 Service 和六个 Controller。初稿出现分号/注解大小写/exists 与参数拼写、字符串替代枚举、不存在的实体构造器、Optional 返回类型、DTO 漏 ID、列表未初始化等问题，经审查修改。列表循环使用过助手完整示例；completeAppointment 按用户明确要求由助手实现，因此不算独立编写。

后续可独立复述或重写（本次未考试）：

1. 不看源码写出同医生重叠查询，并解释为什么参数依次是 newEndTime、newStartTime，首尾相接为什么允许。
2. 写出相关 NOT EXISTS，说明删掉 a.schedule.id = s.id 后会造成什么问题。
3. 用五步描述取消预约，解释预检查后为什么仍需要条件更新，以及 0 行为何不一定是不存在。
4. 手写一个 Service 的 Optional 查询和一个 DTO 列表 for 循环；明确在哪层返回 404/200。
5. 区分单元测试、模拟 Service 的 MockMvc、真实 MySQL 数据层、完整上下文 MockMvc+MySQL、真实网络请求及并发测试。

事务传播、隔离、生产提交/回滚边界留到 Day 5；竞争与并发防重叠留到 Day 6。本次不自动继续。

## Day 1：复习问题（核心知识验收已通过）

1. 为什么 java -version 是 21，而 pom.xml 的 java.version 是 17？Maven 实际使用哪个 JDK，如何确认？
2. Maven Wrapper 固定的是什么版本？与 Spring Boot 版本有什么区别？
3. 从哪个 main 方法启动？@SpringBootApplication 放在根包下有什么作用？
4. WelcomeController 返回 "welcome" 后，为什么浏览器收到 HTML，而不是这个字符串？
5. `/vets.html` 与 `/vets` 的返回方式有什么不同？
6. 默认数据存在哪里？schema.sql、data.sql、ddl-auto=none 各自负责什么？
7. 为什么当前没有安装 MySQL，也应能运行默认应用？重启后手工添加的数据会怎样？
8. 当前生产代码有统一 Service 层吗？Visit 与未来预约有什么区别？

验收方式：结合本地文件，用自己的话解释，不仅背注解定义。深入请求链路、IoC/DI 和 JPA 留到 Day 2。

### 本次学习记录

- 已正确复述：Spring Boot 读取 SQL 脚本，数据库执行建表；ddl-auto=none 关闭 Hibernate 自动管理表结构，并未关闭 ORM 持久化能力。
- 已理解：Runtime Hints 为原生镜像登记类型相关元数据；另已讲解资源路径登记，不执行 SQL，也不负责注册实体表。
- 已正确解释：HTML 页面与序列化数据的区别；App 使用数据接口组织自己的界面。
- 已纠正：JDK 21 不意味着 Java 17 编译目标下能使用 Java 21 新增语法。学习者最终回答：不能使用，除非 Java 17 已支持；目标字节码为 Java 17。
- 上述是实际复述范围，不代表本页所有复习问题均逐题独立回答过。

后续主题：事务回滚、并发控制选择、唯一约束、幂等恢复、缓存一致性、EXPLAIN、可复现实验；当前均未验收。

## Day 2：请求追踪与 Owner REST API（2026-12-03）

- Day 1 独立知识验收成绩为 92/100，来自用户对另一对话的反馈，本对话未重新评分。
- 用户正确说明查询条件 Owner 与查询结果的区别，定位 addPaginationModel 中的 listOwners 属性；补充说明查询结果实际为 Page<Owner>。
- 经纠正后，用户正确复述：详情请求的 ID 来自 URL 解析，Owner 来自数据库查询。findOwner 与 showOwner 的 ID 都来自路径变量。
- 用户正确解释：校验失败不执行 save；新增对象 ID 为空，IDENTITY 主键由数据库生成，并在持久化过程中回填。
- 用户起初不理解 GET 与 POST 是否复用同一个对象。已用每次请求重新创建 Owner、表单传递字段值的流程讲解，用户明确反馈已理解。
- 已讲解但尚未逐项独立复述：WebDataBinder/setter 绑定、MappedSuperclass、cascade 与 fetch、DTO、ModelAndView 与视图名返回方式。
- 编程实践：用户在助手模板基础上完成 Optional 查询、404 分支、DTO 构造、200 响应；经提醒自行补上 DTO 的 id 及对应构造参数。不能记作完全从零独立开发。
- 用户表示不太记得 Java 写法，因此提供了 record 与 Controller 模板；Java 语法、脱离模板实现能力仍需巩固。
- 断点调试按用户后续要求跳过。调用栈、对象状态、SQL 次数未通过调试验证；上次无法调试的原因未诊断。
- 自动化测试由助手编写，用户尚未独立解释或编写 MockMvc 测试。不把测试运行通过视为学习者已掌握测试。

### 待独立复述的问题

1. GET 显示表单后，POST 中的 Owner 从哪里创建？为什么校验失败后输入值仍然存在？
2. Optional.empty() 分支为何必须在 get() 前处理？ResponseEntity 如何控制 200 和 404？
3. DTO 不返回 pets，是否意味着查询 Owner 时不会加载 pets？为什么？
4. cascade 与 fetch 分别控制什么？MappedSuperclass 是否拥有独立实体表？
5. ModelAndView 与 Model 加 String 视图名分别怎样交给 Thymeleaf？
6. MockitoBean 模拟 Repository 后，MockMvc 测试能证明哪些行为，不能证明哪些数据库行为？

目前没有证据证明上述问题仍全部不理解，也没有逐题验收证据；以“待巩固/未独立验收”记录。

### Day 2 独立验收补充（2026-12-05）

- 用户提供最终独立知识验收 94/100、独立编程补考 28/30；本对话未重新评分。
- 补考代码经过静态审查但未实际编译，不能称为运行测试通过。当前薄弱点：Java 独立编程、数据库设计、实际工程操作。

## Day 3：待实践与独立设计

1. MySQL 服务和 JDBC 驱动分别运行在哪里？只有驱动能否存储数据？
2. 镜像、容器、端口映射、数据卷各解决什么问题？应用重启与数据库容器重建有什么区别？
3. JDBC URL、用户名、密码和 Spring Profile 分别控制什么？
4. ddl-auto=none 为什么不等于禁止 schema.sql 执行？INSERT IGNORE 为什么不等于只初始化一次？
5. 为什么排班和预约需要分表？请先独立列出每张表的字段、类型、主键、外键、非空和索引。
6. 如何定义预约/排班状态及其转换？哪些预约状态占用时段？
7. 完全重复与时间重叠排班有什么区别？相邻时段端点相接是否允许？
8. 取消后如何保留历史并允许重新预约，同时限制有效预约数量？为什么不能直接 UNIQUE(schedule_id)？

以上尚未验收；待学习者先提交设计再审查，不预先提供完整建表 SQL。复杂并发控制留到 Day 5–6。

### Day 3 排班建模实践进展

- 经澄清先排班后预约的流程，用户独立回答：6 个接诊时段且无人预约时，排班 6 条、预约 0 条。
- 用户正确选择 UNIQUE(vet_id,start_time,end_time)，解释单独唯一 vet_id 会限制每位医生只有一个时段；并主动指出时间顺序 CHECK 不能防止跨记录重叠。
- 用户提交 schedules SQL 草稿；字段名、关键字、逗号等经助手纠正，用户随后提供成功的 SHOW CREATE TABLE 输出。属于指导下完成，不称为独立无误 SQL；约束拒绝行为尚未实测。
- 本轮讲解 ENGINE=InnoDB 的存储引擎含义，以及事务、外键和行级锁的作用；不等同于自动实现预约防重叠或防超卖。此知识点待独立复述。
- 用户编写 appointments 基础 SQL，助手指出 status 缺少 NOT NULL 及建表右括号缺失。讲解生成列与唯一索引后，用户正确说明同一排班第二条 BOOKED 生成相同非空值而被拒绝，并将该约束整合入建表 SQL，提供成功定义输出。约束实测仍待执行；不能记作独立设计或并发测试通过。
- 后续用户按指导完成唯一冲突、取消重约、历史保留与测试数据归零的单会话 SQL 实验。用户提出事务含义及包住测试的原因；本轮讲解 START TRANSACTION、COMMIT、ROLLBACK、当前事务可读自身修改，以及重复键错误只撤销失败语句、并非必然撤销整个事务。事务概念尚待独立复述。
- 用户正确回答：若最后 COMMIT 而非 ROLLBACK，测试记录会保留。随后按指导实际验证排班逆序时间被 CHECK 拒绝、合法记录成功、完全重复被联合唯一索引拒绝，并显式回滚。说明掌握了提交/回滚的基本结果判断，不等同于已掌握隔离级别或并发事务设计。
- 用户正确解释 Schedule 到 Vet 使用 ManyToOne。自行编写字段和 getter/setter，初稿存在注解大小写、缺少 imports、NotBlank 用于时间类型、setter 错误赋值等问题，经指导修正；助手补齐最终文件 imports、格式和 setVet 命名。讲解 Owner 的 NotBlank 已拒绝 null、命名策略可将驼峰映射到下划线。此次 Schedule 经实际编译，且现有 H2 数据层 12 项测试通过；不改变 Day 2 独立补考“仅静态审查”的证据边界，也不代表新实体 MySQL CRUD 已验证。
- 用户提交 Appointment 草稿，正确表达 schedule 多对一但 pet 缺少关联注解；遗漏继承主键，存在 Pet/String 大小写、表名错误，以及生成列未禁止写入。助手修正后最终编译和 32 项已有测试通过。生成列只读映射含义、对象值刷新及两个 ManyToOne 的独立解释仍需巩固，不以测试通过代替知识掌握。
- Day 3 未进行独立评分或闭卷编程验收；现有实践属于学习者编写草稿、助手审查修正、共同验证。今日学习收尾，不自动进入 Day 4。

### Day 3 数据源与持久化辨析

- 用户提出 H2 与 MySQL 数据是否互通、H2 是否无法持久化的问题。讲解：切换 Profile 只切换连接，不搬迁数据；schema.sql 定义结构，data.sql 提供种子数据，后续写入保存在所连接的数据库中。
- 当前默认 H2 为内存用途，不等于 H2 产品不能持久化；H2 文件模式可保留数据，但本项目 H2 建表脚本含 DROP TABLE，持久化还需配套调整初始化策略。本知识点尚待用户独立复述。
