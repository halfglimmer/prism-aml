package com.prism.aml.module.etl;

import java.util.List;
import java.util.Map;

public final class LedgerData {

    private LedgerData() {
    }

    public record Transfer(String txHash, String fromAddress, String toAddress, String chain, double amount,
                           String currency, long timestamp, double gasFee) {
        public Map<String, Object> properties() {
            return Map.of("txHash", txHash, "fromAddress", fromAddress, "toAddress", toAddress, "chain", chain,
                    "amount", amount, "currency", currency, "timestamp", timestamp, "gasFee", gasFee);
        }
    }

    public record Bridge(String bridgeId, String fromAddress, String toAddress, String fromChain, String toChain,
                         double amount, String currency, long timestamp) {
        public Map<String, Object> properties() {
            return Map.of("bridgeId", bridgeId, "fromAddress", fromAddress, "toAddress", toAddress,
                    "fromChain", fromChain, "toChain", toChain, "amount", amount, "currency", currency,
                    "timestamp", timestamp);
        }
    }

    public enum Typology {
        FAN_OUT_SPRAY, HIGH_FREQ_TURNOVER, MIXER_INTERACTION, DEFI_NFT_ANOMALY, PEEL_CHAIN_RELAY,
        OTC_CLUSTER_SETTLE, PRIVACY_COIN_EXIT, CROSS_CHAIN_HOPPING, CYCLIC_WASH_TRADING
    }

    public record RejectedRow(int row, String txHash, String reason) {
    }

    public record Input(int totalCount, List<Transfer> transfers, List<RejectedRow> rejectedRows) {
    }

    public record Simulation(List<Transfer> transfers, List<Bridge> bridges, Map<String, List<String>> labels,
                             Map<Typology, String> seedAddresses) {
    }
}
