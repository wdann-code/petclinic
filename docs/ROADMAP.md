# PetClinic Plus 两周路线图

原则：保留单体、Thymeleaf 和 JPA；每天先讲解，再由学习者尝试核心实现；验收后停止。以下均为计划，完成情况以 PROGRESS.md 为准。

| 日期 | 任务 | 验收重点 |
| --- | --- | --- |
| Day 1 | 环境检查、启动、目录与配置阅读 | Wrapper 可用、H2 启动、页面和基础测试通过 |
| Day 2 | 追踪现有请求链路 | 独立解释 MVC、IoC、DI、JPA |
| Day 3 | MySQL、排班与预约数据库设计 | 明确关系、状态、约束与初始化方式 |
| Day 4 | Service、REST API、DTO、异常处理 | 预约接口正常及异常路径 |
| Day 5 | 事务与回滚 | 预约记录和时段变更原子性测试 |
| Day 6 | 先复现竞争，再防超卖 | 比较条件更新、乐观锁、悲观锁；最后一位并发测试 |
| Day 7 | 第一周审查与必要重构 | 回归通过，设计能够独立解释 |
| Day 8 | Redis Cache Aside | Key、TTL、数据库真实状态边界 |
| Day 9 | 缓存失效与故障行为 | 更新后失效、Redis 不可用、穿透/击穿/雪崩分析 |
| Day 10 | 预约幂等 | 唯一约束、参数冲突、重复取消、失败恢复与竞态 |
| Day 11 | SQL 与性能对照实验 | 固定环境数据并发，EXPLAIN 和真实指标 |
| Day 12 | 完善核心测试；有余力再加 RabbitMQ | 若加 MQ，明确确认、重试、消费幂等和投递一致性边界 |
| Day 13 | Compose、README、架构与实验报告 | 可复现运行和实验步骤 |
| Day 14 | 最终回归与 V1.0 投递准备 | 真实功能清单、局限、简历表述 |

第一阶段不引入 Spring Cloud、Nacos、Seata、Kubernetes、Elasticsearch，不整体替换 JPA。AI Agent/Tool Calling 留到后续。
