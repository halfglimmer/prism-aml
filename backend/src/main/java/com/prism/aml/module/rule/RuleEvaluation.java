package com.prism.aml.module.rule;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.graph.GraphStore;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class RuleEvaluation {
    public record Metrics(
            long ruleId,
            String ruleCode,
            String ruleName,
            long hitCount,
            long verifiedCount,
            long falsePositiveCount,
            Double accuracyRate,
            Double falsePositiveRate,
            double coverage) {}

    public record Trial(JsonNode paramsJson, Instant windowStart, Instant windowEnd) {}

    public record Estimate(
            int hitCount, int labeledCount, int falsePositiveCount, Double falsePositiveRate) {}

    public record Comparison(
            long ruleId, Instant windowStart, Instant windowEnd, Estimate before, Estimate after) {}

    private final JdbcTemplate jdbc;
    private final GraphStore graph;
    private final RuleStore rules;
    private final RuleDetectionEngine engine;

    public RuleEvaluation(
            JdbcTemplate jdbc, GraphStore graph, RuleStore rules, RuleDetectionEngine engine) {
        this.jdbc = jdbc;
        this.graph = graph;
        this.rules = rules;
        this.engine = engine;
    }

    public List<Metrics> evaluate() {
        long walletCount =
                graph.read(
                        tx ->
                                tx.run("MATCH (w:Wallet) RETURN count(w) AS n")
                                        .single()
                                        .get("n")
                                        .asLong());
        return jdbc.query(
                """
                WITH marked AS (
                    SELECT rule_id,wallet_address,COALESCE(JSON_UNQUOTE(JSON_EXTRACT(evidence_json,'$.reviewOutcome')),status) AS outcome
                    FROM alert_record
                )
                SELECT r.id,r.rule_code,r.rule_name,COUNT(m.rule_id) AS hits,COUNT(DISTINCT m.wallet_address) AS wallets,
                  SUM(CASE WHEN m.outcome='CONFIRMED' THEN 1 ELSE 0 END) AS confirmed,
                  SUM(CASE WHEN m.outcome='FALSE_POSITIVE' THEN 1 ELSE 0 END) AS fp
                FROM risk_rule r LEFT JOIN marked m ON m.rule_id=r.id GROUP BY r.id,r.rule_code,r.rule_name,r.priority
                ORDER BY r.priority,r.id
                """,
                (row, index) -> {
                    long confirmed = row.getLong("confirmed");
                    long fp = row.getLong("fp");
                    long verified = confirmed + fp;
                    return new Metrics(
                            row.getLong("id"),
                            row.getString("rule_code"),
                            row.getString("rule_name"),
                            row.getLong("hits"),
                            verified,
                            fp,
                            rate(confirmed, verified),
                            rate(fp, verified),
                            walletCount == 0
                                    ? 0
                                    : Math.min(1.0, (double) row.getLong("wallets") / walletCount));
                });
    }

    public Comparison simulate(long id, Trial trial) {
        var rule = rules.get(id);
        if (!(trial.paramsJson()
                instanceof com.fasterxml.jackson.databind.node.ObjectNode proposed)) {
            throw SqlSupport.bad("paramsJson 必须为 JSON 对象");
        }
        var merged =
                ((com.fasterxml.jackson.databind.node.ObjectNode) rule.paramsJson()).deepCopy();
        merged.setAll(proposed);
        RuleParameters.validated(rule.typology(), merged);
        Instant end = trial.windowEnd() == null ? Instant.now() : trial.windowEnd();
        Instant start =
                trial.windowStart() == null ? end.minusSeconds(7 * 86_400L) : trial.windowStart();
        if (start.isAfter(end)
                || start.isBefore(Instant.EPOCH)
                || end.isAfter(Instant.parse("9999-12-31T23:59:59Z"))) {
            throw SqlSupport.bad("阈值试算时间范围无效");
        }
        var snapshot = engine.load(start, end);
        Map<String, String> historical = new HashMap<>();
        jdbc.query(
                """
                SELECT alert_no,COALESCE(JSON_UNQUOTE(JSON_EXTRACT(evidence_json,'$.reviewOutcome')),status) AS outcome
                FROM alert_record WHERE rule_id=?
                """,
                row -> {
                    historical.put(row.getString("alert_no"), row.getString("outcome"));
                },
                id);
        var before = estimate(rule, snapshot, historical);
        var after = estimate(rule.withParams(merged), snapshot, historical);
        return new Comparison(id, start, end, before, after);
    }

    private Estimate estimate(
            RuleStore.Rule rule,
            RuleDetectionEngine.Snapshot snapshot,
            Map<String, String> historical) {
        var ids =
                engine.detect(rule, snapshot).stream()
                        .map(hit -> hit.fingerprint(rule.id()))
                        .distinct()
                        .toList();
        int verified = 0;
        int falsePositive = 0;
        for (String id : ids) {
            String verdict = historical.getOrDefault(id, "");
            if (verdict.equals("CONFIRMED") || verdict.equals("FALSE_POSITIVE")) {
                verified++;
            }
            if (verdict.equals("FALSE_POSITIVE")) {
                falsePositive++;
            }
        }
        return new Estimate(ids.size(), verified, falsePositive, rate(falsePositive, verified));
    }

    private static Double rate(long count, long total) {
        return total == 0 ? null : (double) count / total;
    }
}
