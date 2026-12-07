package com.prism.aml.module.alert;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.PageResult;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.etl.ChainIdentifiers;
import com.prism.aml.module.etl.LedgerData.Typology;
import com.prism.aml.module.rule.RuleDetectionEngine.Hit;
import com.prism.aml.module.rule.RuleStore.Rule;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;

@Repository
public class AlertStore {
    public enum RiskLevel {
        LOW,
        MEDIUM,
        HIGH
    }

    public enum Status {
        PENDING,
        CONFIRMED,
        FALSE_POSITIVE,
        ESCALATED,
        CLOSED
    }

    public record Alert(
            long id,
            String alertNo,
            String walletAddress,
            String txHash,
            long ruleId,
            String ruleCode,
            String typology,
            double riskScore,
            RiskLevel riskLevel,
            JsonNode evidenceJson,
            Status status,
            Long assigneeId,
            String reviewComment,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {}

    public record Filters(
            Instant startTime,
            Instant endTime,
            RiskLevel riskLevel,
            Typology typology,
            Long ruleId,
            Status status,
            String walletAddress) {}

    private record Search(String where, List<Object> values) {}

    private static final String FROM = " FROM alert_record a JOIN risk_rule r ON r.id=a.rule_id ";
    private static final String SELECT = "SELECT a.*, r.rule_code" + FROM;
    private final JdbcTemplate jdbc;
    private final SqlSupport sql;
    private final RowMapper<Alert> mapper =
            (row, index) ->
                    new Alert(
                            row.getLong("id"),
                            row.getString("alert_no"),
                            row.getString("wallet_address"),
                            row.getString("tx_hash"),
                            row.getLong("rule_id"),
                            row.getString("rule_code"),
                            row.getString("typology"),
                            row.getDouble("risk_score"),
                            RiskLevel.valueOf(row.getString("risk_level")),
                            sql().parse(row.getString("evidence_json")),
                            Status.valueOf(row.getString("status")),
                            row.getObject("assignee_id", Long.class),
                            row.getString("review_comment"),
                            row.getObject("created_at", LocalDateTime.class),
                            row.getObject("updated_at", LocalDateTime.class));

    public AlertStore(JdbcTemplate jdbc, SqlSupport sql) {
        this.jdbc = jdbc;
        this.sql = sql;
    }

    private SqlSupport sql() {
        return sql;
    }

    public Alert get(long id) {
        return SqlSupport.require(jdbc.query(SELECT + " WHERE a.id = ?", mapper, id), "预警");
    }

    public Alert forUpdate(long id) {
        return SqlSupport.require(
                jdbc.query(SELECT + " WHERE a.id = ? FOR UPDATE", mapper, id), "预警");
    }

    public PageResult<Alert> page(Filters filters, int page, int size) {
        Search search = search(filters);
        Long total =
                jdbc.queryForObject(
                        "SELECT count(*)" + FROM + search.where(),
                        Long.class,
                        search.values().toArray());
        var params = new ArrayList<>(search.values());
        params.add(size);
        params.add(PageResult.offset(page, size));
        return new PageResult<>(
                page,
                size,
                total == null ? 0 : total,
                jdbc.query(
                        SELECT
                                + search.where()
                                + " ORDER BY a.created_at DESC,a.id DESC LIMIT ? OFFSET ?",
                        mapper,
                        params.toArray()));
    }

    public List<Alert> export(Filters filters) {
        Search search = search(filters);
        var values =
                jdbc.query(
                        SELECT
                                + search.where()
                                + " ORDER BY a.created_at DESC,a.id DESC LIMIT 50001",
                        mapper,
                        search.values().toArray());
        if (values.size() > 50000) {
            throw SqlSupport.bad("导出超过 50000 条，请缩小筛选范围");
        }
        return values;
    }

    public Optional<Alert> insert(long taskId, Rule rule, Hit hit, RiskLevel severity) {
        String number = hit.fingerprint(rule.id());
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM alert_record WHERE alert_no=?)",
                        Boolean.class,
                        number))) {
            return Optional.empty();
        }
        var evidence = new LinkedHashMap<String, Object>();
        evidence.put("taskId", taskId);
        evidence.put("addresses", hit.addresses());
        evidence.put("txHashes", hit.hashes());
        evidence.put("path", hit.path());
        evidence.put("actual", hit.actual());
        evidence.put("thresholds", hit.thresholds());
        evidence.put("amount", hit.amount());
        evidence.put("observedAt", hit.lastEventTime());
        long id =
                sql.insert(
                        """
                INSERT INTO alert_record(alert_no,wallet_address,tx_hash,rule_id,typology,risk_score,risk_level,evidence_json)
                VALUES(?,?,?,?,?,?,?,?)
                """,
                        number,
                        hit.address(),
                        hit.hashes().stream().findFirst().orElse(null),
                        rule.id(),
                        rule.typology().name(),
                        hit.rawScore(),
                        severity.name(),
                        sql.json(evidence));
        return Optional.of(get(id));
    }

    public Alert update(Alert alert, Status status, String comment, Long assignee, boolean review) {
        var evidence =
                alert.evidenceJson()
                                instanceof com.fasterxml.jackson.databind.node.ObjectNode object
                        ? object.deepCopy()
                        : com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        if (status == Status.CONFIRMED || status == Status.FALSE_POSITIVE) {
            evidence.put("reviewOutcome", status.name());
        } else if (!evidence.has("reviewOutcome")
                && (alert.status() == Status.CONFIRMED
                        || alert.status() == Status.FALSE_POSITIVE)) {
            evidence.put("reviewOutcome", alert.status().name());
        }
        evidence.put("lastAction", review ? "REVIEW" : "DISPOSE");
        jdbc.update(
                "UPDATE alert_record SET status=?,review_comment=?,assignee_id=?,evidence_json=? WHERE id=?",
                status.name(),
                comment,
                assignee,
                sql.json(evidence),
                alert.id());
        return get(alert.id());
    }

    private Search search(Filters filters) {
        var query = new StringBuilder("WHERE 1=1");
        var args = new ArrayList<Object>();
        if (filters.startTime() != null
                && filters.endTime() != null
                && filters.startTime().isAfter(filters.endTime())) {
            throw SqlSupport.bad("起始时间不得晚于结束时间");
        }
        append(query, args, " AND a.created_at >= ?", SqlSupport.utc(filters.startTime()));
        append(query, args, " AND a.created_at <= ?", SqlSupport.utc(filters.endTime()));
        append(
                query,
                args,
                " AND a.risk_level = ?",
                filters.riskLevel() == null ? null : filters.riskLevel().name());
        append(
                query,
                args,
                " AND a.typology = ?",
                filters.typology() == null ? null : filters.typology().name());
        append(query, args, " AND a.rule_id = ?", filters.ruleId());
        append(
                query,
                args,
                " AND a.status = ?",
                filters.status() == null ? null : filters.status().name());
        append(
                query,
                args,
                " AND a.wallet_address = ?",
                filters.walletAddress() == null
                        ? null
                        : ChainIdentifiers.lookupAddress(filters.walletAddress()));
        return new Search(query.toString(), args);
    }

    private void append(StringBuilder query, List<Object> args, String condition, Object value) {
        if (value != null) {
            query.append(condition);
            args.add(value);
        }
    }
}
