# PetClinic Plus Day 2 开发报告

日期：2026-12-03（Asia/Hong_Kong）

## 结果与范围

完成现有主人查询、详情、新增请求的源码分析和用户手动验证；新增 GET /api/owners/{id}，返回基本信息 DTO；新增测试及原页面定向回归通过。断点操作按用户要求取消，不能标记为已通过调试验收。未进入 MySQL 迁移和预约模块开发。

## 请求链路

- 查询：GET /owners/find 展示表单；GET /owners 将 lastName 绑定到 Owner 条件对象，经 findPaginatedForOwnersLastName 调用 findByLastNameStartingWith。多条结果通过 Model 的 listOwners 进入 ownersList；一条结果重定向到详情；无结果返回带字段错误的查询表单。
- 详情：GET /owners/{ownerId} 的 ID 来自路径变量；findOwner 模型准备方法和 showOwner 分别调用 findById。两次 Repository 调用不能据此断言两条 SQL。ModelAndView 指定 owners/ownerDetails 并提供 owner，随后 Thymeleaf 生成 HTML。
- 新增：GET /owners/new 准备空对象并渲染表单；POST 是新请求，重新创建 Owner 并绑定字段。@Valid 校验失败直接返回表单，不保存；成功则 save，数据库生成 ID，之后重定向到详情 GET。用户确认理解每次请求对象与浏览器表单字段的区别。

## 新增文件与贡献

| 文件 | 内容 | 贡献来源 |
| --- | --- | --- |
| src/main/java/org/springframework/samples/petclinic/owner/OwnerDto.java | record：id、firstName、lastName、address、city、telephone | 助手提供模板；用户创建文件并在提醒后补 id；助手整理格式 |
| src/main/java/org/springframework/samples/petclinic/owner/OwnerRestController.java | 构造器注入；查询 Optional；200 DTO 或 404 空响应 | 助手提供骨架和提示；用户完成核心逻辑及 id 映射；助手审查并整理格式 |
| src/test/java/org/springframework/samples/petclinic/owner/OwnerRestControllerTests.java | 两项 Web MVC 测试 | 助手编写和执行 |
| docs/PROGRESS.md、docs/INTERVIEW.md、docs/DAY2_REPORT.md | 进度、学习边界与报告 | 助手整理 |

未改动原 OwnerController 页面逻辑；工作区此前已有的注释和其他练习代码保留，不能计为本次助手改动。未提交 Git。

## 真实验证结果

### 用户手动操作反馈

- Davis：列表页，保留查询 URL。
- Franklin：George Franklin 详情页，地址 /owners/1。
- NoSuchOwnerXYZ：回到查询表单，保留输入及查询 URL。
- 新增 city=A：提示城市名称长度必须在 2–80 个字符之间，地址不变。
- 改为 HK 再提交：保存成功，地址 /owners/12，详情数据正确。

这些是用户提供的运行结果；助手未另行操作浏览器验证。

### 助手自动化测试

实际使用本机缓存 Maven 运行（PowerShell）：

```powershell
& 'C:/Users/temp/.m2/wrapper/dists/apache-maven-3.9.16/0daed3be3ebd1c706f0e69e8b07c6b73f5cc4ea3dfce72a8d0ec2e849ca2ddb0/bin/mvn.cmd' '-Dtest=OwnerRestControllerTests,OwnerControllerTests' test
```

成功运行结束时间：2026-12-03 19:06:21 +08:00；Maven 总耗时 43.477 秒，退出码 0，BUILD SUCCESS。

| 测试类 | 数量 | 失败 | 错误 | 跳过 |
| --- | ---: | ---: | ---: | ---: |
| OwnerRestControllerTests | 2 | 0 | 0 | 0 |
| OwnerControllerTests | 18 | 0 | 0 | 0 |
| 合计 | 20 | 0 | 0 | 0 |

新增测试覆盖：成功时 200、JSON 内容类型、六个字段和值、无 pets；不存在时 404 且响应体为空；验证 Repository 收到路径中的正确 ID。成功样本包含宠物，确保 DTO 确实不暴露关联对象。

测试使用 @WebMvcTest 与 @MockitoBean：真实执行 MVC 请求映射和 JSON 序列化，但 Repository 返回值由测试模拟，不连接真实数据库。未运行全量测试或真实数据库 API 集成测试。格式校验、NoHTTP 检查和编译在本次成功构建中执行。

前置失败均发生于测试执行之前：Wrapper 启动空数组错误；受限环境无法联网解析父 POM；随后发现两个新增生产文件格式不符合规则。使用已有缓存 Maven 并获得执行权限、仅修正这两个文件格式后通过；未调整依赖或跳过格式检查。

证据文件：target/day2-tests.log、target/day2-format-failure.log、target/day2-tests-direct.log、target/surefire-reports/。这些构建产物可能被 clean 清除，本报告保留结果摘要。

## 学习验收与未完成项

- 已独立回答或纠正后回答：查询条件与结果的区别、Model 属性位置、路径 ID 来源、校验失败不保存、IDENTITY 主键生成及回填。
- 已明确反馈理解：GET/POST 不自动复用同一个 Owner；请求通过表单字段传递数据。
- 曾提出疑问且已讲解，尚未逐项独立验收：WebDataBinder、MappedSuperclass、cascade/fetch、DTO、ModelAndView。不能把“已讲解”当作完全掌握，也不武断认定仍不理解。
- 需要巩固：Java 语法及无模板独立编程；MockMvc 与模拟 Repository 的测试边界。测试由助手编写，尚无用户独立测试能力的证据。
- 断点调试未执行：用户表示上次可能无法调试，要求跳过。原因未诊断，未验证调用栈、Repository 代理内部或真实 SQL。
- Day 1 的 92/100 为用户转述的另一对话成绩，不作为本对话重新评分。

Day 2 按用户调整后的范围结束，保留以上学习边界；不开展 Day 3 工作。
