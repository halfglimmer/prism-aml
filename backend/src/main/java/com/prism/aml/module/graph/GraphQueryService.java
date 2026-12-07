package com.prism.aml.module.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.aml.module.etl.ChainIdentifiers;
import com.prism.aml.module.graph.AnnotationStore.Annotation;
import com.prism.aml.module.graph.AnnotationStore.Target;
import com.prism.aml.module.graph.AnnotationStore.TargetType;
import com.prism.aml.module.graph.GraphViews.Edge;
import com.prism.aml.module.graph.GraphViews.Wallet;
import org.neo4j.driver.TransactionContext;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Path;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public class GraphQueryService {

    private static final int MAX_PATHS = 80;
    private static final String PATH_FILTER = """
            WITH p, nodes(p) AS wallets, relationships(p) AS edges
            WHERE all(w IN wallets WHERE single(candidate IN wallets WHERE candidate = w))
              AND all(r IN edges WHERE r.timestamp IS NOT NULL AND coalesce(r.amount, 0.0) >= $minAmount
                  AND ($startTime IS NULL OR r.timestamp >= $startTime)
                  AND ($endTime IS NULL OR r.timestamp <= $endTime))
              AND all(i IN range(1, size(edges) - 1) WHERE edges[i - 1].timestamp <= edges[i].timestamp)
              AND any(w IN wallets WHERE NOT w.address IN $existing)
            RETURN p LIMIT $limit
            """;
    private static final String COUNTERPARTIES = """
            WITH peer, coalesce(r.currency, 'UNKNOWN') AS currency, sum(r.amount) AS amount, count(r) AS transactions
            WITH peer, sum(amount) AS amount, sum(transactions) AS transactions,
                 collect({currency: currency, amount: amount}) AS currencies
            RETURN peer.address AS address, amount, transactions, currencies
            ORDER BY amount DESC, address LIMIT 10
            """;

    private final GraphStore graph;
    private final AnnotationStore annotations;
    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectMapper json;

    public GraphQueryService(GraphStore graph, AnnotationStore annotations, NamedParameterJdbcTemplate jdbc,
                             ObjectMapper json) {
        this.graph = graph;
        this.annotations = annotations;
        this.jdbc = jdbc;
        this.json = json;
    }

    public enum Direction { IN, OUT, BOTH }

    public record Community(long communityId, long memberCount, double averageRiskScore) {
    }

    public record Expansion(List<Wallet> nodes, List<Edge> edges, List<Community> communities) {
    }

    public record RiskBreakdown(double totalScore, double ruleScore, double graphScore, double tagScore, String riskLevel) {
    }

    public record CurrencyAmount(String currency, double amount) {
    }

    public record Counterparty(String address, double totalAmount, long txCount, List<CurrencyAmount> currencies) {
    }

    public record AlertEvidence(String alertNo, String walletAddress, String txHash, String ruleCode, String typology,
                                double riskScore, String riskLevel, String status, JsonNode evidence, LocalDateTime createdAt) {
    }

    public record Dossier(Wallet wallet, RiskBreakdown risk, double pageRankPercentile, Community community,
                          List<Wallet> communityMembers, List<Annotation> annotations,
                          List<Counterparty> topInboundCounterparties, List<Counterparty> topOutboundCounterparties,
                          List<Edge> recentTransactions, List<AlertEvidence> alerts) {
    }

    private record DossierGraph(Wallet wallet, RiskBreakdown risk, double percentile, Community community,
                                List<Wallet> communityMembers, List<Counterparty> inbound, List<Counterparty> outbound,
                                List<Edge> recent) {
    }

    public Expansion expand(String center, Direction direction, int hops, double minimum, Long start, Long end,
                            List<String> existingIds) {
        if (hops < 1 || hops > 3) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "单次穿透仅支持 1 至 3 跳");
        }
        if (start != null && end != null && start > end) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "startTime 不得晚于 endTime");
        }
        String address = ChainIdentifiers.lookupAddress(center);
        Set<String> existing = new LinkedHashSet<>();
        existingIds.stream().map(ChainIdentifiers::lookupAddress).forEach(existing::add);
        return graph.read(tx -> {
            var wallets = new LinkedHashMap<String, Wallet>();
            var edges = new LinkedHashMap<String, Edge>();
            var communityIds = new LinkedHashSet<Long>();
            Wallet focus = GraphViews.wallet(findWallet(tx, address));
            addWallet(focus, existing, wallets, communityIds);

            Map<String, Object> parameters = new HashMap<>();
            parameters.put("address", address);
            parameters.put("minAmount", minimum);
            parameters.put("startTime", start);
            parameters.put("endTime", end);
            parameters.put("existing", List.copyOf(existing));
            parameters.put("limit", direction == Direction.BOTH ? MAX_PATHS / 2 : MAX_PATHS);
            if (direction != Direction.IN) {
                collect(tx, "(center)-[:TRANSFER|BRIDGE_LINK*1.." + hops + "]->(:Wallet)", parameters,
                        existing, wallets, edges, communityIds);
            }
            if (direction != Direction.OUT) {
                collect(tx, "(:Wallet)-[:TRANSFER|BRIDGE_LINK*1.." + hops + "]->(center)", parameters,
                        existing, wallets, edges, communityIds);
            }
            return new Expansion(List.copyOf(wallets.values()), List.copyOf(edges.values()), communities(tx, communityIds));
        });
    }

    public Dossier dossier(String rawAddress) {
        String address = ChainIdentifiers.lookupAddress(rawAddress);
        DossierGraph contents = graph.read(tx -> readDossier(tx, address));
        return new Dossier(contents.wallet(), contents.risk(), contents.percentile(), contents.community(),
                contents.communityMembers(), annotations.annotations(new Target(TargetType.ADDRESS, address)),
                contents.inbound(), contents.outbound(), contents.recent(), alerts(address, contents.recent()));
    }

    private void collect(TransactionContext tx, String pattern, Map<String, Object> parameters, Set<String> existing,
                         Map<String, Wallet> wallets, Map<String, Edge> edges, Set<Long> communityIds) {
        String statement = "MATCH (center:Wallet {address: $address})\nMATCH p = " + pattern + "\n" + PATH_FILTER;
        for (Path path : tx.run(statement, parameters).list(row -> row.get("p").asPath())) {
            for (Node node : path.nodes()) {
                addWallet(GraphViews.wallet(node), existing, wallets, communityIds);
            }
            for (Path.Segment segment : path) {
                String from = segment.start().get("address").asString();
                String to = segment.end().get("address").asString();
                if (!existing.contains(from) || !existing.contains(to)) {
                    Edge edge = GraphViews.edge(segment.relationship(), from, to);
                    edges.putIfAbsent(edge.id(), edge);
                }
            }
        }
    }

    private void addWallet(Wallet wallet, Set<String> existing, Map<String, Wallet> wallets, Set<Long> ids) {
        if (!existing.contains(wallet.address())) {
            wallets.putIfAbsent(wallet.address(), wallet);
            if (wallet.communityId() != null) {
                ids.add(wallet.communityId());
            }
        }
    }

    private Node findWallet(TransactionContext tx, String address) {
        var rows = tx.run("MATCH (w:Wallet {address: $address}) RETURN w", Map.of("address", address)).list();
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "钱包地址不存在");
        }
        return rows.get(0).get("w").asNode();
    }

    private List<Community> communities(TransactionContext tx, Set<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return tx.run("""
                UNWIND $ids AS communityId
                MATCH (w:Wallet {communityId: communityId})
                RETURN communityId, count(w) AS memberCount, avg(coalesce(w.riskScore, 0.0)) AS average
                ORDER BY communityId
                """, Map.of("ids", List.copyOf(ids))).list(row -> new Community(row.get("communityId").asLong(),
                row.get("memberCount").asLong(), row.get("average").asDouble()));
    }

    private DossierGraph readDossier(TransactionContext tx, String address) {
        Node focus = findWallet(tx, address);
        Wallet wallet = GraphViews.wallet(focus);
        var risk = new RiskBreakdown(wallet.riskScore(), focus.get("ruleScore").asDouble(0),
                focus.get("graphScore").asDouble(0), focus.get("tagScore").asDouble(0), wallet.riskLevel());
        double percentile = tx.run("""
                MATCH (w:Wallet)
                RETURN 100.0 * sum(CASE WHEN coalesce(w.pageRank, 0.0) <= $rank THEN 1 ELSE 0 END) / count(w) AS percentile
                """, Map.of("rank", wallet.pageRank())).single().get("percentile").asDouble();
        List<Wallet> members = List.of();
        Community community = null;
        if (wallet.communityId() != null) {
            community = communities(tx, Set.of(wallet.communityId())).get(0);
            members = tx.run("""
                    MATCH (w:Wallet {communityId: $id}) WHERE w.address <> $address
                    RETURN w ORDER BY coalesce(w.pageRank, 0.0) DESC, w.address
                    """, Map.of("id", wallet.communityId(), "address", address)).list(row -> GraphViews.wallet(row.get("w").asNode()));
        }
        var inbound = counterparties(tx, "(w)<-[r:TRANSFER]-(peer:Wallet)", address);
        var outbound = counterparties(tx, "(w)-[r:TRANSFER]->(peer:Wallet)", address);
        List<Edge> recent = tx.run("""
                MATCH (w:Wallet {address: $address})-[r:TRANSFER]-()
                WITH DISTINCT r
                RETURN r, startNode(r).address AS source, endNode(r).address AS target
                ORDER BY r.timestamp DESC, r.txHash LIMIT 50
                """, Map.of("address", address)).list(row -> GraphViews.edge(row.get("r").asRelationship(),
                row.get("source").asString(), row.get("target").asString()));
        return new DossierGraph(wallet, risk, percentile, community, members, inbound, outbound, recent);
    }

    private List<Counterparty> counterparties(TransactionContext tx, String pattern, String address) {
        return tx.run("MATCH (w:Wallet {address: $address})\nMATCH " + pattern + "\n" + COUNTERPARTIES,
                Map.of("address", address)).list(row -> new Counterparty(row.get("address").asString(),
                row.get("amount").asDouble(), row.get("transactions").asLong(),
                row.get("currencies").asList(value -> new CurrencyAmount(value.get("currency").asString(),
                        value.get("amount").asDouble()))));
    }

    private List<AlertEvidence> alerts(String address, List<Edge> recent) {
        List<String> hashes = new ArrayList<>(recent.stream().map(Edge::txHash).toList());
        if (hashes.isEmpty()) {
            hashes.add("");
        }
        return jdbc.query("""
                SELECT a.alert_no, a.wallet_address, a.tx_hash, rule.rule_code, a.typology, a.risk_score, a.risk_level,
                       a.status, a.evidence_json, a.created_at
                FROM alert_record a JOIN risk_rule rule ON rule.id = a.rule_id
                WHERE a.wallet_address = :address OR a.tx_hash IN (:hashes)
                ORDER BY a.created_at DESC, a.id DESC
                """, Map.of("address", address, "hashes", hashes), (row, index) ->
                new AlertEvidence(row.getString("alert_no"), row.getString("wallet_address"), row.getString("tx_hash"),
                        row.getString("rule_code"), row.getString("typology"), row.getDouble("risk_score"),
                        row.getString("risk_level"), row.getString("status"), evidence(row.getString("evidence_json")),
                        row.getObject("created_at", LocalDateTime.class)));
    }

    private JsonNode evidence(String payload) {
        try {
            return json.readTree(payload);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("无法读取预警证据", exception);
        }
    }
}
