# Prism AML 认证接口

Wave 0 提供登录、刷新令牌和查询当前用户三个接口。本地默认基址为 `http://127.0.0.1:8080`。两个 `POST` 接口接收 `Content-Type: application/json`。

| 方法 | 路径 | 认证方式 |
| --- | --- | --- |
| `POST` | `/api/auth/login` | 请求体中的用户名和密码 |
| `POST` | `/api/auth/refresh` | 请求体中的刷新令牌 |
| `GET` | `/api/auth/me` | `Authorization: Bearer <accessToken>`，账号须具有 `ANALYST`、`RISK_ADMIN` 或 `SYS_ADMIN` 角色 |

## 登录

`POST /api/auth/login` 校验 MySQL 中的账号凭据，并签发访问令牌和刷新令牌。`username` 和 `password` 为必填字符串。用户名长度上限为 64，密码长度上限为 72，密码经 UTF-8 编码后最多 72 字节。

```json
{
  "username": "analyst",
  "password": "<演示账号密码>"
}
```

成功时返回 HTTP `200` 和 `Cache-Control: no-store`。

```json
{
  "code": 0,
  "message": "成功",
  "data": {
    "accessToken": "<访问 JWT>",
    "refreshToken": "<刷新 JWT>",
    "tokenType": "Bearer",
    "expiresIn": 900
  }
}
```

`expiresIn` 是新访问令牌的有效时长，单位为秒。默认访问令牌有效期为 15 分钟，刷新令牌有效期为 7 天，可通过 `PRISM_JWT_ACCESS_TTL` 和 `PRISM_JWT_REFRESH_TTL` 配置。

## 刷新访问令牌

`POST /api/auth/refresh` 使用有效刷新令牌签发新的访问令牌。`refreshToken` 为必填字符串，长度上限为 4096。

```json
{
  "refreshToken": "<登录返回的 refreshToken>"
}
```

成功时返回 HTTP `200`、`Cache-Control: no-store` 和与登录一致的响应结构。用返回的 `accessToken` 更新请求头。响应中的 `refreshToken` 保持原值和原到期时间，刷新令牌到期后需重新登录。

## 查询当前用户

`GET /api/auth/me` 从当前账号授权返回用户资料。前端按 `menus` 生成导航，并用 `permissions` 中的权限码控制菜单和按钮显示。成功时返回 HTTP `200`。

| `data` 字段 | 类型 | 含义 |
| --- | --- | --- |
| `userId` | 整数 | 用户标识 |
| `username` | 字符串 | 登录用户名 |
| `displayName` | 字符串 | 显示名称 |
| `roles` | 字符串数组 | 当前角色代码 |
| `permissions` | 字符串数组 | 已分配的菜单及按钮权限码 |
| `menus` | 对象数组 | 已授权的菜单项，父子关系由 `parentCode` 表示 |

以下响应节选展示分析员的图谱导航及增量穿透权限。

```json
{
  "code": 0,
  "message": "成功",
  "data": {
    "userId": 1,
    "username": "analyst",
    "displayName": "演示风控分析员",
    "roles": ["ANALYST"],
    "permissions": ["menu:graph", "menu:graph:explorer", "graph:expand"],
    "menus": [
      {
        "code": "menu:graph",
        "name": "图谱追踪",
        "parentCode": null,
        "path": null,
        "sortOrder": 20
      },
      {
        "code": "menu:graph:explorer",
        "name": "资金交易图谱",
        "parentCode": "menu:graph",
        "path": "/graph",
        "sortOrder": 10
      }
    ]
  }
}
```

菜单的 `code` 与对应权限码一致。`name` 用于显示菜单名称，`path` 为前端路由且可为 `null`，`sortOrder` 用于同级排序。一级导航的 `parentCode` 为 `null`。

## 错误响应

成功时 `code` 为 `0`。认证接口出错时，`code` 使用对应的 HTTP 状态值，`data` 为 `null`。应用返回 HTTP `401` 时同时发送 `WWW-Authenticate: Bearer`。

| HTTP 状态 | 常见原因 |
| --- | --- |
| `400` | 必填字段为空、字段超长或 JSON 无法解析 |
| `401` | 凭据无效，账号锁定或禁用，令牌缺失、无效、已过期或用途不匹配 |
| `403` | 已认证账号缺少接口要求的角色 |
| `500` | 服务端处理请求时发生内部错误 |

```json
{
  "code": 401,
  "message": "认证失败或登录已过期",
  "data": null
}
```

浏览器联调默认允许 `http://localhost:5173` 和 `http://127.0.0.1:5173`，来源通过 `PRISM_CORS_ALLOWED_ORIGINS` 配置。预检由 CORS 过滤器处理，未获授权的来源会收到 HTTP `403`。

[认证控制器](../../backend/src/main/java/com/prism/aml/module/auth/AuthController.java) · [后端配置](../../backend/src/main/resources/application.yml) · [联调记录](../testing/WAVE_0_API_SMOKE_TEST.md)
