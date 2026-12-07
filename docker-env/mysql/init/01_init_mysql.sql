SET NAMES utf8mb4;

CREATE TABLE sys_user (
    id BIGINT NOT NULL AUTO_INCREMENT,
    username VARCHAR(64) COLLATE utf8mb4_0900_as_ci NOT NULL,
    password_hash VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    display_name VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    locked BOOLEAN NOT NULL DEFAULT FALSE,
    token_version BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_sys_user_username (username)
) ENGINE=InnoDB;

CREATE TABLE sys_role (
    id BIGINT NOT NULL AUTO_INCREMENT,
    code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(64) NOT NULL,
    description VARCHAR(255),
    PRIMARY KEY (id),
    UNIQUE KEY uk_sys_role_code (code)
) ENGINE=InnoDB;

CREATE TABLE sys_permission (
    id BIGINT NOT NULL AUTO_INCREMENT,
    parent_id BIGINT,
    code VARCHAR(96) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    name VARCHAR(100) NOT NULL,
    type ENUM('MENU', 'BUTTON') NOT NULL,
    path VARCHAR(160),
    sort_order SMALLINT UNSIGNED NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_sys_permission_code (code),
    KEY idx_sys_permission_parent_order (parent_id, sort_order),
    CONSTRAINT fk_sys_permission_parent FOREIGN KEY (parent_id) REFERENCES sys_permission (id),
    CONSTRAINT chk_sys_permission_shape CHECK (type = 'MENU' OR (parent_id IS NOT NULL AND path IS NULL))
) ENGINE=InnoDB;

CREATE TABLE sys_user_role (
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_sys_user_role_user FOREIGN KEY (user_id) REFERENCES sys_user (id) ON DELETE CASCADE,
    CONSTRAINT fk_sys_user_role_role FOREIGN KEY (role_id) REFERENCES sys_role (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE sys_role_permission (
    role_id BIGINT NOT NULL,
    permission_id BIGINT NOT NULL,
    PRIMARY KEY (role_id, permission_id),
    CONSTRAINT fk_sys_role_permission_role FOREIGN KEY (role_id) REFERENCES sys_role (id) ON DELETE CASCADE,
    CONSTRAINT fk_sys_role_permission_permission FOREIGN KEY (permission_id) REFERENCES sys_permission (id) ON DELETE CASCADE
) ENGINE=InnoDB;

CREATE TABLE risk_rule (
    id BIGINT NOT NULL AUTO_INCREMENT,
    rule_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    rule_name VARCHAR(100) NOT NULL,
    typology VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    params_json JSON NOT NULL,
    weight DECIMAL(5,4) NOT NULL,
    priority SMALLINT UNSIGNED NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    effective_start DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    effective_end DATETIME(3),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_risk_rule_code (rule_code),
    KEY idx_risk_rule_active (enabled, priority),
    CONSTRAINT chk_risk_rule_weight CHECK (weight BETWEEN 0 AND 1),
    CONSTRAINT chk_risk_rule_effective_window CHECK (effective_end IS NULL OR effective_end > effective_start),
    CONSTRAINT chk_risk_rule_params CHECK (JSON_TYPE(params_json) = 'OBJECT')
) ENGINE=InnoDB;

CREATE TABLE detection_task (
    id BIGINT NOT NULL AUTO_INCREMENT,
    task_name VARCHAR(160) NOT NULL,
    task_type ENUM('FULL', 'INCREMENTAL') NOT NULL,
    window_start DATETIME(3) NOT NULL,
    window_end DATETIME(3) NOT NULL,
    rule_ids_json JSON NOT NULL,
    status ENUM('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED') NOT NULL DEFAULT 'PENDING',
    hit_count BIGINT UNSIGNED NOT NULL DEFAULT 0,
    accuracy_rate DECIMAL(5,4),
    false_positive_rate DECIMAL(5,4),
    exec_log LONGTEXT,
    created_by BIGINT,
    started_at DATETIME(3),
    finished_at DATETIME(3),
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_detection_task_status (status, created_at),
    CONSTRAINT fk_detection_task_user FOREIGN KEY (created_by) REFERENCES sys_user (id) ON DELETE SET NULL,
    CONSTRAINT chk_detection_task_window CHECK (window_end >= window_start),
    CONSTRAINT chk_detection_task_rules CHECK (JSON_TYPE(rule_ids_json) = 'ARRAY'),
    CONSTRAINT chk_detection_task_accuracy CHECK (accuracy_rate BETWEEN 0 AND 1),
    CONSTRAINT chk_detection_task_false_positive CHECK (false_positive_rate BETWEEN 0 AND 1)
) ENGINE=InnoDB;

CREATE TABLE alert_record (
    id BIGINT NOT NULL AUTO_INCREMENT,
    alert_no VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    wallet_address VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tx_hash VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin,
    rule_id BIGINT NOT NULL,
    typology VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    risk_score DECIMAL(5,2) NOT NULL,
    risk_level ENUM('HIGH', 'MEDIUM', 'LOW') NOT NULL,
    evidence_json JSON NOT NULL,
    status ENUM('PENDING', 'CONFIRMED', 'FALSE_POSITIVE', 'ESCALATED', 'CLOSED') NOT NULL DEFAULT 'PENDING',
    assignee_id BIGINT,
    review_comment TEXT,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_alert_record_no (alert_no),
    KEY idx_alert_record_wallet (wallet_address, created_at),
    KEY idx_alert_record_tx_hash (tx_hash),
    KEY idx_alert_record_status_risk (status, risk_level, created_at),
    KEY idx_alert_record_typology (typology, created_at),
    CONSTRAINT fk_alert_record_rule FOREIGN KEY (rule_id) REFERENCES risk_rule (id),
    CONSTRAINT fk_alert_record_assignee FOREIGN KEY (assignee_id) REFERENCES sys_user (id) ON DELETE SET NULL,
    CONSTRAINT chk_alert_record_risk_score CHECK (risk_score BETWEEN 0 AND 100)
) ENGINE=InnoDB;

CREATE TABLE case_info (
    id BIGINT NOT NULL AUTO_INCREMENT,
    case_no VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    title VARCHAR(180) NOT NULL,
    typology VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    involved_amount DECIMAL(38,18) UNSIGNED NOT NULL DEFAULT 0,
    lead_address VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin,
    graph_snapshot_json JSON,
    alert_ids_json JSON NOT NULL,
    status ENUM('OPEN', 'INVESTIGATING', 'CLOSED') NOT NULL DEFAULT 'OPEN',
    summary TEXT,
    created_by BIGINT,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_case_info_no (case_no),
    KEY idx_case_info_status (status, updated_at),
    KEY idx_case_info_lead (lead_address),
    CONSTRAINT fk_case_info_creator FOREIGN KEY (created_by) REFERENCES sys_user (id) ON DELETE SET NULL,
    CONSTRAINT chk_case_info_alert_ids CHECK (JSON_TYPE(alert_ids_json) = 'ARRAY')
) ENGINE=InnoDB;

CREATE TABLE tag_dict (
    id BIGINT NOT NULL AUTO_INCREMENT,
    tag_code VARCHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tag_name VARCHAR(100) NOT NULL,
    target_type ENUM('ADDRESS', 'TRANSACTION', 'BOTH') NOT NULL,
    risk_level ENUM('HIGH', 'MEDIUM', 'LOW') NOT NULL,
    risk_weight DECIMAL(5,4) NOT NULL DEFAULT 0,
    description VARCHAR(255),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_dict_code (tag_code),
    KEY idx_tag_dict_name (tag_name),
    CONSTRAINT chk_tag_dict_weight CHECK (risk_weight BETWEEN 0 AND 1)
) ENGINE=InnoDB;

CREATE TABLE address_annotation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    target_type ENUM('ADDRESS', 'TRANSACTION') NOT NULL,
    target_value VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    tag_id BIGINT,
    tag_key BIGINT GENERATED ALWAYS AS (COALESCE(tag_id, 0)) STORED,
    risk_weight DECIMAL(5,4),
    note TEXT,
    created_by BIGINT,
    updated_by BIGINT,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_annotation_target_tag (target_type, target_value, tag_key),
    CONSTRAINT fk_annotation_tag FOREIGN KEY (tag_id) REFERENCES tag_dict (id),
    CONSTRAINT fk_annotation_creator FOREIGN KEY (created_by) REFERENCES sys_user (id) ON DELETE SET NULL,
    CONSTRAINT fk_annotation_editor FOREIGN KEY (updated_by) REFERENCES sys_user (id) ON DELETE SET NULL,
    CONSTRAINT chk_annotation_content CHECK (tag_id IS NOT NULL OR (note IS NOT NULL AND CHAR_LENGTH(TRIM(note)) > 0)),
    CONSTRAINT chk_annotation_weight CHECK (risk_weight BETWEEN 0 AND 1)
) ENGINE=InnoDB;

CREATE TABLE import_batch (
    id BIGINT NOT NULL AUTO_INCREMENT,
    batch_no VARCHAR(40) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    file_name VARCHAR(255),
    source_type ENUM('FILE', 'SIMULATION') NOT NULL DEFAULT 'FILE',
    status ENUM('PENDING', 'RUNNING', 'SUCCEEDED', 'FAILED') NOT NULL DEFAULT 'PENDING',
    total_count BIGINT UNSIGNED NOT NULL DEFAULT 0,
    success_count BIGINT UNSIGNED NOT NULL DEFAULT 0,
    duplicate_count BIGINT UNSIGNED NOT NULL DEFAULT 0,
    invalid_count BIGINT UNSIGNED NOT NULL DEFAULT 0,
    quarantine_json JSON,
    quality_score DECIMAL(5,2),
    created_by BIGINT,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    finished_at DATETIME(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_import_batch_no (batch_no),
    KEY idx_import_batch_status (status, created_at),
    CONSTRAINT fk_import_batch_creator FOREIGN KEY (created_by) REFERENCES sys_user (id) ON DELETE SET NULL,
    CONSTRAINT chk_import_batch_counts CHECK (success_count + duplicate_count + invalid_count <= total_count),
    CONSTRAINT chk_import_batch_quality CHECK (quality_score BETWEEN 0 AND 100)
) ENGINE=InnoDB;

CREATE TABLE sys_audit_log (
    id BIGINT NOT NULL AUTO_INCREMENT,
    log_type ENUM('LOGIN', 'OPERATION', 'EXCEPTION') NOT NULL,
    user_id BIGINT,
    username VARCHAR(64),
    action VARCHAR(120) NOT NULL,
    http_method VARCHAR(12),
    request_path VARCHAR(512),
    client_ip VARCHAR(45),
    success BOOLEAN NOT NULL,
    detail_json JSON,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY idx_audit_log_type_time (log_type, created_at),
    KEY idx_audit_log_user_time (user_id, created_at),
    CONSTRAINT fk_audit_log_user FOREIGN KEY (user_id) REFERENCES sys_user (id) ON DELETE SET NULL
) ENGINE=InnoDB;

CREATE TABLE sys_config (
    id BIGINT NOT NULL AUTO_INCREMENT,
    config_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    config_value JSON NOT NULL,
    description VARCHAR(255),
    updated_by BIGINT,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uk_sys_config_key (config_key),
    CONSTRAINT fk_sys_config_editor FOREIGN KEY (updated_by) REFERENCES sys_user (id) ON DELETE SET NULL
) ENGINE=InnoDB;

START TRANSACTION;

INSERT INTO sys_role (id, code, name, description) VALUES
    (1, 'ANALYST', '风控分析员', '资金追踪、调查标注、预警处置与分析统计'),
    (2, 'RISK_ADMIN', '风控管理员', '规则配置、检测任务、预警审核、案件与风险报告'),
    (3, 'SYS_ADMIN', '系统管理员', '数据管道、图谱运维、账号权限、审计与备份');

-- BCrypt cost 12; demonstration credentials are documented separately from the hashes.
INSERT INTO sys_user (id, username, password_hash, display_name) VALUES
    (1, 'analyst', '$2b$12$d4eWFmkIAbJb9E/F.0M2suYzwdLn2hbK1EzcaWOJdgGV39ri6FmxC', '演示风控分析员'),
    (2, 'risk_admin', '$2b$12$FWHy.Ats0vQSZHvxqZeL8OzKb1H5PMyEq8YD8vKpOrbHzSC98Hjs6', '演示风控管理员'),
    (3, 'sys_admin', '$2b$12$DDhQNnOxwP6EiXdnz.CVW.UBX/qv/dla0xJhgDFrRnMXorf7fQ1pe', '演示系统管理员');

INSERT INTO sys_user_role (user_id, role_id) VALUES (1, 1), (2, 2), (3, 3);

INSERT INTO sys_permission (id, parent_id, code, name, type, path, sort_order) VALUES
    (10, NULL, 'menu:radar', '态势雷达', 'MENU', NULL, 10),
    (20, NULL, 'menu:graph', '图谱追踪', 'MENU', NULL, 20),
    (30, NULL, 'menu:alerts-cases', '预警与案件', 'MENU', NULL, 30),
    (40, NULL, 'menu:rules', '策略与模型', 'MENU', NULL, 40),
    (50, NULL, 'menu:ops', '数据与运维', 'MENU', NULL, 50);

INSERT INTO sys_permission (id, parent_id, code, name, type, path, sort_order) VALUES
    (11, 10, 'menu:radar:dashboard', '风险工作台与统计', 'MENU', '/radar', 10),
    (21, 20, 'menu:graph:explorer', '资金交易图谱', 'MENU', '/graph', 10),
    (31, 30, 'menu:alerts:center', '预警中心', 'MENU', '/alerts', 10),
    (32, 30, 'menu:cases:manage', '案件线索管理', 'MENU', '/cases', 20),
    (41, 40, 'menu:rules:studio', '规则配置与效果评估', 'MENU', '/rules', 10),
    (42, 40, 'menu:rules:tasks', '检测任务管理', 'MENU', '/rules/tasks', 20),
    (43, 40, 'menu:rules:tags', '可疑标签体系', 'MENU', '/rules/tags', 30),
    (51, 50, 'menu:ops:pipeline', '数据管道', 'MENU', '/ops/data', 10),
    (52, 50, 'menu:ops:rbac', '用户与角色权限', 'MENU', '/ops/rbac', 20),
    (53, 50, 'menu:ops:audit', '审计、参数与备份', 'MENU', '/ops/audit', 30);

INSERT INTO sys_permission (parent_id, code, name, type, sort_order) VALUES
    (11, 'radar:workbench:view', '查看风险工作台', 'BUTTON', 10),
    (11, 'analytics:analyst:view', '查询分析员报表', 'BUTTON', 20),
    (11, 'analytics:analyst:export', '导出分析员 PDF/Excel 报表', 'BUTTON', 30),
    (11, 'analytics:risk:view', '查询风险统计', 'BUTTON', 40),
    (11, 'analytics:risk:export', '导出风险 PDF/Excel 报告', 'BUTTON', 50),
    (10, 'omni:search', '全局聚合检索', 'BUTTON', 60),
    (21, 'graph:view', '查看资金图谱', 'BUTTON', 10),
    (21, 'graph:dossier:view', '查看右侧全息档案', 'BUTTON', 20),
    (21, 'graph:expand', '穿透上下游资金链路', 'BUTTON', 30),
    (21, 'graph:cycle:highlight', '检测并高亮资金环路', 'BUTTON', 40),
    (21, 'graph:snapshot:export', '导出图谱快照', 'BUTTON', 50),
    (21, 'annotation:address:write', '保存地址标签与备注', 'BUTTON', 60),
    (21, 'annotation:transaction:write', '保存交易标签与备注', 'BUTTON', 70),
    (31, 'alerts:subscribe', '接收实时预警', 'BUTTON', 10),
    (31, 'alerts:handle', '处置预警', 'BUTTON', 20),
    (31, 'alerts:history:view', '查询预警记录', 'BUTTON', 30),
    (31, 'alerts:history:export', '导出预警记录', 'BUTTON', 40),
    (31, 'alerts:review', '复核预警结论', 'BUTTON', 50),
    (31, 'alerts:escalate', '升级重大预警', 'BUTTON', 60),
    (32, 'cases:view', '查看案件线索', 'BUTTON', 10),
    (32, 'cases:create', '创建案件', 'BUTTON', 20),
    (32, 'cases:update', '更新案件进度', 'BUTTON', 30),
    (32, 'cases:attach-evidence', '归并预警、地址与图谱快照', 'BUTTON', 40),
    (32, 'cases:close', '关闭案件', 'BUTTON', 50),
    (41, 'rules:view', '查看规则配置', 'BUTTON', 10),
    (41, 'rules:update', '维护规则参数、权重与生效时间', 'BUTTON', 20),
    (41, 'rules:toggle', '启停规则', 'BUTTON', 30),
    (41, 'rules:effectiveness:view', '查看规则效果评估', 'BUTTON', 40),
    (42, 'tasks:view', '查看检测任务与进度日志', 'BUTTON', 10),
    (42, 'tasks:start', '发起全量或增量检测', 'BUTTON', 20),
    (42, 'tasks:cancel', '取消检测任务', 'BUTTON', 30),
    (43, 'tags:view', '查看标签与风险等级', 'BUTTON', 10),
    (43, 'tags:write', '维护标签与风险等级', 'BUTTON', 20),
    (51, 'ops:import:view', '查看导入批次', 'BUTTON', 10),
    (51, 'ops:import:upload', '上传与清洗链上数据', 'BUTTON', 20),
    (51, 'ops:import:simulate', '生成九大手法仿真数据', 'BUTTON', 30),
    (51, 'ops:quality:view', '查看质量与隔离报告', 'BUTTON', 40),
    (51, 'ops:quality:export', '导出质量报告', 'BUTTON', 50),
    (51, 'ops:import:commit', '提交双库写入', 'BUTTON', 60),
    (51, 'ops:graph:rebuild', '构建与维护图谱', 'BUTTON', 70),
    (51, 'ops:graph:refresh-metrics', '刷新 PageRank 与 Louvain 指标', 'BUTTON', 80),
    (52, 'ops:users:view', '查看用户', 'BUTTON', 10),
    (52, 'ops:users:write', '创建、编辑与启停用户', 'BUTTON', 20),
    (52, 'ops:users:reset-password', '重置用户密码', 'BUTTON', 30),
    (52, 'ops:users:assign-roles', '分配用户角色', 'BUTTON', 40),
    (52, 'ops:roles:view', '查看角色', 'BUTTON', 50),
    (52, 'ops:roles:write', '维护角色', 'BUTTON', 60),
    (52, 'ops:permissions:view', '查看菜单和按钮权限', 'BUTTON', 70),
    (52, 'ops:permissions:assign', '分配角色权限', 'BUTTON', 80),
    (53, 'ops:audit:view', '查询登录、操作与异常日志', 'BUTTON', 10),
    (53, 'ops:audit:export', '导出审计日志', 'BUTTON', 20),
    (53, 'ops:config:view', '查看系统参数字典', 'BUTTON', 30),
    (53, 'ops:config:write', '维护系统参数字典', 'BUTTON', 40),
    (53, 'ops:backup:view', '查看双库备份', 'BUTTON', 50),
    (53, 'ops:backup:create', '执行双库备份', 'BUTTON', 60),
    (53, 'ops:backup:restore', '恢复双库备份', 'BUTTON', 70);

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT 1, id FROM sys_permission
WHERE code IN ('menu:radar', 'menu:radar:dashboard', 'menu:graph', 'menu:graph:explorer',
               'menu:alerts-cases', 'menu:alerts:center', 'radar:workbench:view', 'omni:search',
               'analytics:analyst:view', 'analytics:analyst:export', 'alerts:subscribe',
               'alerts:handle', 'alerts:history:view', 'alerts:history:export')
   OR (type = 'BUTTON' AND parent_id = 21);

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT 2, id FROM sys_permission
WHERE code IN ('menu:radar', 'menu:radar:dashboard', 'menu:alerts-cases', 'menu:alerts:center',
               'menu:cases:manage', 'menu:rules', 'menu:rules:studio', 'menu:rules:tasks',
               'menu:rules:tags', 'omni:search', 'analytics:risk:view', 'analytics:risk:export',
               'alerts:subscribe', 'alerts:history:view', 'alerts:review', 'alerts:escalate')
   OR (type = 'BUTTON' AND parent_id IN (32, 41, 42, 43));

INSERT INTO sys_role_permission (role_id, permission_id)
SELECT 3, id FROM sys_permission
WHERE id = 50 OR parent_id IN (50, 51, 52, 53);

INSERT INTO risk_rule (rule_code, rule_name, typology, params_json, weight, priority) VALUES
    ('FAN_OUT_SPRAY', '钱骡子与花洒式分散', 'FAN_OUT_SPRAY',
     JSON_OBJECT('windowMinutes', 60, 'minRecipients', 8, 'minTotalAmount', 10000, 'currency', 'USDT'), 0.8500, 30),
    ('HIGH_FREQ_TURNOVER', '跑分高频快进快出', 'HIGH_FREQ_TURNOVER',
     JSON_OBJECT('windowHours', 24, 'minTransfers', 40, 'maxRetentionRatio', 0.05, 'maxHoldingSeconds', 300, 'currency', 'USDT'), 0.8000, 40),
    ('MIXER_INTERACTION', '混币服务交互', 'MIXER_INTERACTION',
     JSON_OBJECT('targetTagCodes', JSON_ARRAY('MIXER_SERVICE'), 'maxPropagationHops', 3, 'minTaintScore', 35), 0.9500, 10),
    ('DEFI_NFT_ANOMALY', 'NFT 与 DeFi 交互异常', 'DEFI_NFT_ANOMALY',
     JSON_OBJECT('targetTagCodes', JSON_ARRAY('UNREGULATED_DEFI', 'NFT_WASH'), 'minAmount', 5000, 'currency', 'USDT', 'minValuationDeviationRatio', 0.50), 0.7500, 60),
    ('PEEL_CHAIN_RELAY', 'P2P 剥离链中转', 'PEEL_CHAIN_RELAY',
     JSON_OBJECT('minHops', 3, 'maxHops', 3, 'minAmountDecreaseRatio', 0.02, 'windowHours', 24), 0.7000, 80),
    ('OTC_CLUSTER_SETTLE', '场外社群结算', 'OTC_CLUSTER_SETTLE',
     JSON_OBJECT('windowHours', 48, 'minClusterSize', 3, 'maxClusterSize', 12, 'minInternalTransfers', 15, 'minPairReciprocity', 0.50), 0.7200, 70),
    ('PRIVACY_COIN_EXIT', '匿名币网关流出', 'PRIVACY_COIN_EXIT',
     JSON_OBJECT('targetTagCodes', JSON_ARRAY('PRIVACY_GATEWAY'), 'maxHops', 3, 'windowHours', 48), 0.9000, 20),
    ('CROSS_CHAIN_HOPPING', '跨链桥反复跳转', 'CROSS_CHAIN_HOPPING',
     JSON_OBJECT('targetTagCodes', JSON_ARRAY('CROSS_CHAIN_BRIDGE'), 'windowHours', 6, 'minBridgeHops', 2, 'maxHops', 3, 'minDistinctChains', 3), 0.8500, 35),
    ('CYCLIC_WASH_TRADING', '循环转账对敲', 'CYCLIC_WASH_TRADING',
     JSON_OBJECT('minHops', 3, 'maxHops', 3, 'windowHours', 24, 'minReturnRatio', 0.90, 'strictTimestampOrder', TRUE), 0.8200, 50);

INSERT INTO tag_dict (tag_code, tag_name, target_type, risk_level, risk_weight, description) VALUES
    ('MONEY_MULE', '钱骡账户', 'ADDRESS', 'HIGH', 0.8500, '接收或代为转移可疑资金的钱骡账户'),
    ('GAMBLING_POOL', '赌博跑分池', 'ADDRESS', 'HIGH', 0.8500, '呈现高频快进快出行为的赌博跑分资金池'),
    ('MIXER_SERVICE', '混币器服务', 'ADDRESS', 'HIGH', 0.9500, '与混币服务关联的地址或合约'),
    ('UNREGULATED_DEFI', '无监管 DeFi', 'ADDRESS', 'MEDIUM', 0.6500, '经研判的高风险 DeFi 服务或合约'),
    ('NFT_WASH', 'NFT 虚假交易', 'BOTH', 'HIGH', 0.8000, '疑似 NFT 虚假成交地址或交易'),
    ('P2P_RELAY', 'P2P 中转节点', 'ADDRESS', 'MEDIUM', 0.6500, '资金剥离链中的个人钱包中转节点'),
    ('OTC_DESK', '高危场外承兑', 'ADDRESS', 'HIGH', 0.8000, '经研判的高风险场外承兑商'),
    ('PRIVACY_GATEWAY', '匿名币网关', 'ADDRESS', 'HIGH', 0.9000, '可能中断链上追踪的匿名币兑换网关'),
    ('CROSS_CHAIN_BRIDGE', '跨链桥', 'ADDRESS', 'MEDIUM', 0.5500, '已识别的跨链桥地址'),
    ('WASH_TRADING', '对敲关联账户', 'ADDRESS', 'HIGH', 0.8200, '参与循环虚假交易的关联地址'),
    ('SUSPICIOUS_TRANSFER', '可疑转账', 'TRANSACTION', 'MEDIUM', 0.6000, '需进一步核实的交易'),
    ('VERIFIED_BENIGN', '已核实低风险', 'BOTH', 'LOW', 0.0000, '经分析暂未发现可疑行为的地址或交易');

INSERT INTO sys_config (config_key, config_value, description) VALUES
    ('graph.expand.maxHops', '3', '单次图谱穿透最大跳数'),
    ('graph.expand.maxPaths', '80', '单次图谱增量展开默认最大核心路径数');

COMMIT;
