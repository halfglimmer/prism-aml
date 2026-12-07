# Prism AML 系统审计接口

`GET /api/system/logs` 分页查询 MySQL 审计记录。请求携带 `Authorization: Bearer <accessToken>`，要求 `SYS_ADMIN` 和 `ops:audit:view`。本地默认基址为 `http://127.0.0.1:8080`。[认证接口](AUTH_API.md)

## 查询参数和响应

```http
GET /api/system/logs?page=1&size=20&logType=EXCEPTION&success=false
```

| 参数 | 类型 | 默认值与取值 |
| --- | --- | --- |
| `page` | 整数 | 默认 `1`，最小为 `1` |
| `size` | 整数 | 默认 `20`，范围 `1–100` |
| `logType` | 枚举 | 可选，`LOGIN`、`OPERATION`、`EXCEPTION` |
| `success` | 布尔值 | 可选，`true` 或 `false` |

结果按创建时间与 ID 倒序，`data` 包含 `page`、`size`、`total`、`records`。每条记录包含 `id`、`logType`、`userId`、`username`、`action`、`httpMethod`、`requestPath`、`clientIp`、`success`、`detail`、`createdAt`。

## Wave 1 记录的写操作

| `action` | 对应操作 |
| --- | --- |
| `etl.simulate` | 生成仿真批次 |
| `etl.upload` | 上传并导入流水 |
| `graph.rebuild` | 重建图谱投影 |
| `graph.algorithms` | 运行 PageRank 和 Louvain |
| `graph.annotation.upsert` | 新增或更新标注 |
| `graph.annotation.delete` | 删除标注 |

操作成功时写入 `OPERATION`，进入审计方法后发生异常时写入 `EXCEPTION`。异常详情包含异常类型，若有明确的业务 HTTP 状态与原因，也会一并保存。页码或筛选参数无效时返回 `400`，访问令牌无效返回 `401`，权限不足返回 `403`。

## Wave 2 记录的写操作

| 操作域 | `action` |
| --- | --- |
| 规则与任务 | `rule.create`、`rule.update`、`rule.toggle`、`rule.delete`、`rule.task.create`、`rule.task.cancel` |
| 标签 | `rule.tag.create`、`rule.tag.update`、`rule.tag.delete` |
| 预警与案件 | `alert.dispose`、`alert.review`、`alert.test-push`、`case.create`、`case.update` |
| 用户与系统 | `system.user.create`、`system.user.update`、`system.user.status`、`system.user.reset-password`、`system.role.permissions`、`system.config.update`、`system.backup`、`system.restore` |

[审计控制器](../../backend/src/main/java/com/prism/aml/module/system/SystemLogController.java) · [审计切面](../../backend/src/main/java/com/prism/aml/module/system/AuditLogAspect.java) · [真实双库联调记录](../testing/WAVE_1_API_INTEGRATION_TEST.md)
