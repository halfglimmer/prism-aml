# Prism AML 用户权限与双库运维接口

本地基址为 `http://127.0.0.1:8080`。所有请求使用 `Authorization: Bearer <accessToken>`，要求 `SYS_ADMIN` 及相应按钮权限。响应使用 `Result<T>`。

| 方法 | 路径 | 权限 |
| --- | --- | --- |
| `GET` | `/api/system/users` | `ops:users:view` |
| `POST` | `/api/system/users` | `ops:users:write` 和 `ops:users:assign-roles` |
| `PUT` | `/api/system/users/{id}` | `ops:users:write`，分配角色还需 `ops:users:assign-roles` |
| `PATCH` | `/api/system/users/{id}/status` | `ops:users:write` |
| `POST` | `/api/system/users/{id}/reset-password` | `ops:users:reset-password` |
| `GET` | `/api/system/roles` | `ops:roles:view` |
| `GET` | `/api/system/permissions` | `ops:permissions:view` |
| `PUT` | `/api/system/roles/{id}/permissions` | `ops:permissions:assign` |
| `GET`、`PUT` | `/api/system/configs` | 查询用 `ops:config:view`，更新用 `ops:config:write` |
| `POST` | `/api/system/backup` | `ops:backup:create` |
| `GET` | `/api/system/backups` | `ops:backup:view` |
| `POST` | `/api/system/restore/{backupId}` | `ops:backup:restore` |

## 用户、角色与权限

用户列表支持页码 `page`、每页数量 `size` 和用户名或显示名关键词 `q`。用户条目含 `id`、`username`、`displayName`、`enabled`、`locked`、`tokenVersion`、`roleIds` 及记录时间。

新增用户提交 `username`、`displayName`、`password` 和 `roleIds`，可选 `enabled`。用户修改可提交 `username`、`displayName`、`roleIds`。角色列表返回 `permissionIds`，权限列表返回菜单和按钮的 `id`、`parentId`、`code`、`name`、`type`、`path`、`sortOrder`。权限分配提交 `{"permissionIds":[...]}`，替换该角色的授权列表，下一次 API 请求就会读取新授权。

状态变更至少提交 `enabled` 或 `locked`。密码重置提交 `password`，也接受 `newPassword`，长度为 8–72 字符且 UTF-8 编码最多 72 字节。状态变更与密码重置会递增 `tokenVersion`，既有访问和刷新令牌随即失效。

## 系统配置

更新使用 `configKey`、`configValue`、可选的 `description`。以下键有运行时含义。

| 配置键 | 值与默认值 |
| --- | --- |
| `risk.weights` | 对象 `{"ruleWeight":0.5,"graphWeight":0.3,"tagWeight":0.2}`，三项各为 0–1 且和为 1。修改后重算当前图谱风险 |
| `alerts.thresholds` | 对象 `{"high":80,"medium":50}`，用于新预警等级，高危阈值须高于中危 |

## 备份与恢复

`POST /api/system/backup` 无请求体，导出 MySQL 14 张业务表和 Neo4j 的钱包及资金关系到本地 JSON，返回 `backupId`、`createdAt`、`sizeBytes`。默认目录为后端工作目录下的 `.prism-backups`，可通过 `PRISM_OPERATIONS_BACKUP_DIR` 配置。单份图快照上限为 100,000 个钱包和 500,000 条关系。快照含账号密码哈希和业务数据，清单接口只读备份元数据。

`POST /api/system/restore/{backupId}` 以指定快照替换当前业务记录和图谱。成功时返回 `backupId`、`tableCount`、`walletCount`、`relationshipCount` 和 `verified`。恢复后用户需重新登录。恢复提交前记录图谱回滚凭证，数据库写入失败时按凭证恢复原图。对当前运行环境使用恢复接口前，应选定要恢复的快照。

[系统运维控制器](../../backend/src/main/java/com/prism/aml/module/system/SystemAdministrationController.java) · [备份恢复](../../backend/src/main/java/com/prism/aml/module/system/BackupService.java) · [系统审计](SYSTEM_AUDIT_API.md)
