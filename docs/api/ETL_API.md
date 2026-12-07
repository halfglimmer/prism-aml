# Prism AML 数据导入与仿真接口

本地默认基址为 `http://127.0.0.1:8080`。所有接口要求 `SYS_ADMIN` 角色、对应的按钮权限和 `Authorization: Bearer <accessToken>`。成功响应采用 `Result<T>`，HTTP 状态为 `200`，`code` 为 `0`。[认证接口](AUTH_API.md)

| 方法 | 路径 | 按钮权限 |
| --- | --- | --- |
| `POST` | `/api/etl/simulate` | `ops:import:simulate` |
| `POST` | `/api/etl/upload` | `ops:import:upload` |
| `GET` | `/api/etl/batches` | `ops:import:view` |
| `GET` | `/api/etl/batches/{batchId}` | `ops:quality:view` |

## 生成仿真批次

`POST /api/etl/simulate` 生成交易并同步写入 MySQL 批次及 Neo4j 图谱。请求体使用 JSON，允许省略请求体或传入空对象。

| 请求字段 | 类型 | 默认值与取值 |
| --- | --- | --- |
| `noiseTxCount` | 整数 | 默认 `300`，范围 `0–10000` |
| `typologies` | 字符串数组 | 默认全部九类，最多九项，可只选部分。空数组表示只生成背景交易 |

`typologies` 支持 `FAN_OUT_SPRAY`、`HIGH_FREQ_TURNOVER`、`MIXER_INTERACTION`、`DEFI_NFT_ANOMALY`、`PEEL_CHAIN_RELAY`、`OTC_CLUSTER_SETTLE`、`PRIVACY_COIN_EXIT`、`CROSS_CHAIN_HOPPING` 和 `CYCLIC_WASH_TRADING`。背景交易数为零且手法列表为空时返回 `400`。

下面的请求只生成跨链手法，响应中的 `seedAddresses.CROSS_CHAIN_HOPPING` 可直接用于图谱穿透或地址档案查询。

```json
{
  "noiseTxCount": 0,
  "typologies": ["CROSS_CHAIN_HOPPING"]
}
```

## 上传交易文件

`POST /api/etl/upload` 使用 `multipart/form-data`，文件字段名为 `file`。支持 UTF-8 CSV 或顶层为数组的 JSON 文件。单个文件上限为 5 MB、20,000 条交易。CSV 首行使用字段名，字段顺序可调整。

```csv
txHash,fromAddress,toAddress,chain,amount,currency,timestamp,gasFee
0x00000000000000000000000000000000000000000000000000000000000000c9,0x0000000000000000000000000000000000000065,0x0000000000000000000000000000000000000066,ETH,100,USDT,1735732800000,0.05
```

| 字段 | 约束 |
| --- | --- |
| `txHash` | 必填，64 位十六进制，可带 `0x`。归一化后用于文件内和库内去重 |
| `fromAddress`、`toAddress` | 必填，按链校验。ETH 与 BSC 使用 `0x` 十六进制地址，TRON 支持 Base58Check 和 `41` 开头的十六进制格式，BTC 支持主网传统地址和 SegWit 地址 |
| `chain` | 必填，支持 `ETH`、`TRON`、`BSC`、`BTC` |
| `amount` | 必填，正数，最多 20 位整数和 18 位小数 |
| `currency` | 必填，1–16 字符，接受字母、数字、点、下划线及连字符，首字符须为字母或数字 |
| `timestamp` | 必填，正的 Unix 毫秒时间戳或 ISO-8601 时刻，如 `2025-01-01T12:00:00Z` |
| `gasFee` | 可选，非负数，默认 `0`，精度同 `amount` |

两种写入接口的 `data` 均包含 `batchId`、`status`、`qualityReport` 和 `seedAddresses`。上传返回空的 `seedAddresses` 对象。批次号示例为 `B-0123456789abcdef0123456789abcdef`。

## 查批次与质量报告

`GET /api/etl/batches?page=1&size=20` 按批次创建时间倒序返回 `data.page`、`data.size`、`data.total` 和 `data.records`。页码从 1 开始，每页最多 100 条。

`GET /api/etl/batches/{batchId}` 使用写入接口返回的批次号。列表与详情均返回 `batchId`、`fileName`、`sourceType`、`status`、`qualityReport`、`createdBy`、`createdAt`、`finishedAt`。`sourceType` 为 `FILE` 或 `SIMULATION`，写入流程使用 `RUNNING`、`SUCCEEDED`、`FAILED` 状态。

| `qualityReport` 字段 | 含义 |
| --- | --- |
| `totalCount`、`successCount`、`duplicateCount`、`invalidCount` | 总交易行数、写入数、重复数和无效行数。跨链关联边另见图谱统计 |
| `successRate`、`duplicateRate` | 对应计数除以总行数，范围 `0–1` |
| `qualityScore` | 结构有效的记录占比，范围 `0–100`。通过清洗的重复交易仍属于结构有效记录 |
| `quarantine` | 写入响应及批次详情中的异常行数组。每项含 `row`、`txHash`、`reason`，行号从第一条交易记录起算 |

`400` 表示请求参数、文件格式或页码无效，`404` 表示批次不存在。角色或按钮权限不足返回 `403`。有其他图谱写入正在执行时，写入请求可能返回 `503`。

[ETL 控制器](../../backend/src/main/java/com/prism/aml/module/etl/EtlController.java) · [真实双库联调记录](../testing/WAVE_1_API_INTEGRATION_TEST.md)
