package com.prism.aml.module.rule;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.PageResult;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.etl.LedgerData.Typology;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Repository
public class RuleStore {
    private final JdbcTemplate jdbc;
    private final SqlSupport sql;
    private final RowMapper<Rule> mapper =
            (rs, index) ->
                    new Rule(
                            rs.getLong("id"),
                            rs.getString("rule_code"),
                            rs.getString("rule_name"),
                            Typology.valueOf(rs.getString("typology")),
                            sql().parse(rs.getString("params_json")),
                            rs.getDouble("weight"),
                            rs.getInt("priority"),
                            rs.getBoolean("enabled"),
                            rs.getObject("effective_start", LocalDateTime.class),
                            rs.getObject("effective_end", LocalDateTime.class));

    public record Rule(
            long id,
            String ruleCode,
            String ruleName,
            Typology typology,
            JsonNode paramsJson,
            double weight,
            int priority,
            boolean enabled,
            LocalDateTime effectiveStart,
            LocalDateTime effectiveEnd) {
        public Rule withParams(JsonNode params) {
            return new Rule(
                    id,
                    ruleCode,
                    ruleName,
                    typology,
                    params,
                    weight,
                    priority,
                    enabled,
                    effectiveStart,
                    effectiveEnd);
        }
    }

    public record Change(
            String ruleCode,
            String ruleName,
            Typology typology,
            JsonNode paramsJson,
            Double weight,
            Integer priority,
            Boolean enabled,
            Instant effectiveStart,
            JsonNode effectiveEnd) {}

    public RuleStore(JdbcTemplate jdbc, SqlSupport sql) {
        this.jdbc = jdbc;
        this.sql = sql;
    }

    private SqlSupport sql() {
        return sql;
    }

    public List<Rule> all() {
        return jdbc.query("SELECT * FROM risk_rule ORDER BY priority, id", mapper);
    }

    public List<Rule> effective() {
        var instant = SqlSupport.utc(Instant.now());
        return jdbc.query(
                """
                SELECT * FROM risk_rule WHERE enabled=1 AND effective_start <= ?
                  AND (effective_end IS NULL OR effective_end > ?) ORDER BY priority, id
                """,
                mapper,
                instant,
                instant);
    }

    public Rule get(long id) {
        return SqlSupport.require(
                jdbc.query("SELECT * FROM risk_rule WHERE id = ?", mapper, id), "规则");
    }

    public PageResult<Rule> list(int page, int size, Typology typology, Boolean enabled, String q) {
        var where = new StringBuilder(" FROM risk_rule WHERE 1=1");
        var args = new ArrayList<Object>();
        if (typology != null) {
            where.append(" AND typology = ?");
            args.add(typology.name());
        }
        if (enabled != null) {
            where.append(" AND enabled = ?");
            args.add(enabled);
        }
        if (q != null && !q.isBlank()) {
            where.append(
                    " AND (LOCATE(?,rule_name)>0 OR LOCATE(?,CONVERT(rule_code USING utf8mb4))>0)");
            args.add(q.strip());
            args.add(q.strip());
        }
        Long count = jdbc.queryForObject("SELECT COUNT(*)" + where, Long.class, args.toArray());
        args.add(size);
        args.add(PageResult.offset(page, size));
        return new PageResult<>(
                page,
                size,
                count == null ? 0 : count,
                jdbc.query(
                        "SELECT *" + where + " ORDER BY priority,id LIMIT ? OFFSET ?",
                        mapper,
                        args.toArray()));
    }

    public Rule save(Long id, Change change) {
        Rule existing = id == null ? null : get(id);
        String code = existing == null ? change.ruleCode() : existing.ruleCode();
        Typology type = existing == null ? change.typology() : existing.typology();
        String name =
                change.ruleName() == null && existing != null
                        ? existing.ruleName()
                        : change.ruleName();
        if (type == null
                || code == null
                || !code.matches("[A-Z0-9_]{1,64}")
                || name == null
                || name.isBlank()
                || name.length() > 100) {
            throw SqlSupport.bad("需要有效的规则代码、规则名称和手法");
        }
        if (existing != null
                && ((change.ruleCode() != null && !code.equals(change.ruleCode()))
                        || (change.typology() != null && type != change.typology()))) {
            throw SqlSupport.bad("已有规则的代码和手法不可修改");
        }
        var params =
                change.paramsJson() == null && existing != null
                        ? existing.paramsJson()
                        : change.paramsJson();
        RuleParameters.validated(type, params);
        double weight =
                change.weight() == null
                        ? (existing == null ? 1.0 : existing.weight())
                        : change.weight();
        int priority =
                change.priority() == null
                        ? (existing == null ? 100 : existing.priority())
                        : change.priority();
        if (!Double.isFinite(weight)
                || weight < 0
                || weight > 1
                || priority < 0
                || priority > 65535) {
            throw SqlSupport.bad("规则权重或优先级超出范围");
        }
        boolean enabled =
                change.enabled() == null
                        ? existing == null || existing.enabled()
                        : change.enabled();
        var start =
                change.effectiveStart() == null
                        ? (existing == null
                                ? SqlSupport.utc(Instant.now())
                                : existing.effectiveStart())
                        : SqlSupport.utc(change.effectiveStart());
        var end = parseEnd(change.effectiveEnd(), existing);
        if (end != null && !end.isAfter(start)) {
            throw SqlSupport.bad("失效时间必须晚于生效时间");
        }
        if (id == null) {
            if (Boolean.TRUE.equals(
                    jdbc.queryForObject(
                            "SELECT EXISTS(SELECT 1 FROM risk_rule WHERE rule_code=?)",
                            Boolean.class,
                            code))) {
                throw SqlSupport.conflict("规则代码已存在");
            }
            return get(
                    sql.insert(
                            """
                    INSERT INTO risk_rule(rule_code,rule_name,typology,params_json,weight,priority,enabled,effective_start,effective_end)
                    VALUES(?,?,?,?,?,?,?,?,?)
                    """,
                            code,
                            name.strip(),
                            type.name(),
                            sql.json(params),
                            weight,
                            priority,
                            enabled,
                            start,
                            end));
        }
        jdbc.update(
                """
                UPDATE risk_rule SET rule_name=?,params_json=?,weight=?,priority=?,enabled=?,effective_start=?,effective_end=?
                WHERE id=?
                """,
                name.strip(),
                sql.json(params),
                weight,
                priority,
                enabled,
                start,
                end,
                id);
        return get(id);
    }

    private LocalDateTime parseEnd(JsonNode value, Rule existing) {
        if (value == null) {
            return existing == null ? null : existing.effectiveEnd();
        }
        if (value.isNull()) {
            return null;
        }
        try {
            if (value.isTextual()) {
                return SqlSupport.utc(Instant.parse(value.asText()));
            }
        } catch (java.time.DateTimeException invalid) {
            throw SqlSupport.bad("effectiveEnd 必须为 ISO-8601 时刻或 null");
        }
        throw SqlSupport.bad("effectiveEnd 必须为 ISO-8601 时刻或 null");
    }

    public Rule toggle(long id, Boolean enabled) {
        get(id);
        if (enabled == null) {
            jdbc.update("UPDATE risk_rule SET enabled=NOT enabled WHERE id=?", id);
        } else {
            jdbc.update("UPDATE risk_rule SET enabled=? WHERE id=?", enabled, id);
        }
        return get(id);
    }

    public void delete(long id) {
        get(id);
        if (Boolean.TRUE.equals(
                jdbc.queryForObject(
                        """
                SELECT EXISTS(SELECT 1 FROM alert_record WHERE rule_id=?) OR
                       EXISTS(SELECT 1 FROM detection_task WHERE JSON_CONTAINS(rule_ids_json, CAST(? AS JSON)))
                """,
                        Boolean.class,
                        id,
                        Long.toString(id)))) {
            throw SqlSupport.conflict("该规则已有预警或检测任务，停用后可保留历史记录");
        }
        jdbc.update("DELETE FROM risk_rule WHERE id=?", id);
    }
}
