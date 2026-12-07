# Prism AML Wave 2 真实双库联调

Wave 2 验收通过 HTTP 和真实 STOMP 会话检查从生成流水、图算法、规则命中到预警、处置、案件、统计及恢复的链路。集成测试为两个波次分别启动 MySQL 8.0 和 Neo4j 5.26 容器，加载原有 14 张表与图约束。备份和恢复在测试专用目录和独立数据库执行。

2026 年 12 月 7 日执行 `mvn -f backend/pom.xml clean verify` 并成功生成 JAR。Wave 1 的 4 组回归测试与 Wave 2 的 2 组测试全部通过，失败、错误和跳过均为 0。

新 JAR 在 `http://127.0.0.1:8080` 通过本地只读检查。风控管理员查询到 9 条规则，分析员雷达返回 9 类分布，系统管理员读取到 4 项配置，`/ws/info` 返回 WebSocket 可用。

## 复测命令

在 Docker 引擎运行的环境中，从仓库根目录执行完整构建。

```powershell
mvn -f backend/pom.xml clean verify
```

只验证 Wave 2 时可指定测试类。

```powershell
mvn -f backend/pom.xml -Dtest=WaveTwoIntegrationTest test
```

Maven 的逐项结果保存在 `backend/target/surefire-reports/`。完整用例含 Wave 1 的四组回归检查及以下两组 Wave 2 检查。[Wave 1 联调记录](WAVE_1_API_INTEGRATION_TEST.md) · [Wave 2 集成测试源码](../../backend/src/test/java/com/prism/aml/WaveTwoIntegrationTest.java)

## 全链路用例

| 阶段 | 验收断言 |
| --- | --- |
| 生成数据 | 系统管理员生成九类 Wave 1 仿真流水并运行图算法，九类种子映射完整且生成社区 |
| 连接预警流 | 原生 WebSocket 和 SockJS 连接均通过带 JWT 的 STOMP 订阅，收到管理员联调消息 |
| 提交检测任务 | 按覆盖仿真流水的窗口创建异步 `FULL` 任务，任务详情和分页可查询，执行日志包含命中及新增预警计数 |
| 核对九类证据 | 遍历全部预警页，检查九种手法均命中。记录的地址、关键哈希、路径、实际指标和阈值可通过接口读取 |
| 高危推送和幂等 | 原生 STOMP 收到真实 `HIGH` 预警，用消息 ID 可以读取已提交的预警。重复全量任务命中相同证据仍复用原预警。同窗口增量任务新增命中为零 |
| 误报与阈值 | 将仿真对敲预警处置为 `FALSE_POSITIVE`，钱包融合分下降。规则和任务评估中已核实样本的误报率均为 1。提高环路回流率阈值后，在该仿真窗口内预计命中降为零。另以五至六跳阈值试算验证剥离链 |
| 预警复核与案件 | 风控管理员可复核升级并指定移交对象。两个预警归并为案件，校验金额、去重后的预警 ID、图谱快照和处置进展 |
| 雷达和报告 | 查询九类风险分布、资金总额、预警趋势、处置统计与社区风险，验证 CSV 和 Markdown 下载 |
| 权限与恢复 | 删除分析员的图谱查看授权后，原 JWT 即时收到 `403`，恢复授权后同一 JWT 可访问。系统管理员备份后修改 MySQL 与 Neo4j，再恢复到备份中的图谱计数、案件和配置。旧 JWT 失效 |

## 配置与鉴权用例

验证了规则新增、条件查询、阈值更新、启停和删除，标签新增、更新、筛选和删除，以及用户新增、更新角色、锁定、解锁与重置密码。旧令牌在状态变更后失效，重置密码后仅新密码可以登录。系统参数拒绝总和不为 1 的风险权重。分析员访问规则写入及预警联调推送接口返回 `403`。

[规则与任务](../api/RULES_API.md) · [预警与案件](../api/ALERTS_CASES_API.md) · [态势与报表](../api/ANALYTICS_API.md) · [系统运维](../api/SYSTEM_OPERATIONS_API.md)

[Wave 2 发布前接口复测](WAVE_2_API_SMOKE_TEST.md)
