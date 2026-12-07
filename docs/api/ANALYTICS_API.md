# Prism AML 态势雷达与统计报表接口

请求携带 `Authorization: Bearer <accessToken>`。本地默认基址为 `http://127.0.0.1:8080`。查询使用 `Result<T>`，导出直接下载文件。

| 方法 | 路径 | 角色和权限 |
| --- | --- | --- |
| `GET` | `/api/analytics/radar` | `ANALYST`，`radar:workbench:view` |
| `GET` | `/api/analytics/reports` | `ANALYST` 配合 `analytics:analyst:view`，或 `RISK_ADMIN` 配合 `analytics:risk:view` |
| `GET` | `/api/analytics/reports/export` | `ANALYST` 配合 `analytics:analyst:export`，或 `RISK_ADMIN` 配合 `analytics:risk:export` |

## 态势雷达

`data` 返回 `pendingCount`、`todayNewCount`、`highRiskWalletCount`、`trackedTotalAmount`、`trackedAmounts`、`typologyDistribution`、`topRiskWallets` 和 `recentAlerts`。今日按 UTC 计算。资金总额使用转账账面金额，`trackedAmounts` 提供分币种汇总。九类规则分布保留零值。高风险钱包和最新预警分别最多返回 10 项。

## 多维报表

`granularity` 支持 `DAY`、`WEEK`、`MONTH`，默认 `DAY`。可选 `startTime` 与 `endTime` 使用 ISO-8601 时刻，默认覆盖近 30 个 UTC 日，最大跨度 1827 天。周从周一开始，月从月初开始。结果保留没有新增预警的时间段。

| `data` 字段 | 含义 |
| --- | --- |
| `trend` | 预警趋势，每项含 `period`、`total`、`high`、`medium`、`low` |
| `riskCounts`、`riskShare` | 各风险等级预警计数及其占比 |
| `ruleRanking` | 按命中预警量排列的规则，含 ID、代码、名称与计数 |
| `dispositionFunnel` | 总量、待办、已处理、核实、误报、升级、结案与已处理占比 |
| `communityRisk` | 所选期间预警钱包涉及社区的当前成员数、高危钱包数和平均风险分 |

导出接收相同时间和粒度参数，另接收 `format=CSV|MARKDOWN|MD`。CSV 是 `section,key,metric,value` 四列，Markdown 使用同类指标表。时间参数非法返回 `400`，没有相应权限返回 `403`。

[态势报表控制器](../../backend/src/main/java/com/prism/aml/module/analytics/AnalyticsController.java)
