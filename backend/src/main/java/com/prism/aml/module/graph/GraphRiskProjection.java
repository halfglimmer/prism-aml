package com.prism.aml.module.graph;

import com.prism.aml.module.system.SystemSettings;
import org.neo4j.driver.TransactionContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

@Component
public class GraphRiskProjection {

    private static final String RISK_UPDATE = """
            CALL {
                WITH w
                OPTIONAL MATCH (w)-[:TRANSFER|BRIDGE_LINK]-(neighbor:Wallet)
                RETURN coalesce(max(neighbor.ownTagScore), 0.0) * 0.5 AS neighborScore
            }
            CALL {
                WITH w
                OPTIONAL MATCH (w)-[t:TRANSFER]-()
                RETURN coalesce(max(t.tagScore), 0.0) AS transferScore
            }
            WITH w, reduce(top = coalesce(w.ownTagScore, 0.0), score IN [neighborScore, transferScore] |
                    CASE WHEN score > top THEN score ELSE top END) AS tagScore,
                 coalesce($ruleScores[w.address], 0.0) AS ruleScore
            WITH w, tagScore, ruleScore, coalesce(w.graphScore, 0.0) AS graphScore
            WITH w, tagScore, ruleScore,
                 ruleScore * $ruleWeight + graphScore * $graphWeight + tagScore * $tagWeight AS total
            SET w.ruleScore = ruleScore, w.tagScore = tagScore,
                w.riskScore = round(CASE WHEN total > 100 THEN 100.0 ELSE total END, 2)
            SET w.riskLevel = CASE WHEN w.riskScore >= 80 THEN 'HIGH' WHEN w.riskScore >= 50 THEN 'MEDIUM' ELSE 'LOW' END
            """;

    private final JdbcTemplate jdbc;
    private final SystemSettings settings;

    public GraphRiskProjection(JdbcTemplate jdbc, SystemSettings settings) {
        this.jdbc = jdbc;
        this.settings = settings;
    }

    public Map<String, Double> ruleScores() {
        Map<String, Double> result = new HashMap<>();
        jdbc.query("""
                SELECT parties.address AS wallet_address, MAX(a.risk_score * rule.weight) AS rule_score
                FROM alert_record a JOIN risk_rule rule ON rule.id = a.rule_id
                CROSS JOIN JSON_TABLE(
                    JSON_MERGE_PRESERVE(JSON_ARRAY(a.wallet_address),
                        COALESCE(JSON_EXTRACT(a.evidence_json,'$.addresses'),JSON_ARRAY())),
                    '$[*]' COLUMNS(address VARCHAR(128) PATH '$' NULL ON EMPTY NULL ON ERROR)) AS parties
                WHERE a.status <> 'FALSE_POSITIVE' AND parties.address IS NOT NULL
                  AND COALESCE(JSON_UNQUOTE(JSON_EXTRACT(a.evidence_json,'$.reviewOutcome')), '') <> 'FALSE_POSITIVE'
                GROUP BY parties.address
                """, rows -> {
            result.put(rows.getString("wallet_address"), rows.getDouble("rule_score"));
        });
        return result;
    }

    public void refreshAll(TransactionContext tx, Map<String, Double> ruleScores) {
        tx.run("MATCH (w:Wallet)\n" + RISK_UPDATE, settings.riskParameters(ruleScores)).consume();
    }

    public void refreshAround(TransactionContext tx, Collection<String> addresses, Map<String, Double> ruleScores) {
        Map<String, Object> parameters = new HashMap<>(settings.riskParameters(ruleScores));
        parameters.put("addresses", addresses);
        tx.run("""
                UNWIND $addresses AS address
                MATCH (wallet:Wallet {address: address})
                OPTIONAL MATCH (wallet)-[:TRANSFER|BRIDGE_LINK]-(neighbor:Wallet)
                UNWIND [wallet, neighbor] AS w
                WITH DISTINCT w WHERE w IS NOT NULL
                """ + RISK_UPDATE, parameters).consume();
    }
}
