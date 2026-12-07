# Prism AML Wave 0 接口冒烟测试

2026 年 12 月 7 日在 `http://127.0.0.1:8080` 对运行中的后端 JAR 执行 24 项 HTTP 检查，全部通过。测试覆盖当前三个认证接口，使用已经启动的 `prism-aml` Docker 环境。[接口契约](../api/AUTH_API.md)

## 测试环境

| 项目 | 实测值 |
| --- | --- |
| 后端制品 | `backend/target/prism-aml-0.1.0-SNAPSHOT.jar` |
| 后端运行时 | Java 17，Spring Boot 3.2.12 |
| MySQL | 容器健康，主机端口 `3306`，三组账号均可通过认证 |
| Neo4j | 容器健康，HTTP `7474`、Bolt `7687`，约束初始化进程退出码为 `0` |
| JWT 配置 | JAR 读取 `docker-env/.env`，三组账号的 `expiresIn` 均为 `900` 秒 |

## 通过用例

| 接口或检查项 | 测试场景 | 实际 HTTP 状态 | 用例数 |
| --- | --- | --- | ---: |
| `POST /api/auth/login` | 三个演示账号使用正确密码登录 | `200` | 3 |
| `POST /api/auth/login` | 密码错误、用户名不存在 | `401` | 2 |
| `POST /api/auth/login` | 缺少密码、JSON 格式错误 | `400` | 2 |
| `GET /api/auth/me` | 三个账号分别使用登录令牌和刷新后取得的访问令牌查询资料 | `200` | 6 |
| `GET /api/auth/me` | 缺少令牌、无效 JWT、使用刷新令牌查询资料 | `401` | 3 |
| `POST /api/auth/refresh` | 三个账号使用有效刷新令牌换取新访问令牌 | `200` | 3 |
| `POST /api/auth/refresh` | 无效 JWT、使用访问令牌刷新 | `401` | 2 |
| `POST /api/auth/refresh` | 缺少 `refreshToken` | `400` | 1 |
| `OPTIONS /api/auth/me` | 允许的本地来源和未配置的来源 | `200`、`403` | 2 |
| **合计** | | | **24** |

接口响应均符合 `Result<T>`。七个 `401` 响应携带 `WWW-Authenticate: Bearer`，六个成功的登录及刷新响应携带 `Cache-Control: no-store`。刷新返回新的访问令牌和原刷新令牌。对允许的来源，预检响应确认了请求来源和 `Authorization` 请求头。

## 三类角色的实测授权

| 演示账号 | 角色 | 菜单数 | 权限码数 | 确认已授权 | 确认未授权 |
| --- | --- | ---: | ---: | --- | --- |
| `analyst` | `ANALYST` | 6 | 21 | `graph:expand` | `rules:update` |
| `risk_admin` | `RISK_ADMIN` | 9 | 30 | `rules:update` | `ops:users:write` |
| `sys_admin` | `SYS_ADMIN` | 4 | 27 | `ops:users:write` | `graph:expand` |

权限码数包含菜单与按钮权限。每个返回的菜单都有对应权限码，子菜单的父菜单也出现在该账号的菜单列表中。三组用户资料都未包含密码字段。

## 复测命令

从仓库根目录启动 JAR 时，先确认 Docker 服务已就绪，并在 `docker-env/.env` 中配置数据库连接和 JWT 密钥。[环境变量模板](../../docker-env/.env.example)

```powershell
java -jar backend/target/prism-aml-0.1.0-SNAPSHOT.jar
```

另开 PowerShell 7 窗口。按提示输入 `analyst` 的演示密码，依次检查登录、查资料、刷新，以及两种令牌的用途校验。

```powershell
$base = 'http://127.0.0.1:8080/api/auth'
$password = Read-Host '请输入 analyst 的演示密码' -MaskInput
$loginBody = @{ username = 'analyst'; password = $password } | ConvertTo-Json -Compress
$pair = (Invoke-RestMethod "$base/login" -Method Post -ContentType 'application/json' `
    -Body $loginBody -StatusCodeVariable loginStatus).data
Remove-Variable password, loginBody

$null = Invoke-RestMethod "$base/me" -Headers @{ Authorization = "Bearer $($pair.accessToken)" } `
    -StatusCodeVariable meStatus
$refreshBody = @{ refreshToken = $pair.refreshToken } | ConvertTo-Json -Compress
$renewed = (Invoke-RestMethod "$base/refresh" -Method Post -ContentType 'application/json' `
    -Body $refreshBody -StatusCodeVariable refreshStatus).data
$null = Invoke-RestMethod "$base/me" -Headers @{ Authorization = "Bearer $($renewed.accessToken)" } `
    -StatusCodeVariable renewedStatus
$wrongPurpose = Invoke-WebRequest "$base/me" -Headers @{ Authorization = "Bearer $($pair.refreshToken)" } `
    -SkipHttpErrorCheck
$wrongRefreshBody = @{ refreshToken = $pair.accessToken } | ConvertTo-Json -Compress
$wrongRefresh = Invoke-WebRequest "$base/refresh" -Method Post -ContentType 'application/json' `
    -Body $wrongRefreshBody -SkipHttpErrorCheck

[pscustomobject]@{
    Login = $loginStatus
    Profile = $meStatus
    Refresh = $refreshStatus
    RenewedProfile = $renewedStatus
    RefreshTokenUsedForProfile = $wrongPurpose.StatusCode
    AccessTokenUsedForRefresh = $wrongRefresh.StatusCode
}
```

按输出顺序，预期状态为 `200`、`200`、`200`、`200`、`401`、`401`。
