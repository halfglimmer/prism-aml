# 虚拟货币反洗钱监测与预警系统 —— 产品与技术总蓝图（OKLink × Arkham 融合版）

## 1. 产品定位、品牌视觉与核心设计哲学

* **产品名称**：**棱镜 AML（Prism AML —— 链上反洗钱情报终端）**
* **品牌隐喻**：洗钱分子通过混币器、跨链桥、花洒式分发将资金搅成一团混沌的“白光”；经过**「棱镜（Prism）」**折射，复杂的资金网络瞬间拆解为红（高危）、黄（可疑）、绿（正常）清晰可辨的多跳路径光谱。
* **核心痛点破局**：彻底抛弃传统“左侧树形菜单 + 列表跳转 + 表单弹窗”的后台模板，打造**单屏沉浸式链上情报工作台**。
* **双强设计基因融合**：
  1. **Arkham Intelligence（画布优先与实体情报）**：全屏交互式资金图谱（AntV G6）作为第一分析视口；利用 **PageRank** 动态映射节点大小（锁定核心归集枢纽），利用 **Louvain 社区发现** 生成半透明团伙聚类包络框（Entity Clustering）；底部悬浮控制条支持时间窗口双滑块与金额阈值实时过滤；右上角常驻 WebSocket 实时预警脉冲流。
  2. **OKLink（结构化全息检索与高密度账本）**：顶部居中 **Omnibox 全局聚合搜索框**（支持地址、交易哈希、标签、案件号秒级联想直达）；点击画布任意节点或交易不跳转页面，而是在右侧平滑滑出 **440px 全息档案抽屉（Inspector Drawer）**，集成风险评分仪表盘、地址打标、对手方资金排行与高精度流水账本。
* **双视觉主题**：默认 **Dark Intel（情报暗黑模式，Arkham 风格）**，右上角支持一键切换 **Light Explorer（亮色高对比模式，OKLink 风格，适配大屏投影演示）**。

### 1.1 Prism AML 专属矢量 Logo 规范（前端直接复用）

Logo 由三部分几何元素构成：**左侧入射白光束（原始混沌资金流） $\rightarrow$ 居中多面体棱镜（图计算与规则穿透引擎） $\rightarrow$ 右侧折射出的三色风险光谱（`#F43F5E` 高危红、`#F59E0B` 预警黄、`#10B981` 正常绿）**。

* **图标版 SVG（`64×64`，用于折叠侧边栏 `IconRail` 与浏览器 `favicon.svg`）**：
```svg
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64" width="64" height="64" fill="none">
  <defs>
    <linearGradient id="prismGlass" x1="18" y1="14" x2="46" y2="50" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#38BDF8" stop-opacity="0.9"/>
      <stop offset="55%" stop-color="#6366F1" stop-opacity="0.45"/>
      <stop offset="100%" stop-color="#0F172A" stop-opacity="0.85"/>
    </linearGradient>
    <linearGradient id="beamIn" x1="4" y1="34" x2="23" y2="30" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#94A3B8" stop-opacity="0.1"/>
      <stop offset="100%" stop-color="#F8FAFC" stop-opacity="0.95"/>
    </linearGradient>
  </defs>
  <!-- 左侧入射混沌资金流 -->
  <path d="M4 35L23 29" stroke="url(#beamIn)" stroke-width="2.6" stroke-linecap="round"/>
  <!-- 右侧折射三色风险光谱 -->
  <path d="M39 27L59 19" stroke="#F43F5E" stroke-width="2.4" stroke-linecap="round"/>
  <path d="M41 32L60 32" stroke="#F59E0B" stroke-width="2.2" stroke-linecap="round"/>
  <path d="M43 37L59 45" stroke="#10B981" stroke-width="2.2" stroke-linecap="round"/>
  <!-- 居中棱镜主体 -->
  <polygon points="32,11 15,49 49,49" fill="url(#prismGlass)" stroke="#38BDF8" stroke-width="2" stroke-linejoin="round"/>
  <!-- 棱镜内部折射高光切面 -->
  <polygon points="32,11 26,49 49,49" fill="#38BDF8" fill-opacity="0.14"/>
  <line x1="23" y1="29" x2="40" y2="31" stroke="#E0F2FE" stroke-width="1.5" stroke-opacity="0.8"/>
</svg>
```

* **完整横版 SVG（`240×64`，用于顶部导航栏 `TopBar` 与登录页主视觉）**：
```svg
<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 240 64" width="240" height="64" fill="none">
  <defs>
    <linearGradient id="prismGlassFull" x1="18" y1="14" x2="46" y2="50" gradientUnits="userSpaceOnUse">
      <stop offset="0%" stop-color="#38BDF8" stop-opacity="0.95"/>
      <stop offset="60%" stop-color="#6366F1" stop-opacity="0.5"/>
      <stop offset="100%" stop-color="#1E293B" stop-opacity="0.9"/>
    </linearGradient>
  </defs>
  <!-- 左侧图徽 -->
  <path d="M4 35L23 29" stroke="#CBD5E1" stroke-width="2.5" stroke-linecap="round"/>
  <path d="M39 27L57 19" stroke="#F43F5E" stroke-width="2.4" stroke-linecap="round"/>
  <path d="M41 32L58 32" stroke="#F59E0B" stroke-width="2.2" stroke-linecap="round"/>
  <path d="M43 37L57 45" stroke="#10B981" stroke-width="2.2" stroke-linecap="round"/>
  <polygon points="32,11 15,49 49,49" fill="url(#prismGlassFull)" stroke="#38BDF8" stroke-width="2" stroke-linejoin="round"/>
  <line x1="23" y1="29" x2="40" y2="31" stroke="#FFFFFF" stroke-width="1.5" stroke-opacity="0.85"/>
  <!-- 品牌文字 (使用 currentColor 方便自动适配暗黑/亮色主题) -->
  <text x="68" y="34" fill="currentColor" font-family="Inter, -apple-system, sans-serif" font-weight="800" font-size="21" letter-spacing="2.5">PRISM</text>
  <rect x="163" y="18" width="42" height="19" rx="4" fill="#38BDF8" fill-opacity="0.18" stroke="#38BDF8" stroke-width="1"/>
  <text x="171" y="31" fill="#38BDF8" font-family="JetBrains Mono, monospace" font-weight="700" font-size="11" letter-spacing="1">AML</text>
  <text x="69" y="49" fill="#94A3B8" font-family="PingFang SC, Microsoft YaHei, sans-serif" font-weight="500" font-size="11" letter-spacing="1.2">棱镜 · 链上反洗钱情报终端</text>
</svg>
```

---

## 2. 九种虚拟货币洗钱手法 $\rightarrow$ 系统引擎与产品映射矩阵

为使毕业设计既有业务深度又有极强的可视化表现力，系统内置**“九大洗钱手法仿真数据生成器 + 规则模板 + 标签字典”**，实现全链路闭环：

| 序号 | 洗钱手法 | 链上行为特征 | 规则引擎检测策略 | 图算法与可视化呈现 | 预设实体/地址标签 |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **1** | **钱骡子 / 花洒式** | 大额赃款先 $1 \rightarrow N$ 拆散至大量马仔账户，间隔后 $N \rightarrow 1$ 归集 | `FAN_OUT_SPRAY`（短时一对多分散转出 + 聚合金额阈值） | G6 呈现典型“蒲公英发散 $\rightarrow$ 漏斗归集”拓扑 | `MONEY_MULE`（钱骡账户） |
| **2** | **跑分（USDT赌博）** | 24小时高频小额快进快出、资金留存率极低、机械化时间间隔 | `HIGH_FREQ_TURNOVER`（时间窗口高频交易 + 余额秒清） | Louvain 聚类出高密度“跑分资金池”子图 | `GAMBLING_POOL`（赌博跑分池） |
| **3** | **混币（币混合器）** | 多笔等额转入混币合约池，切断上下游直接关联后再分批转出 | `MIXER_INTERACTION`（命中混币地址库 + 污点资金传播评分） | 混币节点显示特殊盾牌/漩涡图标，下游自动继承风险权重 | `MIXER_SERVICE`（混币器服务） |
| **4** | **NFT / DeFi 炼油** | 与高风险/无监管 DEX、NFT 合约发生异常高溢价或虚假流动性交互 | `DEFI_NFT_ANOMALY`（单笔大额异常合约交互 + 估值偏离） | Inspector 抽屉展示合约交互类型与异常资金流向 | `UNREGULATED_DEFI` / `NFT_WASH` |
| **5** | **点对点转账（P2P）** | 绕开中心化交易所，经过 $3 \sim 6$ 跳个人钱包进行剥离链（Peel Chain）转移 | `PEEL_CHAIN_RELAY`（多跳连续递减金额转移检测） | Cypher `1..3` 跳渐进式穿透，边附带流动光点动画 | `P2P_RELAY`（P2P中转节点） |
| **6** | **场外撮合（OTC私域）** | 固定小圈子成员之间高频双向/多向结算，核心承兑商资金吞吐巨大 | `OTC_CLUSTER_SETTLE`（小群体高频闭环往来检测） | **Louvain** 圈定 OTC 社群 + **PageRank** 放大核心承兑商节点 | `OTC_DESK`（高危场外承兑） |
| **7** | **匿名币（门罗币等）** | 资金经多次跳转后集中流入匿名币兑换网关，链上追踪链路在此中断 | `PRIVACY_COIN_EXIT`（资金流向匿名币兑换/跨链黑洞网关） | 画布终端节点显示“追踪中断/黑洞预警”红标提示 | `PRIVACY_GATEWAY`（匿名币网关） |
| **8** | **跨链洗钱** | 资金在 `ETH / TRON / BSC` 等多条链的跨链桥之间反复跳转混淆 | `CROSS_CHAIN_HOPPING`（短时多次跨链桥转入转出行为） | 节点带链标识徽章，Neo4j 建立 `[:BRIDGE_LINK]` 跨链关联边 | `CROSS_CHAIN_BRIDGE`（跨链桥） |
| **9** | **对敲（左手倒右手）** | 资金从 $A$ 出发经 $B \rightarrow C$ 绕行后回流至 $A$，制造虚假交易量 | `CYCLIC_WASH_TRADING`（时间单调递增 $t_1 < t_2 < t_3$ 资金闭环检测） | 画布支持一键“高亮资金环路”，红色虚线闭环闪烁 | `WASH_TRADING`（对敲关联账户） |

---

## 3. 全局空间架构与 21 个业务模块收敛方案

前端采用 **四段式情报工作台布局（App Shell）**，将 3 类角色的 **21 个模块** 优雅收敛至 **5 个一级导航域**，告别繁琐菜单：

```
+---------------------------------------------------------------------------------------------------+
| [Logo 棱镜AML]   [ 🔍 Omnibox 全局搜索: 地址 / TxHash / 案件 / 洗钱手法 (Ctrl+K) ]   [🔴实时预警(3)] [🌗] [角色] |
+------+----------------------------------------------------------------------------+---------------+
|      |                                                                            |               |
| 态势 |                                                                            |   OKLink      |
| 雷达 |                                                                            |   全息档案    |
|      |                                                                            |   右侧抽屉    |
| 图谱 |                    主工作视口 (Main Workspace Viewport)                    |  (Inspector)  |
| 追踪 |                                                                            |               |
|      |        · 在[图谱追踪]中：此处为全屏 Arkham 交互画布 (AntV G6)              | · 风险评分盘  |
| 预警 |        · 点击节点/边：右侧平滑滑出 440px Inspector 抽屉，零页面跳转        | · PageRank/团伙|
| 案件 |        · 底部悬浮 Dock：时间轴滑块 / 金额过滤 / 环路高亮 / 快照导出        | · 标签与备注  |
|      |                                                                            | · 对手方排行  |
| 策略 |                                                                            | · 交易明细表  |
| 模型 |                                                                            |               |
|      |                                                                            |               |
| 数据 |                                                                            |               |
| 运维 |                                                                            |               |
+------+----------------------------------------------------------------------------+---------------+
```

### 五大一级域与 21 个模块完整映射表（覆盖三类角色）

1. **态势雷达（Radar）**
   * `[1.2] 风险工作台`（风控分析员）：待处置预警、今日新增、高危钱包数、九大手法分布雷达图、快捷待办。
   * `[1.8] 分析员统计报表`（风控分析员） & `[2.6] 风险统计分析与报告`（风控管理员）：按日/周/月及洗钱模式、风险等级多维分析，支持一键导出 PDF/Excel 报告。
2. **图谱追踪（Graph Explorer — 核心旗舰视口）**
   * `[1.3] 资金交易图谱可视化`（风控分析员）：AntV G6 全屏画布，PageRank 半径映射 + Louvain 社区包络。
   * `[1.4] 资金链路穿透追踪`（风控分析员）：选定节点后支持 `1~3` 层上下游增量穿透展开，时间序防倒流过滤。
   * `[1.5] 可疑地址与交易标注`（风控分析员）：集成在右侧 OKLink Inspector 抽屉内，支持即时打标与备注保存。
3. **预警与案件（Alerts & Cases）**
   * `[1.6] 预警接收与处置`（风控分析员）：WebSocket 实时弹窗 + 列表处置，支持“一键飞跃至图谱研判”。
   * `[1.7] 预警记录查询`（风控分析员）：多条件组合检索与结果导出。
   * `[2.3] 预警审核与升级`（风控管理员）：复核一线结论，对团伙性/跨链重大线索升级移交。
   * `[2.4] 案件线索管理`（风控管理员）：将关联预警、地址、图谱快照归并为案件并跟踪进展。
4. **策略与模型（Rules & Taxonomy）**
   * `[2.1] 风控规则配置`（风控管理员）：可视化参数卡片配置九大洗钱规则的阈值、权重、优先级与生效时间。
   * `[2.2] 检测任务管理`（风控管理员）：发起全量/增量检测任务，配置时间窗口与规则集，查看进度日志。
   * `[2.5] 规则效果评估`（风控管理员）：同屏展示规则命中数、准确率、误报率及阈值调整前后对比图表。
   * `[2.7] 可疑标签体系管理`（风控管理员）：维护标准地址标签、交易标签与风险等级字典。
5. **数据与运维（Data & System Ops）**
   * `[3.2] 链上数据导入与清洗` + `[3.3] 图谱构建与维护` + `[3.4] 数据质量监控`（系统管理员）：整合为**横向四步向导流水线**（上传与九大手法仿真生成 $\rightarrow$ 清洗与质量体检报告 $\rightarrow$ MySQL+Neo4j 双库写入 $\rightarrow$ 触发 PageRank/Louvain 刷新）。
   * `[3.1] 用户与角色权限管理`（系统管理员）：RBAC 账号、角色、菜单与按钮级权限配置（配合 `[1.1] 登录与身份认证`）。
   * `[3.5] 系统日志审计`（系统管理员）：登录日志、操作日志、接口异常日志检索与导出。
   * `[3.6] 系统参数配置与数据备份`（系统管理员）：字典参数维护、MySQL 与 Neo4j 一键备份与恢复。

---

## 4. 标准化工程目录结构（Monorepo）

```text
prism-aml/
├── AGENTS.md                                 # ChatGPT Plus 研发执行红线与编码规范
├── docs/
│   └── SYSTEM_MASTER_BLUEPRINT.md            # 本总蓝图文档
├── docker-env/                               # 容器化基础设施与双库初始化环境
│   ├── docker-compose.yml                    # 一键编排 MySQL 8.0 + Neo4j 5.x
│   ├── .env.example                          # 数据库端口、账号密码环境变量模板
│   ├── mysql/
│   │   ├── conf/my.cnf                       # MySQL 字符集 utf8mb4 与连接参数优化
│   │   └── init/01_init_mysql.sql            # 建表脚本 + 3角色默认账号 + 9大规则初始配置
│   └── neo4j/
│       ├── init/01_constraints.cypher        # Wallet.address 与 TRANSFER.txHash 唯一性约束
│       └── plugins/                          # Neo4j APOC / GDS 插件挂载目录
├── backend/                                  # Java 17 + Spring Boot 3.2 后端工程
│   ├── pom.xml
│   └── src/main/
│       ├── resources/
│       │   └── application.yml
│       └── java/com/prism/aml/
│           ├── PrismAmlApplication.java
│           ├── common/                       # 统一响应 Result<T>、全局异常、PageResult、常量枚举
│           ├── config/                       # SecurityConfig, Neo4jConfig, WebSocketConfig, CorsConfig
│           ├── security/                     # JwtTokenProvider, JwtAuthFilter, RbacPermissionEvaluator
│           └── module/
│               ├── auth/                     # 登录认证、个人信息、Token刷新
│               ├── omni/                     # [聚合BFF] 全局 Omnibox 搜索接口
│               ├── etl/                      # 数据导入清洗、数据质量报告、九大洗钱手法仿真生成器
│               ├── graph/                    # Neo4j建图、1-3跳Cypher穿透、PageRank/Louvain计算、全息档案BFF
│               ├── rule/                     # 可配置规则引擎、检测任务调度、规则效果评估、标签字典
│               ├── alert/                    # WebSocket实时推送、预警处置、历史查询、审核升级
│               ├── cases/                    # 案件线索归并、涉案图谱快照保存
│               ├── analytics/                # 态势工作台聚合指标、多维统计报表与导出
│               └── system/                   # 用户/角色/RBAC管理、审计日志、参数配置、双库备份恢复
└── frontend/                                 # Vue 3 + Vite + TypeScript + Element Plus + AntV G6
    ├── package.json
    ├── vite.config.ts
    ├── public/
    │   └── favicon.svg                       # Prism 棱镜 64x64 矢量图标
    └── src/
        ├── main.ts
        ├── styles/
        │   ├── tokens.css                    # Dark Intel (Arkham) & Light Explorer (OKLink) CSS变量
        │   └── global.css
        ├── api/                              # 按后端模块一一对应的 Axios 请求封装
        ├── stores/
        │   ├── useAuthStore.ts               # 用户信息、JWT、菜单与按钮级权限指令 v-permission
        │   ├── useThemeStore.ts              # 暗黑/亮色主题切换
        │   ├── useAlertStore.ts              # WebSocket 实时预警连接与未读队列
        │   └── useInvestigationStore.ts      # 核心联动状态：当前画布节点/边、过滤条件、右侧抽屉选中对象
        ├── layouts/
        │   └── IntelShell.vue                # 全局四段式外壳 (TopOmnibox + IconRail + Main + RightDrawer)
        ├── components/
        │   ├── common/PrismLogo.vue          # 棱镜 AML 响应式矢量 Logo 组件（支持折叠态与双主题）
        │   ├── omni/OmniSearchModal.vue      # Ctrl+K 全局聚合搜索框
        │   ├── graph/
        │   │   ├── ArkhamCanvas.vue          # AntV G6 核心交互画布 (PageRank半径/Louvain包络/环形菜单)
        │   │   └── BottomFilterDock.vue      # 底部毛玻璃控制条 (时间双滑块/金额过滤/环路高亮/快照)
        │   ├── inspector/
        │   │   └── OklinkInspectorDrawer.vue # 右侧 440px 全息档案抽屉 (画像打标/对手方/流水账本/证据链)
        │   └── alert/
        │       └── LiveAlertDrawer.vue       # 右上角 WebSocket 实时预警抽屉
        └── views/
            ├── login/LoginView.vue
            ├── radar/RadarDashboardView.vue  # 态势雷达与统计分析
            ├── graph/GraphExplorerView.vue   # 链上追踪旗舰工作台
            ├── alert/
            │   ├── AlertCenterView.vue       # 预警接收、处置、历史检索与审核升级
            │   └── CaseManageView.vue        # 案件线索管理
            ├── rule/
            │   ├── RuleStudioView.vue        # 风控规则配置 + 同屏效果评估
            │   ├── TaskMonitorView.vue       # 检测任务管理
            │   └── TagTaxonomyView.vue       # 可疑标签体系管理
            └── ops/
                ├── DataPipelineView.vue      # 四步向导式数据导入清洗、质量监控与图谱构建
                ├── RbacManageView.vue        # 用户与角色权限管理
                └── SystemAuditView.vue       # 系统日志审计、参数配置与双库备份
```

---

## 5. 双数据库核心模型设计

### 5.1 MySQL 核心业务表（保障 ACID 事务与审计）
* `sys_user` / `sys_role` / `sys_permission` / `sys_user_role` / `sys_role_permission`：完整 RBAC 模型，预置 `ANALYST`（风控分析员）、`RISK_ADMIN`（风控管理员）、`SYS_ADMIN`（系统管理员）。
* `risk_rule`：`id`, `rule_code`（对应九大手法枚举）, `rule_name`, `typology`（洗钱手法分类）, `params_json`（阈值/时间窗口/最小跳数等）, `weight`, `priority`, `enabled`, `effective_start`, `effective_end`。
* `detection_task`：`id`, `task_name`, `task_type`（FULL/INCREMENTAL）, `window_start`, `window_end`, `rule_ids_json`, `status`, `hit_count`, `accuracy_rate`, `false_positive_rate`, `exec_log`。
* `alert_record`：`id`, `alert_no`, `wallet_address`, `tx_hash`, `rule_id`, `typology`, `risk_score`, `risk_level`（HIGH/MEDIUM/LOW）, `evidence_json`（命中路径与特征摘要）, `status`（PENDING/CONFIRMED/FALSE_POSITIVE/ESCALATED/CLOSED）, `assignee_id`, `review_comment`。
* `case_info`：`id`, `case_no`, `title`, `typology`, `involved_amount`, `lead_address`, `graph_snapshot_json`, `alert_ids_json`, `status`, `summary`。
* `address_annotation` & `tag_dict`：地址/交易自定义标签、风险权重与研判备注。
* `import_batch`：批次号、文件名、总条数、成功数、重复数、异常隔离明细 JSON、质量评分。
* `sys_audit_log` & `sys_config`：操作/登录/异常日志及系统参数字典。

### 5.2 Neo4j 原生图模型（保障毫秒级多跳穿透）
* **节点 `(:Wallet)`**：
  * `address` (Unique Constraint, 主键)
  * `chain` (String: `ETH` | `TRON` | `BSC` | `BTC`)
  * `totalIn` (Double), `totalOut` (Double), `txCount` (Long)
  * `riskScore` (Double, $0\sim100$), `riskLevel` (String: `HIGH` | `MEDIUM` | `LOW`)
  * `pageRank` (Double, 归一化重要度权重)
  * `communityId` (Long, Louvain 社区编号)
  * `tags` (List<String>, 同步自 MySQL 标签)
* **有向关系 `[:TRANSFER]`**：
  * `txHash` (Unique Constraint)
  * `amount` (Double), `currency` (String: `USDT` | `ETH` | `BTC`)
  * `timestamp` (Long, 毫秒时间戳), `gasFee` (Double), `batchId` (String)
* **跨链虚拟关联边 `[:BRIDGE_LINK]`**：连接跨链桥转出地址与目标链转入地址，支撑跨链洗钱穿透。

---

## 6. 核心计算逻辑与 BFF 聚合接口契约

### 6.1 融合风险评分公式
$$
S_{\text{total}} = \min\left(100,\; 0.50 \cdot S_{\text{rule}} + 0.30 \cdot S_{\text{graph}} + 0.20 \cdot S_{\text{tag}}\right)
$$
其中 $S_{\text{rule}}$ 为命中规则最高加权分，$S_{\text{graph}}$ 由 PageRank 分位数与局部出入度异常度映射，$S_{\text{tag}}$ 为节点及 1 跳邻居的黑灰产标签污点传播分。

### 6.2 支撑顺滑前端体验的三大核心聚合接口（BFF）
1. **`GET /api/omni/search?q={keyword}`**：聚合检索钱包地址（精确/前缀）、交易哈希、标签名称与案件编号，返回分组下拉列表（每组 Top 5），支撑 Omnibox 毫秒级响应。
2. **`GET /api/graph/dossier/{address}`**：单次请求返回右侧 OKLink Inspector 抽屉所需的全部数据：节点基础指标、`pageRank`、`communityId` 及同社区成员数、标签与备注、总收支统计、Top 10 资金对手方、最近 50 笔交易流水及命中预警证据链。
3. **`POST /api/graph/expand`**：增量图谱穿透接口。请求体：`{ centerAddress, direction: "IN"|"OUT"|"BOTH", hops: 1..3, minAmount, startTime, endTime, existingNodeIds: [] }`。后端执行带时间单调约束（$t_1 < t_2 < t_3$）的 Cypher 变长路径查询，去重后仅返回新增的 `nodes`、`edges` 和 `communities` 聚类信息，确保画布增量展开不抖动。