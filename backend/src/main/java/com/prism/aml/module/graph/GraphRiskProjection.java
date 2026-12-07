package com.prism.aml.module.graph;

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
            SET w.ruleScore = ruleScore, w.tagScore = tagScore
            SET w.riskScore = round(0.5 * ruleScore + 0.3 * graphScore + 0.2 * tagScore, 2)
            SET w.riskLevel = CASE WHEN w.riskScore >= 80 THEN 'HIGH' WHEN w.riskScore >= 50 THEN 'MEDIUM' ELSE 'LOW' END
            """;

    private final JdbcTemplate jdbc;

    public GraphRiskProjection(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, Double> ruleScores() {
        Map<String, Double> result = new HashMap<>();
        jdbc.query("""
                SELECT a.wallet_address, MAX(a.risk_score * rule.weight) AS rule_score
                FROM alert_record a JOIN risk_rule rule ON rule.id = a.rule_id
                WHERE a.status <> 'FALSE_POSITIVE'
                GROUP BY a.wallet_address
                """, rows -> {
            result.put(rows.getString("wallet_address"), rows.getDouble("rule_score"));
        });
        return result;
    }

    public void refreshAll(TransactionContext tx, Map<String, Double> ruleScores) {
        tx.run("MATCH (w:Wallet)\n" + RISK_UPDATE, Map.of("ruleScores", ruleScores)).consume();
    }

    public void refreshAround(TransactionContext tx, Collection<String> addresses, Map<String, Double> ruleScores) {
        tx.run("""
                UNWIND $addresses AS address
                MATCH (wallet:Wallet {address: address})
                OPTIONAL MATCH (wallet)-[:TRANSFER|BRIDGE_LINK]-(neighbor:Wallet)
                UNWIND [wallet, neighbor] AS w
                WITH DISTINCT w WHERE w IS NOT NULL
                """ + RISK_UPDATE, Map.of("addresses", addresses, "ruleScores", ruleScores)).consume();
    }
}
