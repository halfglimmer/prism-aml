# Prism AML 规则与检测任务接口

本地基址为 `http://127.0.0.1:8080`。携带 `Authorization: Bearer <accessToken>`，使用 `RISK_ADMIN` 及相应按钮权限。JSON 响应使用 `Result<T>`。分页接口默认 `page=1&size=20`，每页最多 100 条，返回 `page`、`size`、`total`、`records`。[认证接口](AUTH_API.md)

| 方法 | 路径 | 按钮权限 |
| --- | --- | --- |
| `GET` | `/api/rules` | `rules:view` |
| `POST` | `/api/rules` | `rules:update` |
| `PUT`、`DELETE` | `/api/rules/{id}` | `rules:update` |
| `PATCH` | `/api/rules/{id}/toggle` | `rules:toggle` |
| `POST` | `/api/rules/tasks` | `tasks:start` |
| `GET` | `/api/rules/tasks`、`/api/rules/tasks/{id}` | `tasks:view` |
| `POST` | `/api/rules/tasks/{id}/cancel` | `tasks:cancel` |
| `GET` | `/api/rules/evaluation` | `rules:effectiveness:view` |
| `POST` | `/api/rules/{id}/simulate-threshold` | `rules:effectiveness:view` |
| `GET` | `/api/rules/tags` | `tags:view` |
| `POST` | `/api/rules/tags` | `tags:write` |
| `PUT`、`DELETE` | `/api/rules/tags/{id}` | `tags:write` |

## 规则配置

列表支持 `q`（名称或规则代码）、`typology`、`enabled`。新增时提供 `ruleCode`、`ruleName`、`typology` 和 `paramsJson`。权重 `weight` 的范围为 `0–1`，`priority` 的范围为 `0–65535`，值小的规则先执行。`effectiveStart` 和 `effectiveEnd` 使用 ISO-8601 时刻，有效期按任务执行时间检查。更新时可只传要改的字段，`paramsJson` 作为整体替换，显式传 `effectiveEnd: null` 表示清除失效时间。`PATCH` 可传 `{"enabled":false}`，空请求体表示反转。已有预警或检测任务引用的规则可停用，删除请求会返回 `409`。

| 手法 | 主要阈值字段 |
| --- | --- |
| `FAN_OUT_SPRAY` | `windowMinutes`、`minRecipients`、`minTotalAmount`、`currency` |
| `HIGH_FREQ_TURNOVER` | `windowHours`、`minTransfers`、`maxRetentionRatio`、`maxHoldingSeconds`、`currency` |
| `MIXER_INTERACTION` | `targetTagCodes`、`minTaintScore`、`minEqualTransfers`、`maxPropagationHops`、`windowHours` |
| `DEFI_NFT_ANOMALY` | `targetTagCodes`、`minAmount`、`currency`、`minValuationDeviationRatio`。偏离率使用图边的参考估值字段，缺少参考估值的标签交互仍按金额阈值检测 |
| `PEEL_CHAIN_RELAY` | `minHops`、`maxHops`（3–6）、`minAmountDecreaseRatio`、`windowHours` |
| `OTC_CLUSTER_SETTLE` | `windowHours`、`minClusterSize`、`maxClusterSize`、`minInternalTransfers`、`minPairReciprocity`、`minDensity` |
| `PRIVACY_COIN_EXIT` | `targetTagCodes`、`maxHops`（1–3）、`windowHours` |
| `CROSS_CHAIN_HOPPING` | `targetTagCodes`、`minBridgeHops`、`maxHops`（跨链切换次数上限）、`minDistinctChains`、`windowHours` |
| `CYCLIC_WASH_TRADING` | `minReturnRatio`、`windowHours`。环路固定三跳且时间严格递增 |

## 检测任务

```json
{
  "taskName": "按天全量检测",
  "taskType": "FULL",
  "windowStart": "2026-12-04T00:00:00Z",
  "windowEnd": "2026-12-07T23:59:59Z",
  "async": true
}
```

省略 `ruleIds` 时选取所有已启用且生效的规则。通过 `ruleIds` 可选最多 100 个规则 ID。`FULL` 检查整个窗口，`INCREMENTAL` 使用各规则最近已完成任务的结束时间作为水位，要求命中的末笔交易晚于该水位。重复命中的规则与路径保持同一预警编号。

任务默认异步执行，`async: false` 会尝试立即执行。图谱写入正在进行时，已创建的任务由后台继续处理。状态为 `PENDING`、`RUNNING`、`SUCCEEDED`、`FAILED` 或 `CANCELLED`。列表支持 `status`、`taskType`。详情含 `hitCount`、`execLog`、`accuracyRate`、`falsePositiveRate`。执行日志区分命中和新增预警。取消待执行任务成功时返回 `CANCELLED` 和 `finishedAt`。再次取消或取消其他非待执行状态的任务返回 `409`。[任务取消实测](../testing/WAVE_2_API_SMOKE_TEST.md#独立环境的任务取消)

## 效果评估与阈值试算

`GET /api/rules/evaluation` 按规则返回 `hitCount`、`verifiedCount`、`falsePositiveCount`、`accuracyRate`、`falsePositiveRate` 和 `coverage`。准确率和误报率以已核实的正常或误报结论为分母，未核实样本时返回 `null`。覆盖率为该规则预警中不同主钱包数占当前图谱钱包总数的比例。

阈值试算接收 `paramsJson` 和可选的 `windowStart`、`windowEnd`，默认使用截至当前时刻的七天窗口。新参数覆盖相关阈值，两组均执行实际检测，返回 `before` 与 `after` 的 `hitCount`、`labeledCount`、`falsePositiveCount`、`falsePositiveRate`。预计误报率使用对应证据已核实的历史样本，试算只读。

## 标签维护

列表支持 `targetType` 和 `enabled` 筛选。新增需提供 `tagCode`、`tagName`、`targetType`、`riskLevel`、`riskWeight`，可附 `description` 和 `enabled`。目标类型为 `ADDRESS`、`TRANSACTION` 或 `BOTH`。风险等级为 `LOW`、`MEDIUM`、`HIGH`，权重范围为 `0–1`。更新沿用同一代码并同步图谱。仿真依赖或已有标注引用的标签可停用，删除请求返回 `409`。

[规则控制器](../../backend/src/main/java/com/prism/aml/module/rule/RuleController.java) · [检测引擎](../../backend/src/main/java/com/prism/aml/module/rule/RuleDetectionEngine.java)
