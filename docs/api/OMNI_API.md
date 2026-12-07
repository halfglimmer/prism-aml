# Prism AML 全局搜索接口

`GET /api/omni/search?q={keyword}` 用于工作台全局搜索。请求携带 `Authorization: Bearer <accessToken>`，要求 `ANALYST` 或 `RISK_ADMIN`，并具有 `omni:search`。本地默认基址为 `http://127.0.0.1:8080`。[认证接口](AUTH_API.md)

## 检索条件与匹配方式

`q` 为必填查询参数，最长 180 字符，服务端去除首尾空白。中文等非 ASCII 搜索词使用 URL 编码。成功时 HTTP 状态为 `200`，`Result.code` 为 `0`。四个结果组均为数组，各最多 5 项。

| `data` 分组 | 匹配条件 | 每项字段 |
| --- | --- | --- |
| `addresses` | 钱包地址精确或前缀匹配，精确匹配优先 | `address`、`chain`、`riskLevel`、`riskScore` |
| `transactions` | 交易哈希精确或前缀匹配，十六进制查询可省略 `0x` | `txHash`、`fromAddress`、`toAddress`、`chain`、`timestamp` |
| `labels` | 已登记标注的标签代码、标签名称或研判备注包含关键词 | `id`、`targetType`、`targetValue`、`tagCode`、`tagName`、`note` |
| `cases` | 案件编号精确或前缀匹配，案件标题包含关键词 | `caseNo`、`title`、`typology`、`status` |

以下查询搜索包含「混币器」的标注及其他分组中的匹配项。

```powershell
$query = [Uri]::EscapeDataString('混币器')
Invoke-RestMethod "http://127.0.0.1:8080/api/omni/search?q=$query" `
    -Headers @{ Authorization = "Bearer $accessToken" }
```

单组无匹配时返回空数组。空白或超长关键词返回 `400`，缺少有效访问令牌返回 `401`，角色或按钮权限不足返回 `403`。

[Omnibox 控制器](../../backend/src/main/java/com/prism/aml/module/omni/OmniController.java) · [真实双库联调记录](../testing/WAVE_1_API_INTEGRATION_TEST.md)
