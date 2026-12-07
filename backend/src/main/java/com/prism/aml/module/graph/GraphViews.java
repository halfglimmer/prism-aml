package com.prism.aml.module.graph;

import org.neo4j.driver.Value;
import org.neo4j.driver.types.Node;
import org.neo4j.driver.types.Relationship;

import java.util.List;

final class GraphViews {

    private GraphViews() {
    }

    public record Wallet(String id, String address, String chain, List<String> chains, double totalIn, double totalOut,
                         long txCount, double pageRank, Long communityId, double riskScore, String riskLevel,
                         List<String> tags) {
    }

    public record Edge(String id, String source, String target, String type, String txHash, double amount,
                       String currency, long timestamp, Double gasFee, String batchId, String chain,
                       String fromChain, String toChain, List<String> tags) {
    }

    static Wallet wallet(Node node) {
        String address = node.get("address").asString();
        String chain = node.get("chain").asString(null);
        List<String> chains = strings(node.get("chains"));
        return new Wallet(address, address, chain, chains.isEmpty() && chain != null ? List.of(chain) : chains,
                node.get("totalIn").asDouble(0), node.get("totalOut").asDouble(0), node.get("txCount").asLong(0),
                node.get("pageRank").asDouble(0), nullableLong(node.get("communityId")), node.get("riskScore").asDouble(0),
                node.get("riskLevel").asString("LOW"), strings(node.get("tags")));
    }

    static Edge edge(Relationship edge, String source, String target) {
        String hash = edge.get("txHash").asString(null);
        String id = hash == null ? "bridge:" + edge.get("bridgeId").asString(edge.elementId()) : hash;
        Value gas = edge.get("gasFee");
        return new Edge(id, source, target, edge.type(), hash, edge.get("amount").asDouble(0),
                edge.get("currency").asString(null), edge.get("timestamp").asLong(0), gas.isNull() ? null : gas.asDouble(),
                edge.get("batchId").asString(null), edge.get("chain").asString(null),
                edge.get("fromChain").asString(null), edge.get("toChain").asString(null), strings(edge.get("tags")));
    }

    private static List<String> strings(Value value) {
        return value.isNull() ? List.of() : value.asList(Value::asString);
    }

    private static Long nullableLong(Value value) {
        return value.isNull() ? null : value.asLong();
    }
}
