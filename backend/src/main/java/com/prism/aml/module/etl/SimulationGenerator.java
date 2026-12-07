package com.prism.aml.module.etl;

import com.prism.aml.module.etl.LedgerData.Bridge;
import com.prism.aml.module.etl.LedgerData.Simulation;
import com.prism.aml.module.etl.LedgerData.Transfer;
import com.prism.aml.module.etl.LedgerData.Typology;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;

@Component
public class SimulationGenerator {

    public Simulation generate(UUID namespace, int noiseCount, List<Typology> selected) {
        var scenario = new Scenario(namespace);
        for (Typology typology : selected) {
            scenario.seeds.put(typology, switch (typology) {
                case FAN_OUT_SPRAY -> scenario.fanOut();
                case HIGH_FREQ_TURNOVER -> scenario.turnover();
                case MIXER_INTERACTION -> scenario.mixer();
                case DEFI_NFT_ANOMALY -> scenario.defiNft();
                case PEEL_CHAIN_RELAY -> scenario.peelChain();
                case OTC_CLUSTER_SETTLE -> scenario.otc();
                case PRIVACY_COIN_EXIT -> scenario.privacyExit();
                case CROSS_CHAIN_HOPPING -> scenario.bridgeHops();
                case CYCLIC_WASH_TRADING -> scenario.cyclic();
            });
        }
        scenario.noise(noiseCount);
        return new Simulation(scenario.transfers, scenario.bridges, scenario.labels, scenario.seeds);
    }

    private static final class Scenario {
        private final List<Transfer> transfers = new ArrayList<>();
        private final List<Bridge> bridges = new ArrayList<>();
        private final Map<String, List<String>> labels = new LinkedHashMap<>();
        private final Map<Typology, String> seeds = new EnumMap<>(Typology.class);
        private final UUID namespace;
        private final SplittableRandom random;
        private final MessageDigest digest;
        private final long origin = Instant.now().minusSeconds(2 * 86_400).toEpochMilli();
        private int nextWallet;
        private int nextTransfer;

        private Scenario(UUID namespace) {
            this.namespace = namespace;
            this.random = new SplittableRandom(namespace.getMostSignificantBits());
            try {
                this.digest = MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException exception) {
                throw new IllegalStateException(exception);
            }
        }

        private String fanOut() {
            String source = wallet("ETH");
            String collector = wallet("ETH");
            for (int i = 0; i < 10; i++) {
                String mule = tagged("ETH", "MONEY_MULE");
                transfer("ETH", source, mule, 1800, 10L * i);
                transfer("ETH", mule, collector, 1770, 900 + 9L * i);
            }
            return collector;
        }

        private String turnover() {
            String seed = null;
            String source = wallet("TRON");
            String sink = wallet("TRON");
            for (int i = 0; i < 6; i++) {
                String account = tagged("TRON", "GAMBLING_POOL");
                if (seed == null) {
                    seed = account;
                }
                for (int repetition = 0; repetition < 24; repetition++) {
                    long time = 2_000 + repetition * 45L + i * 3L;
                    double amount = 20 + (repetition % 9) * 3;
                    transfer("TRON", source, account, amount, time);
                    transfer("TRON", account, sink, amount * 0.995, time + 2);
                }
            }
            return seed;
        }

        private String mixer() {
            String pool = tagged("ETH", "MIXER_SERVICE");
            for (int i = 0; i < 8; i++) {
                transfer("ETH", wallet("ETH"), pool, 1000, 5_000 + i * 30L);
            }
            for (int i = 0; i < 10; i++) {
                transfer("ETH", pool, wallet("ETH"), 790, 8_000 + i * 45L);
            }
            return pool;
        }

        private String defiNft() {
            String wallet = wallet("ETH");
            String defi = tagged("ETH", "UNREGULATED_DEFI");
            String nft = tagged("ETH", "NFT_WASH");
            transfer("ETH", wallet, defi, 85_000, 11_000);
            transfer("ETH", defi, wallet("ETH"), 82_000, 11_120);
            transfer("ETH", wallet, nft, 40_000, 11_240);
            transfer("ETH", nft, wallet("ETH"), 38_000, 11_400);
            return wallet;
        }

        private String peelChain() {
            String seed = wallet("ETH");
            String current = seed;
            for (int i = 0; i < 5; i++) {
                String next = tagged("ETH", "P2P_RELAY");
                long time = 13_000 + i * 120L;
                transfer("ETH", current, next, 14_000 - i * 560, time);
                transfer("ETH", next, wallet("ETH"), 560, time + 45);
                current = next;
            }
            return seed;
        }

        private String otc() {
            String desk = tagged("BSC", "OTC_DESK");
            List<String> members = new ArrayList<>();
            for (int i = 0; i < 7; i++) {
                members.add(wallet("BSC"));
            }
            for (int cycle = 0; cycle < 4; cycle++) {
                for (int i = 0; i < members.size(); i++) {
                    long time = 15_000 + cycle * 120L + i * 10L;
                    String member = members.get(i);
                    transfer("BSC", member, desk, 3_600 + 40 * i, time);
                    transfer("BSC", desk, member, 3_300 + 40 * i, time + 2);
                    transfer("BSC", member, members.get((i + 1) % members.size()), 95, time + 4);
                    transfer("BSC", members.get((i + 1) % members.size()), member, 85, time + 6);
                }
            }
            return desk;
        }

        private String privacyExit() {
            String gateway = tagged("TRON", "PRIVACY_GATEWAY");
            for (int i = 0; i < 3; i++) {
                String relay = wallet("TRON");
                String exchange = wallet("TRON");
                long time = 18_000 + i * 90L;
                transfer("TRON", wallet("TRON"), relay, 7_200, time);
                transfer("TRON", relay, exchange, 7_100, time + 15);
                transfer("TRON", exchange, gateway, 7_000, time + 30);
            }
            return gateway;
        }

        private String bridgeHops() {
            String seed = wallet("ETH");
            String eth = tagged("ETH", "CROSS_CHAIN_BRIDGE");
            String tronIn = tagged("TRON", "CROSS_CHAIN_BRIDGE");
            String tronOut = tagged("TRON", "CROSS_CHAIN_BRIDGE");
            String bsc = tagged("BSC", "CROSS_CHAIN_BRIDGE");
            transfer("ETH", seed, eth, 24_000, 20_000);
            bridge(eth, tronIn, "ETH", "TRON", 23_940, 20_060);
            transfer("TRON", tronIn, tronOut, 23_920, 20_120);
            bridge(tronOut, bsc, "TRON", "BSC", 23_850, 20_180);
            transfer("BSC", bsc, wallet("BSC"), 23_820, 20_240);
            return seed;
        }

        private String cyclic() {
            String first = tagged("ETH", "WASH_TRADING");
            String second = tagged("ETH", "WASH_TRADING");
            String third = tagged("ETH", "WASH_TRADING");
            transfer("ETH", first, second, 12_000, 23_000);
            transfer("ETH", second, third, 11_900, 23_030);
            transfer("ETH", third, first, 11_800, 23_060);
            return first;
        }

        private void noise(int count) {
            if (count == 0) {
                return;
            }
            var chains = List.of("ETH", "TRON", "BSC");
            var wallets = new ArrayList<List<String>>();
            for (String chain : chains) {
                int walletCount = Math.max(2, Math.min(150, count / 4));
                var chainWallets = new ArrayList<String>();
                for (int i = 0; i < walletCount; i++) {
                    chainWallets.add(wallet(chain));
                }
                wallets.add(chainWallets);
            }
            for (int i = 0; i < count; i++) {
                int chain = random.nextInt(chains.size());
                var pool = wallets.get(chain);
                int from = random.nextInt(pool.size());
                int to = (from + random.nextInt(1, pool.size())) % pool.size();
                transfer(chains.get(chain), pool.get(from), pool.get(to), random.nextInt(1, 500) / 10.0, 25_000L + i);
            }
        }

        private String tagged(String chain, String label) {
            String address = wallet(chain);
            labels.put(address, List.of(label));
            return address;
        }

        private String wallet(String chain) {
            String hex = identifier("wallet", nextWallet++).substring(0, 40);
            return "TRON".equals(chain) ? ChainIdentifiers.address(chain, "41" + hex) : "0x" + hex;
        }

        private void transfer(String chain, String from, String to, double amount, long seconds) {
            String hash = "0x" + identifier("tx", nextTransfer++);
            transfers.add(new Transfer(hash, from, to, chain, amount, "USDT", origin + 1_000 * seconds, 0.01));
        }

        private void bridge(String from, String to, String source, String destination, double amount, long seconds) {
            String id = identifier("bridge", bridges.size());
            bridges.add(new Bridge(id, from, to, source, destination, amount, "USDT", origin + 1_000 * seconds));
        }

        private String identifier(String kind, int number) {
            return HexFormat.of().formatHex(digest.digest((namespace + ":" + kind + ":" + number)
                    .getBytes(StandardCharsets.UTF_8)));
        }
    }
}
