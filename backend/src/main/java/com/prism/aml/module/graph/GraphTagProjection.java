package com.prism.aml.module.graph;

import com.prism.aml.module.graph.AnnotationStore.TagState;
import com.prism.aml.module.graph.AnnotationStore.Target;
import com.prism.aml.module.graph.AnnotationStore.TargetType;
import org.neo4j.driver.TransactionContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class GraphTagProjection {

    private static final String WALLET = "MATCH (w:Wallet {address: $value}) ";
    private static final String TRANSFER = "MATCH (a:Wallet)-[t:TRANSFER {txHash: $value}]->(b:Wallet) ";
    private final GraphStore graph;
    private final AnnotationStore annotations;
    private final GraphRiskProjection risk;

    public GraphTagProjection(GraphStore graph, AnnotationStore annotations, GraphRiskProjection risk) {
        this.graph = graph;
        this.annotations = annotations;
        this.risk = risk;
    }

    public boolean markDirty(Target target) {
        String cypher = target.type() == TargetType.ADDRESS ? WALLET + "SET w.annotationDirty = true RETURN count(w) AS count"
                : TRANSFER + "SET t.annotationDirty = true RETURN count(t) AS count";
        return graph.write(tx -> tx.run(cypher, Map.of("value", target.value())).single().get("count").asInt() > 0);
    }

    public void clearDirty(Target target) {
        String cypher = target.type() == TargetType.ADDRESS ? WALLET + "REMOVE w.annotationDirty"
                : TRANSFER + "REMOVE t.annotationDirty";
        graph.write(cypher, Map.of("value", target.value()));
    }

    public boolean hasDirtyTargets() {
        return graph.read(tx -> tx.run("""
                RETURN EXISTS { MATCH (w:Wallet) WHERE w.annotationDirty = true } OR
                       EXISTS { MATCH ()-[t:TRANSFER]->() WHERE t.annotationDirty = true } AS pending
                """).single().get("pending").asBoolean());
    }

    public void recoverDirtyUnderLock() {
        var pending = graph.read(tx -> tx.run("""
                MATCH (w:Wallet) WHERE w.annotationDirty = true
                RETURN 'ADDRESS' AS targetType, w.address AS value
                UNION ALL
                MATCH ()-[t:TRANSFER]->() WHERE t.annotationDirty = true
                RETURN 'TRANSACTION' AS targetType, t.txHash AS value
                """).list(row -> new Target(TargetType.valueOf(row.get("targetType").asString()),
                row.get("value").asString())));
        for (Target target : pending) {
            refresh(target, true);
        }
    }

    public void refresh(Target target, boolean clearMarker) {
        TagState state = annotations.projection(target);
        Map<String, Double> ruleScores = risk.ruleScores();
        graph.write(tx -> {
            List<String> affected;
            var parameters = Map.<String, Object>of("value", target.value(), "tags", state.tags(), "score", state.score());
            if (target.type() == TargetType.ADDRESS) {
                affected = tx.run(WALLET + "SET w.tags = $tags, w.ownTagScore = $score RETURN w.address AS address",
                        parameters).list(row -> row.get("address").asString());
            } else {
                affected = tx.run(TRANSFER + "SET t.tags = $tags, t.tagScore = $score RETURN a.address AS a, b.address AS b",
                        parameters).list().stream().flatMap(row -> java.util.stream.Stream.of(row.get("a").asString(),
                        row.get("b").asString())).distinct().toList();
            }
            risk.refreshAround(tx, affected, ruleScores);
            if (clearMarker) {
                tx.run(target.type() == TargetType.ADDRESS ? WALLET + "REMOVE w.annotationDirty"
                        : TRANSFER + "REMOVE t.annotationDirty", parameters).consume();
            }
            return null;
        });
    }

    public void rebuild(TransactionContext tx, Map<Target, TagState> projections) {
        tx.run("MATCH (w:Wallet) SET w.tags = [], w.ownTagScore = 0.0 REMOVE w.annotationDirty").consume();
        tx.run("MATCH ()-[r:TRANSFER]->() SET r.tags = [], r.tagScore = 0.0 REMOVE r.annotationDirty").consume();
        var wallets = new ArrayList<Map<String, Object>>();
        var transfers = new ArrayList<Map<String, Object>>();
        projections.forEach((target, state) -> {
            var rows = target.type() == TargetType.ADDRESS ? wallets : transfers;
            rows.add(Map.of("value", target.value(), "tags", state.tags(), "score", state.score()));
        });
        applyProjection(tx, wallets, """
                MATCH (w:Wallet {address: row.value})
                SET w.tags = row.tags, w.ownTagScore = row.score
                """);
        applyProjection(tx, transfers, """
                MATCH ()-[t:TRANSFER {txHash: row.value}]->()
                SET t.tags = row.tags, t.tagScore = row.score
                """);
    }

    private void applyProjection(TransactionContext tx, List<Map<String, Object>> rows, String cypher) {
        for (int start = 0; start < rows.size(); start += 500) {
            tx.run("UNWIND $rows AS row\n" + cypher,
                    Map.of("rows", rows.subList(start, Math.min(start + 500, rows.size())))).consume();
        }
    }
}
