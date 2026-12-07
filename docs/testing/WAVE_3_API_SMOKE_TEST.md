# Wave 3 发布前接口复测

2026-12-08（Asia/Shanghai）在独立 Docker Compose 项目中使用 MySQL 8.0、Neo4j 5.26 和 Chromium 复测。启用演示入口的后端监听 `127.0.0.1:18080`，另启动默认配置的后端监听 `127.0.0.1:18081`。前端通过 `127.0.0.1:5174` 的代理连接首个后端。页面截图取自此次隔离环境的仿真数据。

## 新增演示接口

| 请求 | HTTP | 核验结果 |
| --- | --- | --- |
| 未登录调用 `GET /api/demo/initialize` 或 `POST /api/demo/initialize/SIMULATE` | 401 | 两个请求均要求登录 |
| `risk_admin`、`sys_admin` 查询进度或提交 `SIMULATE` | 403 | 两个角色均被拒绝 |
| 分析员读取空库进度 | 200 | 批次、任务和统计为空，`calculated=false` |
| 分析员在初始化前调用 `ALGORITHMS` 或 `DETECT` | 409 | 两个阶段均校验前置条件 |
| 分析员提交未定义阶段 | 400 | 拒绝无效枚举值 |
| 默认配置实例的进度查询和仿真写入 | 404 | 演示路由未注册 |
| 开启演示的新实例向已存在钱包的图谱提交 `SIMULATE` | 409 | 拒绝重新初始化，图统计保持一致 |
| 浏览器按顺序发起 `SIMULATE`、`ALGORITHMS`、`DETECT` | 200 | 三阶段均成功，异步任务最终为 `SUCCEEDED` |
| 分析员依次重放三个已完成阶段 | 200 | 返回同一批次、种子地址、任务及命中数，重放前后图统计相同 |
| 用对应角色查询导入批次、检测任务和雷达 | 200 | 批次和任务可读回，九类规则均有命中 |

复测执行 32 项 HTTP 检查，含身份登录与双库核对。浏览器另执行三阶段初始化并接收到原生 STOMP 推送。本次空库生成 293 个钱包、767 笔转账、2 条跨链关系和 13 个 Louvain 社群。任务汇总 338 次命中。每次仿真使用独立种子，统计值会随批次变化。[演示 API 契约](../api/DEMO_API.md)

## 前端接口与页面证据

| 页面 | 对应接口 | 截图 |
| --- | --- | --- |
| 三角色登录 | `POST /api/auth/login`、`GET /api/auth/me` | [登录页](screenshots/wave-3/01-login.png) |
| 空库引导 | `GET /api/graph/stats`、`GET /api/demo/initialize` | [初始化前](screenshots/wave-3/02-empty-demo.png) |
| 初始化后的态势雷达 | `GET /api/analytics/radar`、`GET /api/analytics/reports` | [雷达与趋势](screenshots/wave-3/03-radar.png) |
| 实时预警抽屉 | `/ws`、STOMP `/topic/alerts` | [检测消息](screenshots/wave-3/04-live-alerts.png) |
| OTC 图谱与 440 px 档案 | `POST /api/graph/expand`、`GET /api/graph/dossier/{address}` | [暗色图谱](screenshots/wave-3/05-graph-dark.png) · [亮色图谱](screenshots/wave-3/06-graph-light.png) |
| 交易哈希检索 | `GET /api/omni/search?q=...` | [Omnibox 结果](screenshots/wave-3/07-omni.png) |

- 剥离链点击「+1跳下游」后由 2 个节点扩到 4 个，扩图请求携带两个已有 ID，两份实际下载的快照中共同钱包的 `x/y` 完全相同。
- 内联地址标注经 `POST /api/graph/annotations` 写入，刷新档案能读回标签与备注，经 `DELETE /api/graph/annotations/{id}` 删除后，重新查询对应图谱标签已刷新。
- OTC 样本中 8 个钱包同属一个社群，核心钱包 PageRank 为 0.84994，其他成员约为 0.243。验证包络开关、双时间滑块和金额筛选。跨链样本快照包含真实 `BRIDGE_LINK`。Omnibox 支持方向键和回车定位交易档案。
- 阻断浏览器原生握手后，SockJS 通过同一代理收到管理员测试消息。三条真实请求收到 401 时只发出一次 `POST /api/auth/refresh`，三条请求均成功重放，STOMP 使用新令牌重连。
- 在档案中打开 OTC 预警证据，验证指标与阈值，点击「核实」调用 `POST /api/alerts/{id}/dispose`，返回 `CONFIRMED`。

![OTC 社群图谱与钱包档案](screenshots/wave-3/05-graph-dark.png)

[Wave 3 浏览器验收记录](WAVE_3_UI_TEST.md) · [前端使用指南](../frontend/WAVE_3_FRONTEND.md)
