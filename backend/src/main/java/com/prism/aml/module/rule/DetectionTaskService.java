package com.prism.aml.module.rule;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.common.PageResult;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.alert.AlertPushService;
import com.prism.aml.module.alert.AlertStore;
import com.prism.aml.module.alert.AlertStore.Alert;
import com.prism.aml.module.alert.AlertStore.RiskLevel;
import com.prism.aml.module.etl.EtlService;
import com.prism.aml.module.graph.GraphProjectionUnit;
import com.prism.aml.module.graph.GraphTagProjection;
import com.prism.aml.module.system.SystemSettings;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class DetectionTaskService {
    private static final Logger LOGGER = LoggerFactory.getLogger(DetectionTaskService.class);
    private static final String OUTCOME =
            """
            COALESCE(JSON_UNQUOTE(JSON_EXTRACT(a.evidence_json,'$.reviewOutcome')), a.status)
            """;
    private static final String TASK_SOURCE =
            """
            FROM alert_record a WHERE JSON_EXTRACT(a.evidence_json,'$.taskId') = CAST(d.id AS JSON)
            """;
    private static final String VERIFIED = " AND " + OUTCOME + " IN ('CONFIRMED','FALSE_POSITIVE')";
    private static final String TASK_SELECT =
            """
            SELECT d.*,
            (SELECT SUM(CASE WHEN %s='CONFIRMED' THEN 1 ELSE 0 END) / NULLIF(COUNT(*),0) %s %s) AS accuracy,
            (SELECT SUM(CASE WHEN %s='FALSE_POSITIVE' THEN 1 ELSE 0 END) / NULLIF(COUNT(*),0) %s %s) AS false_rate
            FROM detection_task d
            """
                    .formatted(OUTCOME, TASK_SOURCE, VERIFIED, OUTCOME, TASK_SOURCE, VERIFIED);

    public enum TaskType {
        FULL,
        INCREMENTAL
    }

    public enum Status {
        PENDING,
        RUNNING,
        SUCCEEDED,
        FAILED,
        CANCELLED
    }

    public record Create(
            @NotBlank @Size(max = 160) String taskName,
            @NotNull TaskType taskType,
            @NotNull Instant windowStart,
            @NotNull Instant windowEnd,
            @Size(max = 100) List<@NotNull @Positive Long> ruleIds,
            Boolean async) {}

    public record Task(
            long id,
            String taskName,
            TaskType taskType,
            LocalDateTime windowStart,
            LocalDateTime windowEnd,
            JsonNode ruleIds,
            Status status,
            long hitCount,
            Double accuracyRate,
            Double falsePositiveRate,
            String execLog,
            Long createdBy,
            LocalDateTime startedAt,
            LocalDateTime finishedAt,
            LocalDateTime createdAt) {}

    private final JdbcTemplate jdbc;
    private final SqlSupport sql;
    private final RuleStore rules;
    private final RuleDetectionEngine engine;
    private final AlertStore alerts;
    private final AlertPushService push;
    private final GraphWriteLock lock;
    private final GraphProjectionUnit projection;
    private final GraphTagProjection tags;
    private final EtlService etl;
    private final SystemSettings settings;
    private final RowMapper<Task> mapper =
            (row, index) ->
                    new Task(
                            row.getLong("id"),
                            row.getString("task_name"),
                            TaskType.valueOf(row.getString("task_type")),
                            row.getObject("window_start", LocalDateTime.class),
                            row.getObject("window_end", LocalDateTime.class),
                            sql().parse(row.getString("rule_ids_json")),
                            Status.valueOf(row.getString("status")),
                            row.getLong("hit_count"),
                            row.getObject("accuracy", Double.class),
                            row.getObject("false_rate", Double.class),
                            row.getString("exec_log"),
                            row.getObject("created_by", Long.class),
                            row.getObject("started_at", LocalDateTime.class),
                            row.getObject("finished_at", LocalDateTime.class),
                            row.getObject("created_at", LocalDateTime.class));

    public DetectionTaskService(
            JdbcTemplate jdbc,
            SqlSupport sql,
            RuleStore rules,
            RuleDetectionEngine engine,
            AlertStore alerts,
            AlertPushService push,
            GraphWriteLock lock,
            GraphProjectionUnit projection,
            GraphTagProjection tags,
            EtlService etl,
            SystemSettings settings) {
        this.jdbc = jdbc;
        this.sql = sql;
        this.rules = rules;
        this.engine = engine;
        this.alerts = alerts;
        this.push = push;
        this.lock = lock;
        this.projection = projection;
        this.tags = tags;
        this.etl = etl;
        this.settings = settings;
    }

    private SqlSupport sql() {
        return sql;
    }

    public Task create(Create input, long actor) {
        if (input.windowStart().isAfter(input.windowEnd())) {
            throw SqlSupport.bad("检测窗口结束时间不得早于开始时间");
        }
        if (input.windowStart().isBefore(Instant.EPOCH)
                || input.windowEnd().isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
            throw SqlSupport.bad("检测窗口超出可存储时间范围");
        }
        long id =
                lock.execute(
                        () -> {
                            var enabled =
                                    rules.effective().stream().map(RuleStore.Rule::id).toList();
                            List<Long> selected =
                                    input.ruleIds() == null
                                            ? enabled
                                            : input.ruleIds().stream().distinct().toList();
                            if (selected.isEmpty() || !enabled.containsAll(selected)) {
                                throw SqlSupport.bad("任务规则必须已启用且在有效期内");
                            }
                            return sql.insert(
                                    """
                    INSERT INTO detection_task(task_name,task_type,window_start,window_end,rule_ids_json,created_by,exec_log)
                    VALUES(?,?,?,?,?,?,'待执行')
                    """,
                                    input.taskName().strip(),
                                    input.taskType().name(),
                                    SqlSupport.utc(input.windowStart()),
                                    SqlSupport.utc(input.windowEnd()),
                                    sql.json(selected),
                                    actor);
                        });
        if (Boolean.FALSE.equals(input.async())) {
            tryRun(id);
        }
        return get(id);
    }

    public Task get(long id) {
        return SqlSupport.require(jdbc.query(TASK_SELECT + " WHERE d.id=?", mapper, id), "检测任务");
    }

    public PageResult<Task> page(int page, int size, Status status, TaskType type) {
        var where = new StringBuilder(" WHERE 1=1");
        var args = new ArrayList<Object>();
        if (status != null) {
            where.append(" AND d.status=?");
            args.add(status.name());
        }
        if (type != null) {
            where.append(" AND d.task_type=?");
            args.add(type.name());
        }
        Long total =
                jdbc.queryForObject(
                        "SELECT COUNT(*) FROM detection_task d" + where,
                        Long.class,
                        args.toArray());
        args.add(size);
        args.add(PageResult.offset(page, size));
        return new PageResult<>(
                page,
                size,
                total == null ? 0 : total,
                jdbc.query(
                        TASK_SELECT + where + " ORDER BY d.id DESC LIMIT ? OFFSET ?",
                        mapper,
                        args.toArray()));
    }

    public Task cancel(long id) {
        return lock.execute(
                () -> {
                    get(id);
                    if (jdbc.update(
                                    """
                    UPDATE detection_task SET status='CANCELLED',finished_at=CURRENT_TIMESTAMP(3),exec_log='已取消'
                    WHERE id=? AND status='PENDING'
                    """,
                                    id)
                            != 1) {
                        throw SqlSupport.conflict("仅可取消等待执行的任务");
                    }
                    return get(id);
                });
    }

    @Scheduled(
            fixedDelayString = "${prism.detection.poll-millis:500}",
            initialDelayString = "${prism.detection.poll-millis:500}")
    public void runPending() {
        var pending =
                jdbc.queryForList(
                        """
                SELECT id FROM detection_task WHERE status IN ('RUNNING','PENDING') ORDER BY id LIMIT 1
                """,
                        Long.class);
        if (!pending.isEmpty()) {
            tryRun(pending.get(0));
        }
    }

    private void tryRun(long id) {
        try {
            List<Alert> committed = lock.execute(() -> executeUnderLock(id));
            push.publish(committed);
        } catch (ResponseStatusException busy) {
            // The persisted job will be picked up again after the graph writer releases its lock.
            if (busy.getStatusCode().value() != 503) {
                throw busy;
            }
        }
    }

    private List<Alert> executeUnderLock(long id) {
        Task task = get(id);
        if (task.status() != Status.PENDING && task.status() != Status.RUNNING) {
            return List.of();
        }
        jdbc.update(
                """
                UPDATE detection_task SET status='RUNNING', started_at=CURRENT_TIMESTAMP(3),
                exec_log='正在加载图谱与生效规则' WHERE id=?
                """,
                id);
        try {
            etl.recoverPendingUnderLock();
            tags.recoverDirtyUnderLock();
            var selected = new HashSet<Long>();
            task.ruleIds().forEach(node -> selected.add(node.asLong()));
            var enabled =
                    rules.effective().stream()
                            .filter(rule -> selected.contains(rule.id()))
                            .toList();
            if (enabled.isEmpty() || enabled.size() != selected.size()) {
                throw SqlSupport.bad("部分任务规则在执行时已停用或失效，请重新选择规则");
            }
            var snapshot =
                    engine.load(
                            task.windowStart().toInstant(ZoneOffset.UTC),
                            task.windowEnd().toInstant(ZoneOffset.UTC));
            return projection.changeUnderLock(false, () -> evaluate(task, enabled, snapshot));
        } catch (RuntimeException error) {
            jdbc.update(
                    """
                    UPDATE detection_task SET status='FAILED',finished_at=CURRENT_TIMESTAMP(3), exec_log=? WHERE id=?
                    """,
                    error instanceof ResponseStatusException expected
                            ? expected.getReason()
                            : "检测失败，事务回滚后可重新提交任务",
                    id);
            LOGGER.warn("检测任务 {} 执行失败", id, error);
            return List.of();
        }
    }

    private List<Alert> evaluate(
            Task task, List<RuleStore.Rule> enabled, RuleDetectionEngine.Snapshot snapshot) {
        List<Alert> result = new ArrayList<>();
        StringBuilder summary =
                new StringBuilder("扫描资金边 ").append(snapshot.edges().size()).append('\n');
        int total = 0;
        var thresholds = settings.alertThresholds();
        for (var rule : enabled) {
            long watermark =
                    task.taskType() == TaskType.FULL ? -1 : watermark(rule.id(), task.id());
            Set<String> ids = new HashSet<>();
            int newAlerts = 0;
            for (var hit : engine.detect(rule, snapshot, watermark)) {
                if (hit.lastEventTime() > watermark && ids.add(hit.fingerprint(rule.id()))) {
                    var alert =
                            alerts.insert(
                                    task.id(),
                                    rule,
                                    hit,
                                    RiskLevel.valueOf(thresholds.level(hit.rawScore())));
                    if (alert.isPresent()) {
                        result.add(alert.get());
                        newAlerts++;
                    }
                }
            }
            total += ids.size();
            summary.append(rule.ruleCode())
                    .append(" 命中 ")
                    .append(ids.size())
                    .append(" 新增 ")
                    .append(newAlerts);
            if (watermark >= 0) {
                summary.append(" 增量水位 ").append(Instant.ofEpochMilli(watermark));
            }
            summary.append('\n');
        }
        jdbc.update(
                """
                UPDATE detection_task SET status='SUCCEEDED',hit_count=?,exec_log=?,finished_at=CURRENT_TIMESTAMP(3)
                WHERE id=?
                """,
                total,
                summary.toString(),
                task.id());
        return result;
    }

    private long watermark(long ruleId, long taskId) {
        LocalDateTime time =
                jdbc.queryForObject(
                        """
                SELECT MAX(window_end) FROM detection_task WHERE status='SUCCEEDED' AND id<>?
                  AND JSON_CONTAINS(rule_ids_json, CAST(? AS JSON))
                """,
                        LocalDateTime.class,
                        taskId,
                        Long.toString(ruleId));
        return time == null ? -1 : time.toInstant(ZoneOffset.UTC).toEpochMilli();
    }
}
