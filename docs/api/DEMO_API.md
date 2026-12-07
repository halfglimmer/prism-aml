# Prism AML 空库演示初始化接口

仅在后端设置 `prism.demo.enabled=true` 时注册。所有请求需要有效的访问令牌、`ANALYST` 角色以及 `radar:workbench:view` 权限。默认建议保持关闭。

| 方法 | 路径 | 操作 |
| --- | --- | --- |
| GET | `/api/demo/initialize` | 读取当前后端进程的演示进度 |
| POST | `/api/demo/initialize/SIMULATE` | 在图谱空库时导入九类仿真数据和默认噪声 |
| POST | `/api/demo/initialize/ALGORITHMS` | 运行 PageRank 和 Louvain |
| POST | `/api/demo/initialize/DETECT` | 异步启动覆盖最近三天的全量检测，使用已启用规则 |

POST 请求无请求体，按表中顺序调用。各阶段复用已有服务。原有仿真、图算法与检测任务接口保留各自的 RBAC 权限。每个阶段都写入审计日志。

四个请求返回同一 `Result<T>` 结构，`data` 中包含以下字段。

| 字段 | 类型 | 含义 |
| --- | --- | --- |
| `batchId` | 字符串或 `null` | 对应的真实 ETL 批次 |
| `seedAddresses` | 对象 | 手法代码到种子钱包的映射，生成前为空 |
| `calculated` | 布尔值 | 图指标是否计算完成 |
| `taskId` | 数字或 `null` | 检测任务 ID |
| `taskStatus` | 字符串或 `null` | `PENDING`、`RUNNING`、`SUCCEEDED`、`FAILED` 或 `CANCELLED` |
| `hitCount` | 数字或 `null` | 任务当前命中数 |

已完成的阶段可重复请求并返回已有进度，失败或取消的检测可重试。缺少前置阶段或已存在钱包且当前进程未启动过演示时，返回 HTTP 409。演示进度只存在于后端进程内。进程重启后，已提交的交易、钱包、图指标和任务仍保存在数据库中。

[认证](AUTH_API.md) · [导入与仿真](ETL_API.md) · [图谱](GRAPH_API.md) · [规则与检测任务](RULES_API.md)
