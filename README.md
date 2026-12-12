<div align="center">
  <img src="frontend/public/favicon.svg" width="56" height="56" alt="Prism AML Logo" />
  <h1>棱镜 AML / Prism AML</h1>
  <p>面向反洗钱（AML）研判的链上交易追踪与资金图谱分析平台</p>

  <p>
    <img src="https://img.shields.io/badge/Java-17-orange?logo=openjdk" alt="Java 17" />
    <img src="https://img.shields.io/badge/Spring%20Boot-3.2.12-brightgreen?logo=springboot" alt="Spring Boot 3.2.12" />
    <img src="https://img.shields.io/badge/Vue-3-4FC08D?logo=vuedotjs" alt="Vue 3" />
    <img src="https://img.shields.io/badge/TypeScript-5-3178C6?logo=typescript" alt="TypeScript" />
    <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql" alt="MySQL 8.0" />
    <img src="https://img.shields.io/badge/Neo4j-5.26-008CC1?logo=neo4j" alt="Neo4j 5.26" />
  </p>
</div>

棱镜 AML 是一个面向反洗钱研判的链上交易分析平台。它将交易导入和质量校验、资金图谱、规则检测、实时预警、案件复核及系统审计串成一套工作流。分析员可以从预警沿上下游追踪资金并整理证据，风控管理员可以试算规则、复核线索并归并案件，系统管理员可以维护账号权限与双库数据。

从交易导入或仿真开始，依次完成图谱构建、规则检测、预警处置、案件归档以及审计与备份。

## 目录

- [功能概览](#功能概览)
- [系统架构](#系统架构)
- [快速启动](#快速启动)
- [角色与演示流程](#角色与演示流程)
- [数据导入格式](#数据导入格式)
- [接口速览](#接口速览)
- [项目结构](#项目结构)
- [构建、验收与排查](#构建验收与排查)
- [声明](#声明)

## 功能概览

| 模块 | 主要能力 |
| --- | --- |
| 态势与报表 | 查看待处理预警、风险分布、趋势与重点钱包。支持日、周、月统计及 CSV、Markdown 导出。 |
| 资金图谱 | 查看钱包、交易与跨链关系。从地址或交易哈希展开上下游，多跳追踪检查交易时间顺序。增量展开时固定已有节点坐标，使用 PageRank 表现节点重要性，用 Louvain 识别社群。 |
| 地址与交易档案 | 在同页抽屉查看地址画像、资金往来、风险标签和关联预警。支持标注、备注、路径高亮与图谱快照。 |
| 全局搜索 | 按 `Ctrl+K` 查找钱包、交易、标签备注和案件，按权限进入对应工作台。界面支持 Dark Intel 和 Light Explorer 双主题。 |
| 规则与检测 | 维护九类洗钱手法规则和阈值。使用历史样本试算调整前后的命中与误报表现，运行全量或增量任务，查看执行日志并取消待执行任务。 |
| 预警与案件 | 通过 WebSocket 接收预警，查看证据与触发阈值，执行核实、误报、升级和复核。将预警归并为案件，挂载图谱快照、记录研判进展并结案。 |
| 数据与运维 | 导入 CSV 或 JSON，生成可配置的仿真批次，检查质量与隔离明细，维护双库图谱、用户权限、审计日志、系统参数及备份。 |

内置仿真覆盖花洒分流、高频跑分、混币器交互、DeFi / NFT 异常、剥离链、OTC 团伙、匿名币网关、跨链跳转和循环对敲。规则命中作为研判线索，并在预警中附带触发指标与证据。

### 界面预览

> 系统运行截图目录为 `assets/screenshots/` 。

| 态势雷达与风险分布 | 资金图谱追踪与地址档案抽屉 |
| :---: | :---: |
| ![态势雷达](assets/screenshots/radar-dashboard.png) | ![资金图谱与档案抽屉](assets/screenshots/graph-explorer.png) |

## 系统架构

```mermaid
flowchart LR
    Browser[Vue 情报工作台] -->|HTTP REST /api| API[Spring Boot 后端]
    API -->|STOMP /topic/alerts| Browser
    API --> MySQL[(MySQL 8.0)]
    API --> Neo4j[(Neo4j 5.26)]
    API --> Snapshot[双库备份目录]
```

| 层级 | 技术与职责 |
| --- | --- |
| 前端 | Vue 3、TypeScript、Vite、Vue Router、Pinia、Element Plus。使用 AntV G6 4.8 渲染资金图谱，ECharts 渲染雷达与统计图表。 |
| 后端 | Java 17、Spring Boot 3.2.12、Spring Security、JJWT、MyBatis-Plus、Spring Data Neo4j。使用 STOMP 和 SockJS 支持实时通知。 |
| MySQL | 保存用户、权限、风险规则、检测任务、预警、案件、导入批次和审计等业务数据。 |
| Neo4j | 保存钱包、转账及跨链关系，支持邻域展开、社群识别和交易路径查询。PageRank、Louvain 在应用层实现，运行无需 Neo4j GDS 插件。 |
| 持久化 | 两个数据库各自使用 Docker 数据卷。系统管理员可从应用内创建双库快照并按快照恢复。 |

## 快速启动

准备 Java 17、Maven 3、Node.js 22 和带有 Compose V2 的 Docker（建议为 Docker 分配至少 **2–4 GB** 可用内存，以确保 MySQL 与 Neo4j 容器稳定运行）。以下命令以 Windows PowerShell 为例，在 Bash 中可用 `cp` 代替 `Copy-Item`。

### 1. 获取源码并配置环境

```powershell
git clone https://github.com/halfglimmer/prism-aml.git
cd prism-aml
Copy-Item docker-env/.env.example docker-env/.env
```

打开 `docker-env/.env`，设置 `MYSQL_PASSWORD`、`MYSQL_ROOT_PASSWORD` 和 `NEO4J_PASSWORD`。运行下面的命令生成密钥，将输出填入 `PRISM_JWT_SECRET`。

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$rng.Dispose()
[Convert]::ToBase64String($bytes)
```

在 Bash 中可用 `openssl rand -base64 32`。把实际的数据库口令、JWT 密钥和备份文件保存在本地。

### 2. 启动 MySQL 和 Neo4j

```powershell
docker compose -f docker-env/docker-compose.yml up -d --wait
docker compose -f docker-env/docker-compose.yml ps -a
```

MySQL 和 Neo4j 应显示健康。首次启动创建业务表、演示账号和基础权限，Neo4j 初始化容器执行约束脚本后以退出码 `0` 结束。

### 3. 打包并启动后端

在仓库根目录执行以下命令，让后端从 `docker-env/.env` 读取连接配置。

```powershell
mvn -f backend/pom.xml -DskipTests package
java -jar backend/target/prism-aml-0.1.0-SNAPSHOT.jar
```

要体验空库的一键演示，启动后端时在 JAR 路径后追加 `--prism.demo.enabled=true`。启用后，分析员可以在态势雷达页生成仿真数据、计算图指标并触发检测。

### 4. 启动前端

另开终端，在仓库根目录执行以下命令。

```powershell
cd frontend
npm ci
npm run dev
```

| 服务 | 默认入口 |
| --- | --- |
| 前端工作台 | `http://127.0.0.1:5173` |
| 后端 API | `http://127.0.0.1:8080/api` |
| MySQL | `127.0.0.1:3306` |
| Neo4j Browser | `http://127.0.0.1:7474` |
| Neo4j Bolt | `bolt://127.0.0.1:7687` |

前端开发服务器把 `/api` 和 `/ws` 转发到 `127.0.0.1:8080`。后端改用其他地址时，在启动前端的环境中设置 `PRISM_BACKEND_URL`。从其他前端地址访问时，将该地址加入后端的 `PRISM_CORS_ALLOWED_ORIGINS`。

本地双库备份默认写入后端工作目录下的 `.prism-backups/`，可通过 `PRISM_OPERATIONS_BACKUP_DIR` 指定目录。

## 角色与演示流程

登录页提供三种演示角色快捷填充按钮（对应 `docker-env/mysql/init/01_init_mysql.sql` 初始化的本地账号；如需直接调用登录接口，可在该初始化脚本中查看默认密码）。界面按菜单和按钮权限显示入口，服务端对接口独立鉴权。

| 账号 | 角色 | 适合体验的功能 |
| --- | --- | --- |
| `analyst` | 风控分析员（`ANALYST`） | 态势雷达、图谱追踪、标签备注、实时预警、预警处置与快照导出 |
| `risk_admin` | 风控管理员（`RISK_ADMIN`） | 风险统计、规则与阈值试算、检测任务、标签字典、预警复核与案件管理 |
| `sys_admin` | 系统管理员（`SYS_ADMIN`） | 数据导入与仿真、图谱维护、用户角色、系统审计、双库备份和恢复 |

### 快速体验

> **前置条件**：启动后端时需在 JAR 路径后追加 `--prism.demo.enabled=true`（见[快速启动第 3 步](#3-打包并启动后端)），否则界面不会显示演示数据初始化入口。

以启用演示开关的空库启动，点击 `analyst`，进入态势雷达后选择「初始化演示数据」。按进度查看生成交易、计算图谱和执行检测。检测完成后打开一条预警，查看实测指标、阈值和关联路径，再从地址进入图谱工作台。

### 完整研判

1. **系统管理员准备数据。** 在数据流水线上传文件或生成仿真批次。查看成功数、重复数和隔离行，检查图谱统计并重算 PageRank 与 Louvain。
2. **风控管理员配置检测。** 在规则工作室选择规则试算，再保存参数。在检测任务页选择规则集、时间窗口和运行类型。
3. **分析员处理预警。** 打开预警证据，核实、标记误报或升级。进入图谱扩展路径、添加标注并下载 JSON 快照。
4. **风控管理员复核并归档。** 在待审核升级列表复核预警，选中相关线索归并为案件。将 JSON 快照导入案件，维护研判进展和结案总结。兼具图谱和案件权限的账号可以直接从图谱快照对话框完成绑定。
5. **系统管理员审计与备份。** 按用户、模块、类型、状态和时间筛选日志并导出。需要恢复数据时，选择备份并确认，恢复后重新登录。

## 数据导入格式

支持 UTF-8 CSV 或顶层为数组的 JSON。单个文件最多 5 MB、20,000 条交易。支持 `ETH`、`TRON`、`BSC`、`BTC`，地址应符合对应链格式。交易哈希为 64 位十六进制，可带 `0x`，用于文件内和库内去重。`timestamp` 使用 Unix 毫秒或 ISO 8601，`amount` 为正数，`gasFee` 可省略。

```csv
txHash,fromAddress,toAddress,chain,amount,currency,timestamp,gasFee
0x00000000000000000000000000000000000000000000000000000000000000c9,0x0000000000000000000000000000000000000065,0x0000000000000000000000000000000000000066,ETH,100,USDT,2025-01-01T12:00:00Z,0.05
```

使用示例数据执行检测时，选择覆盖对应交易时间的检测窗口。上传或仿真成功后可查看批次质量明细，修正隔离行后重新导入。

## 接口速览

登录返回访问令牌和刷新令牌。调用受保护接口时传入 `Authorization: Bearer <accessToken>`，权限由服务端根据用户角色和按钮权限校验。普通 JSON 响应包含 `code`、`message`、`data`，下载接口直接返回文件。预警客户端订阅 STOMP 主题 `/topic/alerts`。

| 功能 | 主要接口 |
| --- | --- |
| 认证 | `POST /api/auth/login` · `POST /api/auth/refresh` · `GET /api/auth/me` |
| 导入与仿真 | `POST /api/etl/upload` · `POST /api/etl/simulate` · `GET /api/etl/batches` |
| 图谱 | `GET /api/graph/stats` · `POST /api/graph/expand` · `GET /api/graph/dossier/{address}` · `POST /api/graph/algorithms/run` |
| 搜索 | `GET /api/omni/search?q=<关键词>` |
| 规则与任务 | `GET /api/rules` · `POST /api/rules/{id}/simulate-threshold` · `POST /api/rules/tasks` · `GET /api/rules/tags` |
| 预警 | `GET /api/alerts` · `POST /api/alerts/{id}/dispose` · `POST /api/alerts/{id}/review` · `/ws` |
| 案件 | `GET /api/cases` · `POST /api/cases` · `PUT /api/cases/{id}` |
| 统计与报告 | `GET /api/analytics/radar` · `GET /api/analytics/reports` · `GET /api/analytics/reports/export` |
| 系统运维 | `GET /api/system/users` · `GET /api/system/logs` · `POST /api/system/backup` · `POST /api/system/restore/{backupId}` |

## 项目结构

```text
prism-aml/
├── frontend/                  # Vue 3 + TypeScript + Vite 情报工作台
│   └── src/
│       ├── api/               # Axios 封装、REST 接口定义与类型模型
│       ├── components/        # G6 图谱画布、地址档案抽屉、全局搜索与实时预警抽屉
│       ├── layouts/           # 情报工作台主框架（IntelShell）
│       ├── lib/               # 图谱布局计算与数据格式化工具
│       ├── stores/            # Pinia 状态管理（认证、预警、研判调查、主题）
│       └── views/             # 登录页、态势雷达、图谱工作台与业务管理视图
├── backend/                   # Spring Boot 3.2 后端服务
│   └── src/main/java/com/prism/aml/
│       ├── common/            # 全局异常处理、图写入锁、分页与统一响应体
│       ├── config/            # 双库配置、安全策略、调度与 STOMP WebSocket 配置
│       ├── security/          # JWT 令牌过滤与 RBAC 细粒度权限评估
│       └── module/            # 核心业务模块（etl / graph / rule / alert / cases / analytics / system 等）
└── docker-env/                # MySQL 8.0 与 Neo4j 5.26 编排、环境变量模板与初始化脚本
```

## 构建、验收与排查

- **前端构建**。在 `frontend/` 运行 `npm run build`，执行 TypeScript 检查并生成 `frontend/dist/`。静态托管时，将页面路由回退到 `index.html`，并代理 `/api` 及支持升级连接的 `/ws`。
- **后端打包**。在项目根目录运行 `mvn -f backend/pom.xml -DskipTests package`，在 `backend/target/` 下生成可执行 JAR。
- **功能覆盖验证**。已完成多角色权限隔离、双库数据同步与备份恢复、增量图谱坐标锁定、九类洗钱规则阈值试算、实时预警推送及报表导出等全链路验证。
- **后端启动失败**。检查 `docker-env/.env` 中的数据库口令和 Base64 JWT 密钥，确认从仓库根目录启动且容器健康。如果旧数据卷初始化时用了不同密码，应按现有库凭据配置连接或清理旧数据卷后重建。
- **前端接口或实时通知连接失败**。检查 `PRISM_BACKEND_URL`、反向代理的 WebSocket 升级配置、`PRISM_CORS_ALLOWED_ORIGINS` 及账号权限。
- **停止本地环境**。停止前后端进程，并运行 `docker compose -f docker-env/docker-compose.yml stop`。数据库卷保留以供下次启动。

## 声明

本项目内置的区块链地址、实体标签与交易流水均为仿真生成的测试数据，仅用于反洗钱图谱分析技术研究与系统演示，不构成任何真实合规或执法依据。