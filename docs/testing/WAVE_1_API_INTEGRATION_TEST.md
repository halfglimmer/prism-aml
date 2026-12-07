# Prism AML Wave 1 接口集成测试

2026 年 12 月 7 日复测了当前的 16 个业务接口。Wave 1 的 13 个接口通过了 4 组真实双库集成测试。运行中的本地 JAR 通过了 38 项 HTTP 检查，其中 24 项针对 Wave 0 认证，14 项针对 Wave 1 查询、参数校验和权限边界。

## 测试环境

| 范围 | 环境 | 结果 |
| --- | --- | --- |
| 真实双库集成 | Spring Boot 随机端口，Testcontainers 启动独立的 MySQL 8.0 和 Neo4j 5.26，加载仓库的 SQL 与 Cypher 初始化脚本 | 4 项通过，失败、错误和跳过均为 0 |
| 本地 HTTP 核验 | `http://127.0.0.1:8080` 的 Wave 1 JAR，连接已启动的 `prism-aml` Docker 环境 | 38 项通过 |
| Maven 构建 | Java 17、Spring Boot 3.2.12，执行 `mvn -f backend/pom.xml clean verify` | `BUILD SUCCESS` |

仿真、上传与数据变更用例在独立测试容器执行。本地环境用于认证、查询及权限核验，实测图谱包含 0 个钱包、0 条转账边和 0 条跨链边。

## Wave 1 接口覆盖

| 方法和路径 | 真实双库验证结果 |
| --- | --- |
| `POST /api/etl/simulate` | 默认返回九类种子，Neo4j 转账数与 MySQL 批次成功计数一致。两条跨链关联分别连接 ETH 到 TRON 和 TRON 到 BSC |
| `POST /api/etl/upload` | CSV 和 JSON 均可导入。CSV 重传只增加重复计数，非法地址和非正金额进入隔离明细。BTC 合法地址成功建图 |
| `GET /api/etl/batches` | 分页返回批次记录 |
| `GET /api/etl/batches/{batchId}` | 使用仿真返回的批次号查询状态与质量报告，成功计数与写入结果一致 |
| `POST /api/graph/rebuild` | 重建成功，返回的统计与随后查询的统计一致 |
| `GET /api/graph/stats` | 返回钱包、转账、跨链边、社区及风险等级计数 |
| `POST /api/graph/algorithms/run` | 返回 20 轮 PageRank。花洒归集中心与 OTC 核心承兑商的 PageRank 均超过其直接邻居平均值的两倍，且各组核心钱包与直接邻居归入同一社区 |
| `POST /api/graph/expand` | 支持入向和出向穿透、跨链关联、时间和金额过滤。传入 `existingNodeIds` 后，只返回新增钱包及与其相关的边。实测倒序路径被过滤 |
| `GET /api/graph/dossier/{address}` | 返回钱包与风险分、社区同伴、对手方、近期转账、人工标注和关联预警证据 |
| `POST /api/graph/annotations` | 地址重复打标复用标注 ID，交易标签同步到转账边并更新钱包风险。无效标签返回 `400` |
| `DELETE /api/graph/annotations/{id}` | 删除后 MySQL 记录及图投影同步更新，钱包标签风险下降 |
| `GET /api/omni/search` | 验证地址前缀、无 `0x` 哈希、中文标签与备注、案件编号与标题，地址结果上限为 5 |
| `GET /api/system/logs` | 操作和异常日志可按类型与成功状态查询，分析员访问返回 `403` |

恢复用例在隔离环境使 MySQL 仿真标签写入失败，接口按预期返回 `500`。再次运行图算法后，服务依据 Neo4j 的批次转账补齐 MySQL 记录、同步标签并把批次置为 `SUCCEEDED`。[集成测试源码](../../backend/src/test/java/com/prism/aml/WaveOneIntegrationTest.java)

## 本地运行服务的 HTTP 复测

| 范围 | 场景 | HTTP 状态 | 数量 |
| --- | --- | --- | ---: |
| Wave 0 | 三个角色登录、读取资料、刷新令牌、用新令牌再查资料，及允许来源的预检 | `200` | 13 |
| Wave 0 | 缺少密码、JSON 损坏、缺少刷新令牌 | `400` | 3 |
| Wave 0 | 错误密码、未知账号、访问令牌缺失或无效、令牌用途互换、刷新令牌无效 | `401` | 7 |
| Wave 0 | 拒绝未配置来源的预检 | `403` | 1 |
| Wave 1 | 批次列表、管理员和分析员读取图谱统计、分析员和风控管理员搜索、管理员筛选审计日志 | `200` | 6 |
| Wave 1 | 批次页码为零、穿透跳数为四 | `400` | 2 |
| Wave 1 | 风控管理员访问图谱统计、系统管理员使用搜索、分析员读取审计日志 | `403` | 3 |
| Wave 1 | 查询不存在的批次、从不存在的钱包穿透、查询不存在的钱包档案 | `404` | 3 |
| **合计** | | | **38** |

核验同时检查了统一响应体、认证失败时的 Bearer 响应头、JWT 签发响应的 `no-store`，以及批次和审计分页字段。三种演示账号刷新后均可继续读取原账号资料。[Wave 0 认证复测命令](WAVE_0_API_SMOKE_TEST.md#复测命令)

## 复测命令

在 Docker 引擎运行的环境中，从仓库根目录执行下列命令。Maven 自动启动集成测试所需的独立数据库并在测试结束时回收。

```powershell
mvn -f backend/pom.xml clean verify
```

详细用例结果保存在 `backend/target/surefire-reports/com.prism.aml.WaveOneIntegrationTest.txt`。

本地 JAR 已运行时，可用认证接口获取系统管理员的访问令牌，保存为 `$adminAccessToken`，再执行以下查询。

```powershell
$base = 'http://127.0.0.1:8080'
$headers = @{ Authorization = "Bearer $adminAccessToken" }
Invoke-RestMethod "$base/api/etl/batches?page=1&size=5" -Headers $headers
Invoke-RestMethod "$base/api/graph/stats" -Headers $headers
Invoke-RestMethod "$base/api/system/logs?page=1&size=5&logType=OPERATION" -Headers $headers
```

[数据导入与仿真接口](../api/ETL_API.md) · [图谱接口](../api/GRAPH_API.md) · [全局搜索接口](../api/OMNI_API.md) · [系统审计接口](../api/SYSTEM_AUDIT_API.md)
