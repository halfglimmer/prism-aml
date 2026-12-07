# 棱镜 AML 文档

| 分类 | 文档 | 内容 |
| --- | --- | --- |
| 系统设计 | [系统总蓝图](SYSTEM_MASTER_BLUEPRINT.md) | 产品架构、业务模块、双库模型和 BFF 契约 |
| 接口参考 | [认证接口](api/AUTH_API.md) | 登录、JWT 刷新、用户资料、RBAC 权限和错误响应 |
| 接口参考 | [数据导入与仿真](api/ETL_API.md) | 九类仿真、CSV/JSON 导入、批次分页和质量报告 |
| 接口参考 | [图谱查询与维护](api/GRAPH_API.md) | 重建、统计、图算法、增量穿透、地址档案和标注 |
| 接口参考 | [全局搜索](api/OMNI_API.md) | 地址、交易、标注和案件的分组匹配 |
| 接口参考 | [系统审计](api/SYSTEM_AUDIT_API.md) | 写操作审计、异常记录与分页筛选 |
| 接口参考 | [规则与检测任务](api/RULES_API.md) | 九类规则、任务调度、效果评估和标签字典 |
| 接口参考 | [预警与案件](api/ALERTS_CASES_API.md) | STOMP 推送、预警处置与复核、快照建案 |
| 接口参考 | [态势与统计报表](api/ANALYTICS_API.md) | 态势雷达、日周月统计以及 CSV 和 Markdown 导出 |
| 接口参考 | [用户权限与双库运维](api/SYSTEM_OPERATIONS_API.md) | RBAC、Token 失效、系统参数、备份与恢复 |
| 接口参考 | [空库演示初始化](api/DEMO_API.md) | 可选的三阶段演示入口、权限与进度契约 |
| 前端指南 | [Wave 3 情报工作台](frontend/WAVE_3_FRONTEND.md) | 本地启动、角色视角、主题、图谱与快照 |
| 测试记录 | [Wave 0 接口冒烟测试](testing/WAVE_0_API_SMOKE_TEST.md) | 本地 JAR 联调结果、验证用例和复测命令 |
| 测试记录 | [Wave 1 接口集成测试](testing/WAVE_1_API_INTEGRATION_TEST.md) | 真实双库集成测试、本地接口复测和复测命令 |
| 测试记录 | [Wave 2 真实双库联调](testing/WAVE_2_API_INTEGRATION_TEST.md) | 九类命中证据、实时推送、误报重算、案件、RBAC 和快照恢复 |
| 测试记录 | [Wave 2 发布前接口复测](testing/WAVE_2_API_SMOKE_TEST.md) | Wave 0 至 Wave 2 的接口清单、真实双库回归和 76 项本地 HTTP 检查 |
| 测试记录 | [Wave 3 浏览器联调](testing/WAVE_3_UI_TEST.md) | 三角色登录、空库初始化、实时预警、图谱坐标与内联标注 |
| 测试记录 | [Wave 3 发布前接口复测](testing/WAVE_3_API_SMOKE_TEST.md) | 新增演示 API 的权限与顺序校验、真实双库复测和页面截图 |
