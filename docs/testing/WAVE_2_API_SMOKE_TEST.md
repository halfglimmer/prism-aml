# Prism AML Wave 2 发布前接口复测

2026 年 12 月 8 日复测 Wave 0 至 Wave 2。真实 MySQL 8.0 与 Neo4j 5.26 集成测试共 6 组，全部通过。运行中的本地 JAR 通过 76 项 HTTP 检查，其中 Wave 0 有 24 项，Wave 1 有 14 项，Wave 2 有 38 项。

## 接口分类

| 分类 | HTTP 接口数 | 验证范围 |
| --- | ---: | --- |
| [认证](../api/AUTH_API.md) | 3 | 三类账号登录、JWT 刷新、用户资料、令牌用途和 CORS 预检 |
| [数据导入与仿真](../api/ETL_API.md) | 4 | CSV/JSON 清洗、九类仿真、批次查询、重复哈希与批次恢复 |
| [图谱查询与维护](../api/GRAPH_API.md) | 7 | 统计、重建、PageRank/Louvain、时间序穿透、钱包档案、标注与删除 |
| [全局搜索](../api/OMNI_API.md) | 1 | 地址、交易、标签、备注及案件搜索、分组权限 |
| [系统审计](../api/SYSTEM_AUDIT_API.md) | 1 | 操作及异常日志、分页筛选、管理员权限 |
| [规则与检测任务](../api/RULES_API.md) | 15 | 规则、任务、阈值试算、误报重算、标签字典、取消任务 |
| [预警与案件](../api/ALERTS_CASES_API.md) | 10 | 预警查询、CSV 下载、处置、复核、测试推送、案件归并与进展更新 |
| [态势与统计报表](../api/ANALYTICS_API.md) | 3 | 雷达、日周月聚合、CSV 和 Markdown 导出 |
| [用户权限与双库运维](../api/SYSTEM_OPERATIONS_API.md) | 13 | 用户、角色、菜单按钮授权、令牌失效、参数、备份和恢复 |
| **合计** | **57** | 另含原生 WebSocket、SockJS 与 STOMP |

## 真实双库回归

`mvn -f backend/pom.xml clean verify` 完成构建与打包。Wave 1 的 4 组测试和 Wave 2 的 2 组测试通过，失败、错误、跳过均为 0。测试在隔离容器中执行并加载仓库初始化脚本。九类规则的写入和推送，以及备份恢复都使用独立测试数据。

- Wave 1 验证 CSV/JSON 去重与清洗、九类仿真、图算法、三大聚合接口、地址和交易标注、审计以及中断批次恢复。[Wave 1 集成测试](WAVE_1_API_INTEGRATION_TEST.md)
- Wave 2 验证全部九类规则写入预警、原生 STOMP 的真实高危推送和 SockJS 消息接收。误报处置更新钱包评分及误报率，同一窗口重跑去重，阈值试算保持只读。
- Wave 2 验证案件归并、雷达与报表、RBAC 变更即时生效，以及 MySQL 14 张表和 Neo4j 图谱的快照恢复。恢复后旧令牌失效。[Wave 2 集成测试](WAVE_2_API_INTEGRATION_TEST.md)

## 本地 HTTP 结果

本地 JAR 位于 `http://127.0.0.1:8080`，连接已运行的 Docker 环境。复测时有 9 条规则，图谱包含 0 个钱包、0 条转账边和 0 条跨链边。查询、鉴权、导出和只读阈值试算在本地执行。

| 范围 | `200` | `400` | `401` | `403` | `404` | 总数 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Wave 0 | 13 | 3 | 7 | 1 | 0 | 24 |
| Wave 1 | 6 | 2 | 0 | 3 | 3 | 14 |
| Wave 2 | 21 | 3 | 0 | 11 | 3 | 38 |
| **合计** | **40** | **8** | **7** | **15** | **6** | **76** |

| Wave 2 核验项 | 结果 |
| --- | --- |
| 规则、任务、标签 | 规则过滤、效果评估、空时间窗口试算、任务和标签读取返回 `200`。超出分页或参数阈值的请求返回 `400`，不存在的任务返回 `404`。分析员取消任务返回 `403` |
| 预警、案件 | 组合筛选和分页返回 `200`，预警 CSV 含正确表头和附件响应头。缺少导出权限的角色收到 `403`，随机未知 ID 的预警及案件返回 `404` |
| 雷达与报表 | 验证 9 类雷达分布、日周月趋势，以及 CSV 和 Markdown 的文件类型与附件响应头。无效统计粒度返回 `400` |
| 用户与运维 | 系统管理员可读取用户、角色、权限、配置和备份清单。低权限角色访问用户、备份和恢复返回 `403` |
| SockJS | `GET /ws/info` 返回 `200`，响应的 `websocket` 为 `true` |

## 独立环境的任务取消

另起一套 MySQL 与 Neo4j 容器，将测试 JAR 的任务轮询间隔调为 10 分钟。用风控管理员提交异步任务后，在后台领取任务前执行取消，随后检查持久化状态。

| 操作 | HTTP 状态 | 核验结果 |
| --- | --- | --- |
| 提交检测任务 | `200` | 返回 `PENDING` |
| 取消待执行任务 | `200` | 返回 `CANCELLED` 和结束时间 |
| 查询任务详情 | `200` | 状态仍为 `CANCELLED`，命中数为 0 |
| 再次取消 | `409` | 已取消任务拒绝重复取消 |

## 复测命令

启动 Docker 引擎后，从仓库根目录运行。

```powershell
mvn -f backend/pom.xml clean verify
```

本地服务启动后，按认证接口说明取得三个角色的访问令牌，再核对各自的查询入口。

```powershell
$base = 'http://127.0.0.1:8080'
Invoke-RestMethod "$base/api/rules?enabled=true" -Headers @{ Authorization = "Bearer $riskAccessToken" }
Invoke-RestMethod "$base/api/analytics/radar" -Headers @{ Authorization = "Bearer $analystAccessToken" }
Invoke-RestMethod "$base/api/system/configs" -Headers @{ Authorization = "Bearer $sysAccessToken" }
Invoke-RestMethod "$base/ws/info"
```

[认证与令牌示例](../api/AUTH_API.md) · [Wave 0 冒烟测试](WAVE_0_API_SMOKE_TEST.md)
