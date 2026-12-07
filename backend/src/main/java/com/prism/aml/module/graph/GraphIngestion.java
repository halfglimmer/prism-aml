package com.prism.aml.module.graph;

import com.prism.aml.module.etl.LedgerData.Bridge;
import com.prism.aml.module.etl.LedgerData.Transfer;
import com.prism.aml.module.graph.AnnotationStore.TagState;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class GraphIngestion {

    private static final int CHUNK_SIZE = 500;
    private static final String WALLETS = """
            UNWIND $rows AS row
            MERGE (w:Wallet {address: row.address})
            ON CREATE SET w.chain = head(row.chains), w.totalIn = 0.0, w.totalOut = 0.0, w.txCount = 0,
                          w.riskScore = 0.0, w.riskLevel = 'LOW', w.pageRank = 0.0, w.tags = []
            WITH w, row, coalesce(w.chains, [w.chain]) AS existing
            SET w.chains = existing + [chain IN row.chains WHERE NOT chain IN existing]
            """;
    private static final String TRANSFERS = """
            UNWIND $rows AS row
            MATCH (a:Wallet {address: row.fromAddress}), (b:Wallet {address: row.toAddress})
            MERGE (a)-[t:TRANSFER {txHash: row.txHash}]->(b)
            ON CREATE SET t.amount = row.amount, t.currency = row.currency, t.timestamp = row.timestamp,
                          t.chain = row.chain, t.gasFee = row.gasFee, t.batchId = $batchId
            RETURN count(CASE WHEN t.batchId = $batchId THEN 1 END) AS accepted
            """;
    private static final String BRIDGES = """
            UNWIND $rows AS row
            MATCH (a:Wallet {address: row.fromAddress}), (b:Wallet {address: row.toAddress})
            MERGE (a)-[bLink:BRIDGE_LINK {bridgeId: row.bridgeId}]->(b)
            ON CREATE SET bLink.amount = row.amount, bLink.currency = row.currency, bLink.timestamp = row.timestamp,
                          bLink.fromChain = row.fromChain, bLink.toChain = row.toChain, bLink.batchId = $batchId
            RETURN count(CASE WHEN bLink.batchId = $batchId THEN 1 END) AS accepted
            """;
    private static final String SIMULATION_TAGS = """
            UNWIND $rows AS row
            MATCH (w:Wallet {address: row.address})
            SET w.simulationBatchId = $batchId, w.simulationTagCodes = row.codes,
                w.tags = row.tags, w.ownTagScore = row.score
            """;
    private static final String TOTALS = """
            CALL {
                WITH w
                OPTIONAL MATCH ()-[incoming:TRANSFER]->(w)
                RETURN sum(incoming.amount) AS totalIn
            }
            CALL {
                WITH w
                OPTIONAL MATCH (w)-[outgoing:TRANSFER]->()
                RETURN sum(outgoing.amount) AS totalOut
            }
            CALL {
                WITH w
                OPTIONAL MATCH (w)-[incident:TRANSFER]-()
                RETURN count(DISTINCT incident) AS txCount
            }
            SET w.totalIn = totalIn, w.totalOut = totalOut, w.txCount = txCount
            """;
    private final GraphStore graph;
    private final GraphRiskProjection risk;

    public GraphIngestion(GraphStore graph, GraphRiskProjection risk) {
        this.graph = graph;
        this.risk = risk;
    }

    public Set<String> existingHashes(Collection<String> hashes) {
        List<String> ordered = List.copyOf(hashes);
        return graph.read(tx -> {
            Set<String> existing = new LinkedHashSet<>();
            for (int start = 0; start < ordered.size(); start += CHUNK_SIZE) {
                tx.run("""
                        UNWIND $hashes AS hash
                        MATCH ()-[r:TRANSFER {txHash: hash}]->()
                        RETURN r.txHash AS hash
                        """, Map.of("hashes", ordered.subList(start, Math.min(start + CHUNK_SIZE, ordered.size()))))
                        .list(row -> existing.add(row.get("hash").asString()));
            }
            return existing;
        });
    }

    public boolean hasWallets() {
        return graph.read(tx -> tx.run("MATCH (w:Wallet) RETURN w LIMIT 1").hasNext());
    }

    public void writeBatch(String batchId, List<Transfer> transfers, List<Bridge> bridges,
                           Map<String, List<String>> labels, Map<String, TagState> tagStates) {
        Map<String, Set<String>> chains = new LinkedHashMap<>();
        for (Transfer transfer : transfers) {
            addChain(chains, transfer.fromAddress(), transfer.chain());
            addChain(chains, transfer.toAddress(), transfer.chain());
        }
        for (Bridge bridge : bridges) {
            addChain(chains, bridge.fromAddress(), bridge.fromChain());
            addChain(chains, bridge.toAddress(), bridge.toChain());
        }
        var wallets = new ArrayList<Map<String, Object>>();
        chains.forEach((address, seen) -> wallets.add(Map.of("address", address, "chains", List.copyOf(seen))));
        Map<String, Double> ruleScores = risk.ruleScores();
        graph.write(tx -> {
            writeChunks(tx, WALLETS, batchId, wallets, false);
            writeChunks(tx, TRANSFERS, batchId, transfers.stream().map(Transfer::properties).toList(), true);
            writeChunks(tx, BRIDGES, batchId, bridges.stream().map(Bridge::properties).toList(), true);
            projectSimulationTags(tx, batchId, labels, tagStates);
            writeChunks(tx, """
                    UNWIND $rows AS row
                    MATCH (w:Wallet {address: row.address})
                    """ + TOTALS, batchId, wallets, false);
            risk.refreshAround(tx, List.copyOf(chains.keySet()), ruleScores);
            return null;
        });
    }

    public void restoreSimulationTags(String batchId, Map<String, List<String>> labels, Map<String, TagState> tagStates) {
        Map<String, Double> ruleScores = risk.ruleScores();
        graph.write(tx -> {
            projectSimulationTags(tx, batchId, labels, tagStates);
            risk.refreshAround(tx, List.copyOf(labels.keySet()), ruleScores);
            return null;
        });
    }

    public long persistedTransfers(String batchId) {
        return graph.read(tx -> tx.run("""
                MATCH ()-[r:TRANSFER {batchId: $batchId}]->()
                RETURN count(r) AS count
                """, Map.of("batchId", batchId)).single().get("count").asLong());
    }

    public Map<String, List<String>> simulationLabels(String batchId) {
        return graph.read(tx -> {
            Map<String, List<String>> result = new LinkedHashMap<>();
            tx.run("""
                    MATCH (w:Wallet {simulationBatchId: $batchId})
                    RETURN w.address AS address, w.simulationTagCodes AS codes
                    """, Map.of("batchId", batchId)).list(row ->
                    result.put(row.get("address").asString(), row.get("codes").asList(Value::asString)));
            return result;
        });
    }

    public void recomputeTotals(TransactionContext tx) {
        tx.run("MATCH (w:Wallet)\n" + TOTALS).consume();
    }

    private void addChain(Map<String, Set<String>> chains, String wallet, String chain) {
        chains.computeIfAbsent(wallet, key -> new LinkedHashSet<>()).add(chain);
    }

    private void projectSimulationTags(TransactionContext tx, String batchId, Map<String, List<String>> labels,
                                       Map<String, TagState> tagStates) {
        var rows = new ArrayList<Map<String, Object>>();
        labels.forEach((address, codes) -> {
            TagState tags = tagStates.get(address);
            rows.add(Map.of("address", address, "codes", codes, "tags", tags.tags(), "score", tags.score()));
        });
        writeChunks(tx, SIMULATION_TAGS, batchId, rows, false);
    }

    private void writeChunks(TransactionContext tx, String statement, String batchId, List<Map<String, Object>> rows,
                             boolean verifyAccepted) {
        for (int start = 0; start < rows.size(); start += CHUNK_SIZE) {
            var chunk = rows.subList(start, Math.min(start + CHUNK_SIZE, rows.size()));
            var result = tx.run(statement, Map.of("batchId", batchId, "rows", chunk));
            if (verifyAccepted && result.single().get("accepted").asInt() != chunk.size()) {
                throw new IllegalStateException("图谱写入与导入批次不匹配");
            }
            result.consume();
        }
    }
}
