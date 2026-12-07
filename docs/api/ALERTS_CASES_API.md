# Prism AML 预警与案件接口

HTTP 请求携带 `Authorization: Bearer <accessToken>`，本地基址为 `http://127.0.0.1:8080`。JSON 响应使用 `Result<T>`，分页默认 `page=1&size=20`。

| 方法 | 路径 | 角色和权限 |
| --- | --- | --- |
| `GET` | `/api/alerts`、`/api/alerts/{id}` | `ANALYST` 或 `RISK_ADMIN`，`alerts:history:view` |
| `GET` | `/api/alerts/export` | `ANALYST` 或 `RISK_ADMIN`，`alerts:history:export` |
| `POST` | `/api/alerts/{id}/dispose` | `ANALYST`，`alerts:handle` |
| `POST` | `/api/alerts/{id}/review` | `RISK_ADMIN`，`alerts:review`，升级或移交还需 `alerts:escalate` |
| `POST` | `/api/alerts/test-push` | `RISK_ADMIN` 配合 `alerts:escalate`，或 `SYS_ADMIN` 配合 `ops:audit:view` |
| `GET` | `/api/cases`、`/api/cases/{id}` | `RISK_ADMIN`，`cases:view` |
| `POST` | `/api/cases` | `RISK_ADMIN`，`cases:create` 和 `cases:attach-evidence` |
| `PUT` | `/api/cases/{id}` | `RISK_ADMIN`，`cases:update`。结案需 `cases:close`，更新快照需 `cases:attach-evidence` |

## 查询和处置预警

预警列表和 CSV 导出支持组合筛选 `startTime`、`endTime`、`riskLevel`、`typology`、`ruleId`、`status`、`walletAddress`。时间使用 ISO-8601 时刻，按预警创建时间筛选。详情与列表条目包含 `id`、`alertNo`、`walletAddress`、`txHash`、`ruleId`、`ruleCode`、`typology`、`riskScore`、`riskLevel`、`evidenceJson`、`status`、`assigneeId`、`reviewComment`、`createdAt`、`updatedAt`。

预警级别按检测证据的规则分评级。钱包档案中的风险分融合了规则、图谱和标签三个维度。[钱包风险档案](GRAPH_API.md#地址全息档案)

| `evidenceJson` 字段 | 含义 |
| --- | --- |
| `taskId` | 生成该预警的任务 |
| `addresses`、`txHashes`、`path` | 涉及地址、关键交易哈希与有向关系证据，`path` 可包含跨链边 |
| `actual`、`thresholds` | 实测指标与检测所用阈值 |
| `observedAt`、`amount` | 最后命中事件的 Unix 毫秒时间和证据金额 |
| `reviewOutcome`、`lastAction` | 已核实结论和最近处置或复核操作，完成相应操作后返回 |

处置与复核都接收 `status` 和可选 `comment`。`status` 可为 `CONFIRMED`、`FALSE_POSITIVE`、`ESCALATED` 或 `CLOSED`。管理员复核时可以附上 `assigneeId` 移交给启用且未锁定的用户。处置结果即时进入规则效果评估，已结案预警的进一步复核由风控管理员执行。

## 订阅实时预警

原生 WebSocket 使用 `ws://127.0.0.1:8080/ws`。SockJS 使用 `http://127.0.0.1:8080/ws`，其协商入口为 `/ws/info`。来源由 `PRISM_CORS_ALLOWED_ORIGINS` 配置。

在 STOMP `CONNECT` 帧设置原生头 `Authorization: Bearer <accessToken>`，连接成功后订阅 `/topic/alerts`。订阅者需为 `ANALYST` 或 `RISK_ADMIN` 并具有 `alerts:subscribe`。连接、订阅和投递均校验权限。检测任务提交后，`HIGH` 和 `MEDIUM` 新预警以预警 DTO 广播，`evidenceJson` 位于消息顶层。推送最多附 10 条关系、10 个交易哈希和 20 个钱包地址，较长证据包含 `truncated` 标记和原始计数，可用预警详情取得完整证据。管理员的测试推送使用 `evidenceJson.test: true` 区分联调消息。

## 案件归并与更新

`POST /api/cases` 接收 `title`、`alertIds`、可选的 `summary` 和 `graphSnapshotJson`，限 1–200 条预警 ID，重复 ID 自动去重。快照是前端提交的 JSON 对象。案件金额汇总不同交易哈希的账面金额，币种沿用各交易原始链上单位。主地址按同地址预警数优先，其次按风险分确定。

`GET /api/cases` 支持 `q`（标题或案件编号前缀）和 `status`。案件状态为 `OPEN`、`INVESTIGATING` 或 `CLOSED`。详情返回 `caseNo`、`title`、`typology`、`involvedAmount`、`leadAddress`、`graphSnapshotJson`、`alertIds`、`status`、`summary` 以及记录时间与创建人。`PUT` 可发送需要更新的 `title`、`status`、`summary` 或 `graphSnapshotJson`。

[预警控制器](../../backend/src/main/java/com/prism/aml/module/alert/AlertController.java) · [案件控制器](../../backend/src/main/java/com/prism/aml/module/cases/CaseController.java)
