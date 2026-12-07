package com.prism.aml.module.rule;

import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.graph.GraphStore;
import com.prism.aml.module.rule.RuleStore.Rule;

import org.neo4j.driver.TransactionConfig;
import org.neo4j.driver.Value;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Path;
import org.neo4j.driver.types.Relationship;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

@Service
public class RuleDetectionEngine {
    private static final int MAX_EDGES = 100_000;
    private static final int MAX_PATH_RESULTS = 12_000;
    private static final Comparator<Edge> TIME =
            Comparator.comparingLong(Edge::timestamp).thenComparing(Edge::id);
    private final GraphStore graph;

    public RuleDetectionEngine(GraphStore graph) {
        this.graph = graph;
    }

    record Wallet(
            String address, List<String> tags, double taint, Long community, double pageRank) {
        boolean tagged(List<String> codes) {
            return tags.stream().anyMatch(codes::contains);
        }
    }

    public record Edge(
            String id,
            String source,
            String target,
            String type,
            String txHash,
            double amount,
            String currency,
            long timestamp,
            String fromChain,
            String toChain,
            Double referenceValue) {
        boolean bridge() {
            return "BRIDGE_LINK".equals(type);
        }
    }

    record Snapshot(
            long start,
            long end,
            long watermark,
            List<Edge> edges,
            Map<String, Wallet> wallets,
            Map<String, List<Edge>> inbound,
            Map<String, List<Edge>> outbound) {}

    public record Hit(
            String address,
            List<Edge> path,
            double rawScore,
            double amount,
            Map<String, Object> actual,
            Map<String, Object> thresholds) {
        public long lastEventTime() {
            return path.stream().mapToLong(Edge::timestamp).max().orElse(0);
        }

        public List<String> hashes() {
            return path.stream()
                    .map(Edge::txHash)
                    .filter(java.util.Objects::nonNull)
                    .distinct()
                    .toList();
        }

        public List<String> addresses() {
            Set<String> result = new LinkedHashSet<>();
            result.add(address);
            for (Edge edge : path) {
                result.add(edge.source());
                result.add(edge.target());
            }
            return List.copyOf(result);
        }

        public String fingerprint(long ruleId) {
            String identity =
                    ruleId
                            + "|"
                            + address
                            + "|"
                            + path.stream()
                                    .map(Edge::id)
                                    .distinct()
                                    .sorted()
                                    .collect(Collectors.joining(","));
            try {
                byte[] hash =
                        MessageDigest.getInstance("SHA-256")
                                .digest(identity.getBytes(StandardCharsets.UTF_8));
                return "A-" + HexFormat.of().formatHex(hash, 0, 16);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    Snapshot load(Instant start, Instant end) {
        return graph.read(
                tx -> {
                    Map<String, Wallet> wallets = new LinkedHashMap<>();
                    Map<String, List<Edge>> inbound = new HashMap<>();
                    Map<String, List<Edge>> outbound = new HashMap<>();
                    List<Edge> edges = new ArrayList<>();
                    var rows =
                            tx.run(
                                    """
                    MATCH (a:Wallet)-[r:TRANSFER|BRIDGE_LINK]->(b:Wallet)
                    WHERE r.timestamp >= $from AND r.timestamp <= $to
                    RETURN a,r,b ORDER BY r.timestamp, coalesce(r.txHash, r.bridgeId) LIMIT $limit
                    """,
                                    Map.of(
                                            "from",
                                            start.toEpochMilli(),
                                            "to",
                                            end.toEpochMilli(),
                                            "limit",
                                            MAX_EDGES + 1));
                    while (rows.hasNext()) {
                        if (edges.size() == MAX_EDGES) {
                            throw SqlSupport.bad("检测窗口超过 100000 条资金边，请缩短窗口");
                        }
                        var row = rows.next();
                        Node from = row.get("a").asNode();
                        Node to = row.get("b").asNode();
                        Wallet a = wallet(from);
                        Wallet b = wallet(to);
                        wallets.putIfAbsent(a.address(), a);
                        wallets.putIfAbsent(b.address(), b);
                        Edge edge = edge(row.get("r").asRelationship(), a.address(), b.address());
                        edges.add(edge);
                        inbound.computeIfAbsent(b.address(), key -> new ArrayList<>()).add(edge);
                        outbound.computeIfAbsent(a.address(), key -> new ArrayList<>()).add(edge);
                    }
                    return new Snapshot(
                            start.toEpochMilli(),
                            end.toEpochMilli(),
                            -1,
                            edges,
                            wallets,
                            inbound,
                            outbound);
                });
    }

    List<Hit> detect(Rule rule, Snapshot snapshot) {
        return detect(rule, snapshot, -1);
    }

    List<Hit> detect(Rule rule, Snapshot source, long watermark) {
        if (watermark >= source.end()) {
            return List.of();
        }
        var snapshot =
                new Snapshot(
                        source.start(),
                        source.end(),
                        watermark,
                        source.edges(),
                        source.wallets(),
                        source.inbound(),
                        source.outbound());
        RuleParameters p = RuleParameters.validated(rule.typology(), rule.paramsJson());
        return switch (rule.typology()) {
            case FAN_OUT_SPRAY -> fan(snapshot, p);
            case HIGH_FREQ_TURNOVER -> turnover(snapshot, p);
            case MIXER_INTERACTION -> mixer(snapshot, p);
            case DEFI_NFT_ANOMALY -> defi(snapshot, p);
            case PEEL_CHAIN_RELAY -> peel(snapshot, p);
            case OTC_CLUSTER_SETTLE -> otc(snapshot, p);
            case PRIVACY_COIN_EXIT -> privacy(snapshot, p);
            case CROSS_CHAIN_HOPPING -> crossChain(snapshot, p);
            case CYCLIC_WASH_TRADING -> cycles(snapshot, p);
        };
    }

    private List<Hit> fan(Snapshot s, RuleParameters p) {
        int minimum = p.integer("minRecipients", 8, 2, 10000);
        double volume = p.number("minTotalAmount", 10000, 0, 1e20);
        int minutes = p.integer("windowMinutes", 60, 1, 10080);
        String currency = p.currency();
        List<Hit> hits = new ArrayList<>();
        for (String address : s.wallets().keySet()) {
            for (boolean incoming : List.of(false, true)) {
                var transfers = currency(edges(s, address, incoming), currency);
                var match =
                        firstWindow(
                                transfers,
                                minutes * 60_000L,
                                minimum,
                                s.watermark(),
                                range ->
                                        sum(range) >= volume && degree(range, incoming) >= minimum);
                if (!match.isEmpty()) {
                    hits.add(
                            hit(
                                    address,
                                    match,
                                    93,
                                    sum(match),
                                    Map.of(
                                            "direction",
                                            incoming ? "IN" : "OUT",
                                            "counterparties",
                                            degree(match, incoming),
                                            "totalAmount",
                                            sum(match),
                                            "windowMillis",
                                            duration(match)),
                                    Map.of(
                                            "minRecipients",
                                            minimum,
                                            "minTotalAmount",
                                            volume,
                                            "windowMinutes",
                                            minutes,
                                            "currency",
                                            currency)));
                }
            }
        }
        return hits;
    }

    private List<Hit> turnover(Snapshot s, RuleParameters p) {
        int minimum = p.integer("minTransfers", 40, 2, 100000);
        double retention = p.number("maxRetentionRatio", 0.05, 0, 1);
        int dwell = p.integer("maxHoldingSeconds", 300, 1, 604800);
        String currency = p.currency();
        List<Hit> hits = new ArrayList<>();
        for (String address : s.wallets().keySet()) {
            List<Edge> transfers =
                    incident(s, address).stream()
                            .filter(
                                    edge ->
                                            !edge.bridge()
                                                    && currency.equals(edge.currency())
                                                    && !edge.source().equals(edge.target()))
                            .toList();
            var window =
                    firstWindow(
                            transfers,
                            p.hours(24),
                            minimum,
                            s.watermark(),
                            slice -> {
                                var measure = turnoverValues(address, slice);
                                return measure.incoming() > 0
                                        && measure.retention() <= retention
                                        && measure.holdingSeconds() <= dwell
                                        && measure.pairedRatio() >= 1 - retention;
                            });
            if (!window.isEmpty()) {
                var measure = turnoverValues(address, window);
                hits.add(
                        hit(
                                address,
                                window,
                                88,
                                measure.incoming(),
                                Map.of(
                                        "transferCount",
                                        window.size(),
                                        "retentionRatio",
                                        measure.retention(),
                                        "holdingSeconds",
                                        measure.holdingSeconds(),
                                        "pairedRatio",
                                        measure.pairedRatio()),
                                Map.of(
                                        "minTransfers",
                                        minimum,
                                        "maxRetentionRatio",
                                        retention,
                                        "maxHoldingSeconds",
                                        dwell,
                                        "windowHours",
                                        p.hours(24) / 3_600_000,
                                        "currency",
                                        currency)));
            }
        }
        return hits;
    }

    private record Turnover(
            double incoming, double retention, double holdingSeconds, double pairedRatio) {}

    private Turnover turnoverValues(String address, List<Edge> window) {
        double moneyIn = 0;
        double moneyOut = 0;
        double paired = 0;
        double holding = 0;
        var queue = new java.util.ArrayDeque<double[]>();
        for (Edge edge : window) {
            if (edge.target().equals(address)) {
                queue.add(new double[] {edge.amount(), edge.timestamp()});
                moneyIn += edge.amount();
                continue;
            }
            moneyOut += edge.amount();
            double remaining = edge.amount();
            while (remaining > 0 && !queue.isEmpty()) {
                double[] lot = queue.peek();
                double used = Math.min(lot[0], remaining);
                paired += used;
                holding += used * (edge.timestamp() - lot[1]) / 1000.0;
                remaining -= used;
                lot[0] -= used;
                if (lot[0] <= 1e-12) {
                    queue.remove();
                }
            }
        }
        return new Turnover(
                moneyIn,
                moneyIn > 0 ? Math.abs(moneyIn - moneyOut) / moneyIn : 1,
                paired > 0 ? holding / paired : Double.POSITIVE_INFINITY,
                moneyIn > 0 ? paired / moneyIn : 0);
    }

    private List<Hit> mixer(Snapshot s, RuleParameters p) {
        var codes = p.tags("MIXER_SERVICE");
        double taint = p.number("minTaintScore", 35, 0, 100);
        int minimum = p.integer("minEqualTransfers", 3, 2, 1000);
        int hops = p.integer("maxPropagationHops", 3, 1, 3);
        List<Hit> hits = new ArrayList<>();
        for (Wallet wallet : s.wallets().values()) {
            String address = wallet.address();
            var incident = incident(s, address).stream().filter(edge -> !edge.bridge()).toList();
            var sameAmount =
                    firstWindow(
                            incident,
                            p.hours(24),
                            minimum * 2,
                            s.watermark(),
                            window ->
                                    equalPeers(window, address, true) >= minimum
                                            && equalPeers(window, address, false) >= minimum);
            boolean tagged = wallet.tagged(codes) && wallet.taint() >= taint;
            List<Edge> evidence = tagged ? recentWindow(incident, p.hours(24)) : sameAmount;
            if (!evidence.isEmpty()) {
                var affectedPath =
                        tagged
                                ? temporalUpstream(
                                        s,
                                        evidence.stream()
                                                .filter(e -> e.target().equals(address))
                                                .findFirst()
                                                .orElse(evidence.get(0)),
                                        hops,
                                        p.hours(24))
                                : List.<Edge>of();
                List<Edge> path =
                        java.util.stream.Stream.concat(affectedPath.stream(), evidence.stream())
                                .distinct()
                                .sorted(TIME)
                                .toList();
                hits.add(
                        hit(
                                address,
                                path,
                                tagged ? 98 : 81,
                                sum(evidence),
                                Map.of(
                                        "tagged",
                                        tagged,
                                        "tagScore",
                                        wallet.taint(),
                                        "equalInPeers",
                                        equalPeers(evidence, address, true),
                                        "equalOutPeers",
                                        equalPeers(evidence, address, false)),
                                Map.of(
                                        "targetTagCodes",
                                        codes,
                                        "minTaintScore",
                                        taint,
                                        "minEqualTransfers",
                                        minimum,
                                        "maxPropagationHops",
                                        hops,
                                        "windowHours",
                                        p.hours(24) / 3_600_000)));
            }
        }
        return hits;
    }

    private int equalPeers(List<Edge> edges, String address, boolean inbound) {
        Map<List<Object>, Set<String>> amounts = new HashMap<>();
        for (Edge edge : edges) {
            if (address.equals(inbound ? edge.target() : edge.source())) {
                amounts.computeIfAbsent(
                                List.of(edge.currency(), edge.amount()), key -> new HashSet<>())
                        .add(inbound ? edge.source() : edge.target());
            }
        }
        return amounts.values().stream().mapToInt(Set::size).max().orElse(0);
    }

    private List<Hit> defi(Snapshot s, RuleParameters p) {
        var codes = p.tags("UNREGULATED_DEFI", "NFT_WASH");
        double minimum = p.number("minAmount", 5000, 0, 1e20);
        double deviation = p.number("minValuationDeviationRatio", 0.5, 0, 100);
        String currency = p.currency();
        return s.edges().stream()
                .filter(
                        edge ->
                                !edge.bridge()
                                        && currency.equals(edge.currency())
                                        && edge.amount() >= minimum
                                        && (s.wallets().get(edge.source()).tagged(codes)
                                                || s.wallets().get(edge.target()).tagged(codes)))
                .filter(edge -> edge.referenceValue() == null || deviation(edge) >= deviation)
                .map(
                        edge -> {
                            Map<String, Object> measured = new LinkedHashMap<>();
                            measured.put("amount", edge.amount());
                            measured.put(
                                    "valuationDeviationRatio",
                                    edge.referenceValue() == null ? null : deviation(edge));
                            return hit(
                                    s.wallets().get(edge.target()).tagged(codes)
                                            ? edge.target()
                                            : edge.source(),
                                    List.of(edge),
                                    92,
                                    edge.amount(),
                                    measured,
                                    Map.of(
                                            "targetTagCodes",
                                            codes,
                                            "minAmount",
                                            minimum,
                                            "currency",
                                            currency,
                                            "minValuationDeviationRatio",
                                            deviation));
                        })
                .toList();
    }

    private double deviation(Edge edge) {
        return Math.abs(edge.amount() - edge.referenceValue()) / edge.referenceValue();
    }

    private List<Hit> peel(Snapshot s, RuleParameters p) {
        int min = p.integer("minHops", 3, 3, 6);
        int max = p.integer("maxHops", Math.max(min, 6), min, 6);
        double decrease = p.number("minAmountDecreaseRatio", 0.02, 0, 0.9999);
        long window = p.hours(24);
        Map<String, List<Edge>> byOrigin = new LinkedHashMap<>();
        for (int length = max; length >= min; length--) {
            for (List<Edge> path : peelPaths(s, length, window, decrease)) {
                byOrigin.putIfAbsent(path.get(0).source(), path);
            }
        }
        return byOrigin.entrySet().stream()
                .map(
                        entry -> {
                            List<Edge> path = entry.getValue();
                            double measured = 1;
                            for (int i = 1; i < path.size(); i++) {
                                measured =
                                        Math.min(
                                                measured,
                                                1
                                                        - path.get(i).amount()
                                                                / path.get(i - 1).amount());
                            }
                            return hit(
                                    entry.getKey(),
                                    path,
                                    75,
                                    path.get(0).amount(),
                                    Map.of(
                                            "hops",
                                            path.size(),
                                            "minDecreaseRatio",
                                            measured,
                                            "windowMillis",
                                            duration(path)),
                                    Map.of(
                                            "minHops",
                                            min,
                                            "maxHops",
                                            max,
                                            "minAmountDecreaseRatio",
                                            decrease,
                                            "windowMillis",
                                            window));
                        })
                .toList();
    }

    private List<List<Edge>> peelPaths(Snapshot s, int length, long window, double decrease) {
        // Push time and amount predicates into each fixed hop before expanding the next one.
        // Post-filtering the complete path would enumerate parallel OTC transfers combinatorially.
        var query =
                new StringBuilder(
                        """
                MATCH (w0:Wallet)-[r1:TRANSFER]->(w1:Wallet)
                WHERE r1.timestamp >= $start AND r1.timestamp <= $end AND w0 <> w1
                WITH w0,w1,r1
                """);
        var wallets = new ArrayList<>(List.of("w0", "w1"));
        var relationships = new ArrayList<>(List.of("r1"));
        for (int hop = 2; hop <= length; hop++) {
            String previousWallet = "w" + (hop - 1);
            String nextWallet = "w" + hop;
            String previousEdge = "r" + (hop - 1);
            String nextEdge = "r" + hop;
            query.append("MATCH (")
                    .append(previousWallet)
                    .append(")-[")
                    .append(nextEdge)
                    .append(":TRANSFER]->(")
                    .append(nextWallet)
                    .append(":Wallet)\n")
                    .append("WHERE NOT ")
                    .append(nextWallet)
                    .append(" IN [")
                    .append(String.join(",", wallets))
                    .append("]\n")
                    .append("AND ")
                    .append(nextEdge)
                    .append(".timestamp > ")
                    .append(previousEdge)
                    .append(".timestamp\n")
                    .append("AND ")
                    .append(nextEdge)
                    .append(".timestamp <= $end AND ")
                    .append(nextEdge)
                    .append(".timestamp - r1.timestamp <= $window\n")
                    .append("AND ")
                    .append(nextEdge)
                    .append(".currency = r1.currency\n")
                    .append("AND ")
                    .append(nextEdge)
                    .append(".amount < ")
                    .append(previousEdge)
                    .append(".amount\n")
                    .append("AND ")
                    .append(nextEdge)
                    .append(".amount <= ")
                    .append(previousEdge)
                    .append(".amount * (1.0 - $decrease)\n");
            wallets.add(nextWallet);
            relationships.add(nextEdge);
            query.append("WITH ")
                    .append(String.join(",", wallets))
                    .append(",")
                    .append(String.join(",", relationships))
                    .append("\n");
        }
        query.append("WHERE r")
                .append(length)
                .append(".timestamp > $after\n")
                .append("RETURN [w IN [")
                .append(String.join(",", wallets))
                .append("] | w.address] AS addresses,[")
                .append(String.join(",", relationships))
                .append("] AS edges LIMIT $limit");
        return graph.read(
                tx -> {
                    var rows =
                            tx.run(
                                    query.toString(),
                                    Map.of(
                                            "start",
                                            s.start(),
                                            "end",
                                            s.end(),
                                            "after",
                                            s.watermark(),
                                            "window",
                                            window,
                                            "decrease",
                                            decrease,
                                            "limit",
                                            MAX_PATH_RESULTS + 1));
                    var found = new ArrayList<List<Edge>>();
                    while (rows.hasNext()) {
                        requirePathCapacity(found);
                        var row = rows.next();
                        var addresses = row.get("addresses").asList(Value::asString);
                        var edges = row.get("edges").asList(Value::asRelationship);
                        var path = new ArrayList<Edge>(length);
                        for (int i = 0; i < length; i++) {
                            path.add(edge(edges.get(i), addresses.get(i), addresses.get(i + 1)));
                        }
                        found.add(path);
                    }
                    return found;
                },
                TransactionConfig.builder().withTimeout(Duration.ofSeconds(15)).build());
    }

    private List<Hit> otc(Snapshot s, RuleParameters p) {
        int minSize = p.integer("minClusterSize", 3, 2, 1000);
        int maxSize = p.integer("maxClusterSize", Math.max(12, minSize), minSize, 1000);
        int minCount = p.integer("minInternalTransfers", 15, 2, 100000);
        double reciprocity = p.number("minPairReciprocity", 0.5, 0, 1);
        double density = p.number("minDensity", 0.25, 0, 1);
        Map<Long, List<Wallet>> groups =
                s.wallets().values().stream()
                        .filter(wallet -> wallet.community() != null)
                        .collect(Collectors.groupingBy(Wallet::community));
        Map<Long, List<Edge>> internal =
                s.edges().stream()
                        .filter(
                                edge ->
                                        !edge.bridge()
                                                && !edge.source().equals(edge.target())
                                                && s.wallets().get(edge.source()).community()
                                                        != null
                                                && s.wallets()
                                                        .get(edge.source())
                                                        .community()
                                                        .equals(
                                                                s.wallets()
                                                                        .get(edge.target())
                                                                        .community()))
                        .collect(
                                Collectors.groupingBy(
                                        edge -> s.wallets().get(edge.source()).community()));
        List<Hit> result = new ArrayList<>();
        for (var group : groups.entrySet()) {
            var members = group.getValue();
            if (members.size() < minSize || members.size() > maxSize) {
                continue;
            }
            var evidence =
                    firstWindow(
                            internal.getOrDefault(group.getKey(), List.of()),
                            p.hours(48),
                            minCount,
                            s.watermark(),
                            range -> {
                                var measures = communityValues(range);
                                return measures.members() >= minSize
                                        && measures.density() >= density
                                        && measures.reciprocity() >= reciprocity;
                            });
            if (!evidence.isEmpty()) {
                var measured = communityValues(evidence);
                var active =
                        evidence.stream()
                                .flatMap(
                                        edge ->
                                                java.util.stream.Stream.of(
                                                        edge.source(), edge.target()))
                                .collect(Collectors.toSet());
                var hub =
                        members.stream()
                                .filter(wallet -> active.contains(wallet.address()))
                                .max(
                                        Comparator.comparingDouble(Wallet::pageRank)
                                                .thenComparing(Wallet::address))
                                .orElseThrow();
                result.add(
                        hit(
                                hub.address(),
                                evidence,
                                92,
                                sum(evidence),
                                Map.of(
                                        "communityId",
                                        group.getKey(),
                                        "memberCount",
                                        measured.members(),
                                        "internalTransfers",
                                        evidence.size(),
                                        "reciprocity",
                                        measured.reciprocity(),
                                        "density",
                                        measured.density(),
                                        "pageRank",
                                        hub.pageRank()),
                                Map.of(
                                        "minClusterSize",
                                        minSize,
                                        "maxClusterSize",
                                        maxSize,
                                        "minInternalTransfers",
                                        minCount,
                                        "minPairReciprocity",
                                        reciprocity,
                                        "minDensity",
                                        density,
                                        "windowHours",
                                        p.hours(48) / 3_600_000)));
            }
        }
        return result;
    }

    private record CommunityValues(int members, double reciprocity, double density) {}

    private CommunityValues communityValues(List<Edge> edges) {
        Set<String> members = new HashSet<>();
        Set<List<String>> directed = new HashSet<>();
        for (Edge edge : edges) {
            members.add(edge.source());
            members.add(edge.target());
            directed.add(List.of(edge.source(), edge.target()));
        }
        int mutual =
                (int)
                                directed.stream()
                                        .filter(
                                                pair ->
                                                        directed.contains(
                                                                List.of(pair.get(1), pair.get(0))))
                                        .count()
                        / 2;
        int pairs = directed.size() - mutual;
        return new CommunityValues(
                members.size(),
                pairs == 0 ? 0 : (double) mutual / pairs,
                members.size() < 2 ? 0 : 2.0 * pairs / members.size() / (members.size() - 1));
    }

    private List<Hit> privacy(Snapshot s, RuleParameters p) {
        var codes = p.tags("PRIVACY_GATEWAY");
        int hops = p.integer("maxHops", 3, 1, 3);
        List<Hit> hits = new ArrayList<>();
        for (Wallet wallet : s.wallets().values()) {
            if (!wallet.tagged(codes)) {
                continue;
            }
            var inbound = recentWindow(edges(s, wallet.address(), true), p.hours(48));
            for (Edge entry : inbound) {
                var path = temporalUpstream(s, entry, hops, p.hours(48));
                hits.add(
                        hit(
                                wallet.address(),
                                path,
                                96,
                                entry.amount(),
                                Map.of(
                                        "hops",
                                        path.size(),
                                        "incomingAmount",
                                        entry.amount(),
                                        "tagCodes",
                                        wallet.tags()),
                                Map.of(
                                        "targetTagCodes",
                                        codes,
                                        "maxHops",
                                        hops,
                                        "windowHours",
                                        p.hours(48) / 3_600_000)));
            }
        }
        return hits;
    }

    private List<Edge> temporalUpstream(Snapshot s, Edge entry, int hops, long span) {
        List<Edge> path = new ArrayList<>();
        Set<String> visited = new HashSet<>();
        visited.add(entry.target());
        Edge current = entry;
        while (current != null && path.size() < hops) {
            path.add(0, current);
            visited.add(current.source());
            long time = current.timestamp();
            current =
                    edges(s, current.source(), true).stream()
                            .filter(
                                    edge ->
                                            edge.timestamp() < time
                                                    && entry.timestamp() - edge.timestamp() <= span
                                                    && !visited.contains(edge.source()))
                            .max(TIME)
                            .orElse(null);
        }
        return path;
    }

    private List<Hit> crossChain(Snapshot s, RuleParameters p) {
        int min = p.integer("minBridgeHops", 2, 1, 3);
        int max = p.integer("maxHops", 3, min, 3);
        int chains = p.integer("minDistinctChains", 3, 2, 4);
        var codes = p.tags("CROSS_CHAIN_BRIDGE");
        var hits = new LinkedHashMap<String, Hit>();
        for (Edge edge : s.edges()) {
            if (!edge.bridge() && !s.wallets().get(edge.target()).tagged(codes)) {
                continue;
            }
            var start = new ArrayList<Edge>();
            start.add(edge);
            var seen = new HashSet<String>();
            seen.add(edge.source());
            seen.add(edge.target());
            var hit =
                    bridgeWalk(
                            s, start, seen, p.hours(6), min, max, chains, codes, new int[] {5000});
            if (hit != null) {
                hits.putIfAbsent(hit.fingerprint(0), hit);
            }
        }
        return List.copyOf(hits.values());
    }

    private Hit bridgeWalk(
            Snapshot s,
            List<Edge> path,
            Set<String> seen,
            long span,
            int min,
            int max,
            int requiredChains,
            List<String> codes,
            int[] budget) {
        if (--budget[0] < 0) {
            return null;
        }
        var chains = new LinkedHashSet<String>();
        int switches = 0;
        for (int i = 0; i < path.size(); i++) {
            Edge edge = path.get(i);
            chains.add(edge.fromChain());
            chains.add(edge.toChain());
            if (edge.bridge() && !edge.fromChain().equals(edge.toChain())) {
                switches++;
            } else if (i > 0
                    && !edge.bridge()
                    && !path.get(i - 1).toChain().equals(edge.fromChain())) {
                switches++;
            }
        }
        Edge first = path.get(0);
        Edge tail = path.get(path.size() - 1);
        if (switches >= min
                && switches <= max
                && chains.size() >= requiredChains
                && tail.timestamp() > s.watermark()) {
            return hit(
                    first.source(),
                    path,
                    95,
                    first.amount(),
                    Map.of(
                            "bridgeHops",
                            switches,
                            "chains",
                            chains,
                            "distinctChains",
                            chains.size(),
                            "windowMillis",
                            tail.timestamp() - first.timestamp()),
                    Map.of(
                            "minBridgeHops",
                            min,
                            "maxHops",
                            max,
                            "minDistinctChains",
                            requiredChains,
                            "targetTagCodes",
                            codes,
                            "windowMillis",
                            span));
        }
        if (path.size() >= 2 * max + 1 || switches > max) {
            return null;
        }
        for (Edge next : edges(s, tail.target(), false)) {
            if (next.timestamp() <= tail.timestamp()
                    || next.timestamp() - first.timestamp() > span
                    || seen.contains(next.target())
                    || !next.currency().equals(first.currency())
                    || (!tail.toChain().equals(next.fromChain())
                            && !s.wallets().get(tail.target()).tagged(codes))) {
                continue;
            }
            path.add(next);
            seen.add(next.target());
            Hit result = bridgeWalk(s, path, seen, span, min, max, requiredChains, codes, budget);
            seen.remove(next.target());
            path.remove(path.size() - 1);
            if (result != null || budget[0] < 0) {
                return result;
            }
        }
        return null;
    }

    private List<Hit> cycles(Snapshot s, RuleParameters p) {
        double ratio = p.number("minReturnRatio", 0.9, 0, 1);
        long window = p.hours(24);
        var paths =
                paths(
                        """
                MATCH path=(a:Wallet)-[x:TRANSFER]->(b:Wallet)-[y:TRANSFER]->(c:Wallet)-[z:TRANSFER]->(a)
                WHERE a <> b AND a <> c AND b <> c AND x.timestamp >= $start AND z.timestamp <= $end AND z.timestamp > $after
                  AND x.timestamp < y.timestamp AND y.timestamp < z.timestamp AND z.timestamp - x.timestamp <= $window
                  AND x.currency = y.currency AND y.currency = z.currency AND z.amount >= x.amount * $ratio
                RETURN path LIMIT $limit
                """,
                        Map.of(
                                "start",
                                s.start(),
                                "end",
                                s.end(),
                                "window",
                                window,
                                "ratio",
                                ratio,
                                "limit",
                                MAX_PATH_RESULTS + 1,
                                "after",
                                s.watermark()));
        return paths.stream()
                .map(
                        path ->
                                hit(
                                        path.get(0).source(),
                                        path,
                                        97,
                                        path.get(0).amount(),
                                        Map.of(
                                                "hops",
                                                3,
                                                "returnRatio",
                                                path.get(2).amount() / path.get(0).amount(),
                                                "windowMillis",
                                                duration(path)),
                                        Map.of(
                                                "minReturnRatio",
                                                ratio,
                                                "windowMillis",
                                                window,
                                                "strictTimestampOrder",
                                                true)))
                .toList();
    }

    private List<List<Edge>> paths(String query, Map<String, Object> params) {
        return graph.read(
                tx -> {
                    var rows = tx.run(query, params);
                    List<List<Edge>> result = new ArrayList<>();
                    while (rows.hasNext()) {
                        requirePathCapacity(result);
                        Path path = rows.next().get("path").asPath();
                        List<Edge> edges = new ArrayList<>();
                        for (Path.Segment segment : path) {
                            edges.add(
                                    edge(
                                            segment.relationship(),
                                            segment.start().get("address").asString(),
                                            segment.end().get("address").asString()));
                        }
                        result.add(edges);
                    }
                    return result;
                },
                TransactionConfig.builder().withTimeout(Duration.ofSeconds(15)).build());
    }

    private void requirePathCapacity(List<List<Edge>> paths) {
        if (paths.size() >= MAX_PATH_RESULTS) {
            throw SqlSupport.bad("候选路径超过检测上限，请缩短时间窗口");
        }
    }

    private List<Edge> incident(Snapshot s, String address) {
        return java.util.stream.Stream.concat(
                        edges(s, address, true).stream(), edges(s, address, false).stream())
                .distinct()
                .sorted(TIME)
                .toList();
    }

    private List<Edge> edges(Snapshot s, String address, boolean inbound) {
        return (inbound ? s.inbound() : s.outbound()).getOrDefault(address, List.of());
    }

    private List<Edge> currency(List<Edge> edges, String currency) {
        return edges.stream()
                .filter(edge -> !edge.bridge() && currency.equals(edge.currency()))
                .toList();
    }

    private List<Edge> firstWindow(
            List<Edge> edges, long duration, int minimum, long after, Predicate<List<Edge>> test) {
        for (int start = 0, end = 0; start <= edges.size() - minimum; start++) {
            while (end < edges.size()
                    && edges.get(end).timestamp() - edges.get(start).timestamp() <= duration) {
                end++;
            }
            if (end - start >= minimum && edges.get(end - 1).timestamp() > after) {
                List<Edge> window = edges.subList(start, end);
                if (test.test(window)) {
                    return window;
                }
            }
        }
        return List.of();
    }

    private List<Edge> recentWindow(List<Edge> edges, long span) {
        if (edges.isEmpty()) {
            return edges;
        }
        long from = edges.get(edges.size() - 1).timestamp() - span;
        return edges.stream().filter(edge -> edge.timestamp() >= from).toList();
    }

    private long degree(List<Edge> edges, boolean inbound) {
        return edges.stream().map(inbound ? Edge::source : Edge::target).distinct().count();
    }

    private double sum(List<Edge> edges) {
        return edges.stream().mapToDouble(Edge::amount).sum();
    }

    private long duration(List<Edge> edges) {
        return edges.get(edges.size() - 1).timestamp() - edges.get(0).timestamp();
    }

    private Hit hit(
            String address,
            List<Edge> path,
            double score,
            double amount,
            Map<String, Object> actual,
            Map<String, Object> thresholds) {
        return new Hit(address, List.copyOf(path), score, amount, actual, thresholds);
    }

    private Wallet wallet(Node node) {
        var tags = node.get("tags");
        var id = node.get("communityId");
        return new Wallet(
                node.get("address").asString(),
                tags.isNull() ? List.of() : tags.asList(Value::asString),
                node.get("ownTagScore").asDouble(0),
                id.isNull() ? null : id.asLong(),
                node.get("pageRank").asDouble(0));
    }

    private Edge edge(Relationship rel, String from, String to) {
        String hash = rel.get("txHash").asString(null);
        String id = hash == null ? rel.get("bridgeId").asString(rel.elementId()) : hash;
        String chain = rel.get("chain").asString("");
        double reference = rel.get("referenceValue").asDouble(0);
        return new Edge(
                id,
                from,
                to,
                rel.type(),
                hash,
                rel.get("amount").asDouble(0),
                rel.get("currency").asString(""),
                rel.get("timestamp").asLong(),
                rel.get("fromChain").asString(chain),
                rel.get("toChain").asString(chain),
                reference > 0 ? reference : null);
    }
}
