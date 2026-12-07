package com.prism.aml.module.graph;

import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.module.etl.EtlService;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class GraphMaintenanceService {

    private final GraphStore graph;
    private final GraphWriteLock lock;
    private final GraphIngestion ingestion;
    private final GraphTagProjection tags;
    private final AnnotationStore annotations;
    private final GraphRiskProjection risk;
    private final EtlService etl;

    public GraphMaintenanceService(GraphStore graph, GraphWriteLock lock, GraphIngestion ingestion, GraphTagProjection tags,
                                   AnnotationStore annotations, GraphRiskProjection risk, EtlService etl) {
        this.graph = graph;
        this.lock = lock;
        this.ingestion = ingestion;
        this.tags = tags;
        this.annotations = annotations;
        this.risk = risk;
        this.etl = etl;
    }

    public record Stats(long walletCount, long transferCount, long bridgeCount, Map<String, Long> riskLevels,
                        long communityCount) {
    }

    public Stats rebuild() {
        return lock.execute(() -> {
            etl.recoverPendingUnderLock();
            var projections = annotations.projections();
            var ruleScores = risk.ruleScores();
            graph.write(tx -> {
                ingestion.recomputeTotals(tx);
                tags.rebuild(tx, projections);
                risk.refreshAll(tx, ruleScores);
                return null;
            });
            return stats();
        });
    }

    public Stats stats() {
        return graph.read(tx -> {
            var wallets = tx.run("""
                    MATCH (w:Wallet)
                    RETURN count(w) AS total, count(DISTINCT w.communityId) AS communities,
                           count(CASE WHEN w.riskLevel = 'HIGH' THEN 1 END) AS high,
                           count(CASE WHEN w.riskLevel = 'MEDIUM' THEN 1 END) AS medium
                    """).single();
            var edges = tx.run("""
                    CALL { MATCH ()-[r:TRANSFER]->() RETURN count(r) AS transfers }
                    CALL { MATCH ()-[r:BRIDGE_LINK]->() RETURN count(r) AS bridges }
                    RETURN transfers, bridges
                    """).single();
            long total = wallets.get("total").asLong();
            long high = wallets.get("high").asLong();
            long medium = wallets.get("medium").asLong();
            return new Stats(total, edges.get("transfers").asLong(), edges.get("bridges").asLong(),
                    Map.of("HIGH", high, "MEDIUM", medium, "LOW", total - high - medium), wallets.get("communities").asLong());
        });
    }
}
