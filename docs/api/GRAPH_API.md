# Prism AML 图谱查询与维护接口

所有请求使用 `Authorization: Bearer <accessToken>`。本地默认基址为 `http://127.0.0.1:8080`，成功响应采用 `Result<T>`，数据在 `data` 中。[认证接口](AUTH_API.md)

| 方法 | 路径 | 角色与按钮权限 |
| --- | --- | --- |
| `POST` | `/api/graph/rebuild` | `SYS_ADMIN`，`ops:graph:rebuild` |
| `GET` | `/api/graph/stats` | `SYS_ADMIN` 配合 `ops:graph:rebuild`，或 `ANALYST` 配合 `graph:view` |
| `POST` | `/api/graph/algorithms/run` | `SYS_ADMIN`，`ops:graph:refresh-metrics` |
| `POST` | `/api/graph/expand` | `ANALYST`，`graph:expand` |
| `GET` | `/api/graph/dossier/{address}` | `ANALYST`，`graph:dossier:view` |
| `POST` | `/api/graph/annotations` | `ANALYST`，按目标类型校验标注按钮权限 |
| `DELETE` | `/api/graph/annotations/{id}` | `ANALYST`，按目标类型校验标注按钮权限 |

## 重建与统计

`POST /api/graph/rebuild` 无请求体。它从 Neo4j 关系重新计算钱包收支与交易计数，并用 MySQL 标注刷新图谱标签和风险分。它和 `GET /api/graph/stats` 返回相同结构。

| 字段 | 含义 |
| --- | --- |
| `walletCount` | `Wallet` 节点数 |
| `transferCount`、`bridgeCount` | `TRANSFER` 边数和 `BRIDGE_LINK` 边数 |
| `riskLevels` | `HIGH`、`MEDIUM`、`LOW` 三档钱包计数 |
| `communityCount` | 已分配的不同社区数量 |

## 运行图算法

`POST /api/graph/algorithms/run` 无请求体，同步返回 `walletCount`、`weightedArcCount`、`communityCount`、`pageRankIterations`。有向加权边按钱包对汇总，权重使用交易金额的对数变换。PageRank 使用阻尼系数 `0.85`，迭代 `20` 轮后归一化到 `[0, 1]`。Louvain 在无向加权投影上划分社区。

风险总分按规则分、图谱分和标签分分别取 `50%`、`30%` 和 `20%` 加权。风险等级阈值为 `HIGH ≥ 80`、`MEDIUM ≥ 50`、`LOW < 50`。算法单次处理上限为 100,000 个钱包和 500,000 条汇总有向边，超出时返回 `422`。

## 增量穿透

`POST /api/graph/expand` 请求体为 JSON。示例地址需替换为实际图内钱包，可使用仿真返回的种子地址。

```json
{
  "centerAddress": "<图内钱包地址>",
  "direction": "OUT",
  "hops": 3,
  "minAmount": 0,
  "startTime": null,
  "endTime": null,
  "existingNodeIds": ["<画布中已有的钱包 ID>"]
}
```

| 请求字段 | 含义 |
| --- | --- |
| `centerAddress` | 必填，最长 128 字符 |
| `direction` | `IN` 为资金上游，`OUT` 为资金下游，默认 `BOTH` |
| `hops` | `1–3`，默认 `1` |
| `minAmount` | 关系的最小账面金额，默认 `0` |
| `startTime`、`endTime` | 可选，Unix 毫秒时间戳，边界包含在内 |
| `existingNodeIds` | 画布已有节点的 ID，默认为空，最多 5000 项。节点 ID 与钱包地址相同 |

查询按资金流向校验路径中边的时间单调非递减，并剔除重复访问同一钱包的路径。单方向最多取 80 条路径，`BOTH` 每个方向最多取 40 条。已有节点可作为路径中转，响应只返回新增节点，边至少连接一个新增节点。

| `data` 字段 | 含义 |
| --- | --- |
| `nodes` | 钱包数组。含 `id`、`address`、`chain`、`chains`、`totalIn`、`totalOut`、`txCount`、`pageRank`、`communityId`、`riskScore`、`riskLevel`、`tags` |
| `edges` | 关系数组。含 `id`、`source`、`target`、`type`、`txHash`、`amount`、`currency`、`timestamp`、`gasFee`、`batchId`、`chain`、`fromChain`、`toChain` 和 `tags` |
| `communities` | 涉及新增钱包的社区摘要，每项含 `communityId`、`memberCount`、`averageRiskScore` |

边的 `type` 为 `TRANSFER` 或 `BRIDGE_LINK`。跨链边用 `fromChain` 和 `toChain` 标明两端链，`txHash` 可为空。中心钱包不存在返回 `404`，跳数或时间区间无效返回 `400`。

## 地址全息档案

`GET /api/graph/dossier/{address}` 无请求体。钱包不存在时返回 `404`。

| `data` 字段 | 含义 |
| --- | --- |
| `wallet` | 钱包基础资料、总收支与图指标，字段和穿透返回的钱包一致 |
| `risk` | `totalScore`、`ruleScore`、`graphScore`、`tagScore`、`riskLevel` |
| `pageRankPercentile` | 全网 PageRank 不高于当前钱包的比例，范围 `0–100` |
| `community`、`communityMembers` | 社区摘要和同社区其他钱包。尚未分配社区时分别为 `null` 和空数组 |
| `annotations` | 钱包的人工标注，包括标签、权重和研判备注 |
| `topInboundCounterparties`、`topOutboundCounterparties` | 分别最多 10 个对手方，按账面金额排序。每项含 `address`、`totalAmount`、`txCount`、`currencies`。跨币种数据可使用币种分项展示 |
| `recentTransactions` | 按时间倒序返回最近 50 条转账边，字段和穿透返回的边一致 |
| `alerts` | 钱包地址或上述近期交易命中的预警，含预警号、规则、风险、状态及 `evidence` |

## 保存与删除标注

`POST /api/graph/annotations` 按目标类型、目标值和标签更新同一条标注。地址使用 `annotation:address:write`，交易使用 `annotation:transaction:write`。

```json
{
  "targetType": "ADDRESS",
  "targetValue": "<图内钱包地址>",
  "tagCode": "MONEY_MULE",
  "note": "复核来源与归集路径",
  "riskWeight": 0.85
}
```

`targetType` 为 `ADDRESS` 或 `TRANSACTION`，对应的 `targetValue` 为钱包地址或交易哈希。`tagCode` 或 `note` 至少提供一项。标签代码最长 64 字符，备注最长 4000 字符，权重可选，范围 `0–1`，最多四位小数。返回的标注包含 `id`、`targetType`、`targetValue`、`tagCode`、`tagName`、`note`、`riskWeight`、`updatedAt`。

`DELETE /api/graph/annotations/{id}` 使用标注的数字 ID，成功时 HTTP 状态为 `200`，`data` 为 `null`。地址标注同步到钱包，交易标注同步到转账边并参与两端钱包的标签风险计算。目标或标注不存在时返回 `404`，标签不适用时返回 `400`。

[图谱控制器](../../backend/src/main/java/com/prism/aml/module/graph/GraphController.java) · [真实双库联调记录](../testing/WAVE_1_API_INTEGRATION_TEST.md)
