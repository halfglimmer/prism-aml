package com.prism.aml.module.graph;

import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.module.etl.EtlService;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class GraphAlgorithmService {

    private static final double DAMPING = 0.85;
    private static final int ITERATIONS = 20;
    private static final int MAX_NODES = 100_000;
    private static final int MAX_ARCS = 500_000;
    private final GraphStore graph;
    private final GraphWriteLock lock;
    private final GraphRiskProjection risk;
    private final GraphTagProjection tags;
    private final EtlService etl;

    public GraphAlgorithmService(GraphStore graph, GraphWriteLock lock, GraphRiskProjection risk, GraphTagProjection tags,
                                 EtlService etl) {
        this.graph = graph;
        this.lock = lock;
        this.risk = risk;
        this.tags = tags;
        this.etl = etl;
    }

    public record RunResult(int walletCount, int weightedArcCount, int communityCount, int pageRankIterations) {
    }

    private record Arc(int from, int to, double weight) {
    }

    private record Snapshot(List<String> addresses, List<Arc> arcs) {
    }

    public RunResult run() {
        return lock.execute(() -> {
            etl.recoverPendingUnderLock();
            tags.recoverDirtyUnderLock();
            Snapshot snapshot = snapshot();
            int size = snapshot.addresses().size();
            if (size == 0) {
                return new RunResult(0, 0, 0, ITERATIONS);
            }
            List<Arc> arcs = snapshot.arcs();
            var communityGraph = Louvain.adjacency(size);
            double[] outgoing = new double[size];
            int[] degree = new int[size];
            for (Arc arc : arcs) {
                outgoing[arc.from()] += arc.weight();
                degree[arc.from()]++;
                degree[arc.to()]++;
                communityGraph.get(arc.from()).merge(arc.to(), arc.weight(), Double::sum);
                communityGraph.get(arc.to()).merge(arc.from(), arc.weight(), Double::sum);
            }
            int[] communities = new Louvain().communities(communityGraph);
            double[] ranks = pageRank(size, arcs, outgoing);
            double low = Arrays.stream(ranks).min().orElse(0);
            double high = Arrays.stream(ranks).max().orElse(0);
            double[] ranked = ranks.clone();
            Arrays.sort(ranked);
            double degreeScale = Math.log1p(Arrays.stream(degree).max().orElse(0));
            var rows = new ArrayList<Map<String, Object>>(size);
            for (int i = 0; i < size; i++) {
                double rank = high > low ? (ranks[i] - low) / (high - low) : (degree[i] == 0 ? 0 : 1);
                double localActivity = degreeScale == 0 ? 0 : Math.log1p(degree[i]) / degreeScale;
                double percentile = degree[i] == 0 ? 0 : rankPercentile(ranked, ranks[i]);
                rows.add(Map.of("address", snapshot.addresses().get(i), "pageRank", rank,
                        "communityId", communities[i] + 1L, "graphScore", 100 * (0.65 * percentile + 0.35 * localActivity)));
            }
            persist(rows);
            return new RunResult(size, arcs.size(), (int) Arrays.stream(communities).distinct().count(), ITERATIONS);
        });
    }

    private Snapshot snapshot() {
        return graph.read(tx -> {
            var nodes = tx.run("MATCH (w:Wallet) RETURN w.address AS address ORDER BY address LIMIT $limit",
                    Map.of("limit", MAX_NODES + 1)).list(row -> row.get("address").asString());
            if (nodes.size() > MAX_NODES) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "钱包数超出单次图算法处理上限");
            }
            Map<String, Integer> indexes = new HashMap<>();
            for (int i = 0; i < nodes.size(); i++) {
                indexes.put(nodes.get(i), i);
            }
            var arcs = tx.run("""
                    MATCH (a:Wallet)-[r:TRANSFER|BRIDGE_LINK]->(b:Wallet)
                    WITH a, b, sum(log(1.0 + coalesce(r.amount, 1.0))) AS weight
                    WHERE weight > 0.0
                    RETURN a.address AS source, b.address AS target, weight LIMIT $limit
                    """, Map.of("limit", MAX_ARCS + 1)).list(row ->
                    new Arc(indexes.get(row.get("source").asString()), indexes.get(row.get("target").asString()),
                            row.get("weight").asDouble()));
            if (arcs.size() > MAX_ARCS) {
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, "资金边数超出单次图算法处理上限");
            }
            return new Snapshot(nodes, arcs);
        });
    }

    private double[] pageRank(int size, List<Arc> arcs, double[] weights) {
        double[] ranks = new double[size];
        Arrays.fill(ranks, 1.0 / size);
        for (int iteration = 0; iteration < ITERATIONS; iteration++) {
            double dangling = 0;
            for (int i = 0; i < size; i++) {
                if (weights[i] == 0) {
                    dangling += ranks[i];
                }
            }
            double[] next = new double[size];
            Arrays.fill(next, (1 - DAMPING + DAMPING * dangling) / size);
            for (Arc arc : arcs) {
                next[arc.to()] += DAMPING * ranks[arc.from()] * arc.weight() / weights[arc.from()];
            }
            ranks = next;
        }
        return ranks;
    }

    private double rankPercentile(double[] sortedRanks, double rank) {
        int lower = 0;
        int upper = sortedRanks.length;
        while (lower < upper) {
            int midpoint = lower + (upper - lower) / 2;
            if (sortedRanks[midpoint] <= rank) {
                lower = midpoint + 1;
            } else {
                upper = midpoint;
            }
        }
        return (double) lower / sortedRanks.length;
    }

    private void persist(List<Map<String, Object>> rows) {
        var ruleScores = risk.ruleScores();
        graph.write(tx -> {
            for (int start = 0; start < rows.size(); start += 1000) {
                tx.run("""
                        UNWIND $rows AS row
                        MATCH (w:Wallet {address: row.address})
                        SET w.pageRank = row.pageRank, w.communityId = row.communityId, w.graphScore = row.graphScore
                        """, Map.of("rows", rows.subList(start, Math.min(start + 1000, rows.size())))).consume();
            }
            risk.refreshAll(tx, ruleScores);
            return null;
        });
    }
}
