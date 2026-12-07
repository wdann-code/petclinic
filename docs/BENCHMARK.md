# 性能实验记录

状态：尚未开展性能实验，没有吞吐量或延迟结论。

## 已确认环境

- 日期：2026-12-02。
- Windows / PowerShell；工作区 E:\petclinic\spring-petclinic。
- JDK：Temurin 21.0.13+9；项目 Java 编译目标 17。
- 本地 POM：Spring Boot 4.1.0；Wrapper 配置 Maven 3.9.16（运行未验证）。
- 默认数据库配置 H2；MySQL/Redis 尚未作为本次实验运行。

## Day 11 实验模板（待执行）

记录 CPU、内存、操作系统版本、JVM 参数、数据库/Redis/压测工具版本、连接池、数据生成种子和规模、索引定义、Git 版本及未提交差异。

固定硬件、数据规模和并发，分别比较 SQL 索引前后、缓存关闭/开启；记录预热、持续时间、重复次数及冷/热缓存。保存原始结果与 EXPLAIN，记录吞吐量、平均延迟、P95、错误率与错误分类。

预约争抢单独验证成功数、失败原因、最终容量和预约记录，不能用吞吐量代替正确性证明。仓库已有 JMeter 文件 src/test/jmeter/petclinic_test_plan.jmx，尚未验证其适用于新增业务。
