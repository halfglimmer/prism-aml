package com.prism.aml;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.module.etl.LedgerData.Typology;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.Driver;
import org.neo4j.driver.Record;
import org.neo4j.driver.SessionConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.util.LinkedMultiValueMap;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;

import static org.assertj.core.api.Assertions.assertThat;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class WaveOneIntegrationTest {

    @Container
    private static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0")
            .withDatabaseName("prism_aml")
            .withUsername("prism_aml")
            .withPassword("prism-test-mysql")
            .withCopyFileToContainer(MountableFile.forHostPath(infrastructure("mysql/init/01_init_mysql.sql")),
                    "/docker-entrypoint-initdb.d/01_init_mysql.sql");

    @Container
    private static final Neo4jContainer<?> NEO4J = new Neo4jContainer<>("neo4j:5.26")
            .withAdminPassword("prism-test-neo4j");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.neo4j.uri", NEO4J::getBoltUrl);
        registry.add("spring.neo4j.authentication.username", () -> "neo4j");
        registry.add("spring.neo4j.authentication.password", NEO4J::getAdminPassword);
        registry.add("spring.data.neo4j.database", () -> "neo4j");
        registry.add("prism.security.jwt.secret",
                () -> "MTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTI=");
    }

    @Autowired
    private TestRestTemplate http;
    @Autowired
    private JdbcTemplate mysql;
    @Autowired
    private Driver neo4j;
    private String sysAdmin;
    private String analyst;
    private String riskAdmin;

    @BeforeEach
    void initialize() throws IOException {
        String cypher = Files.readString(infrastructure("neo4j/init/01_constraints.cypher"));
        try (var session = neo4j.session(SessionConfig.forDatabase("neo4j"))) {
            for (String statement : cypher.split(";")) {
                if (!statement.isBlank()) {
                    session.run(statement).consume();
                }
            }
        }
        sysAdmin = login("sys_admin", "SysAdmin@Prism2026");
        analyst = login("analyst", "Analyst@Prism2026");
        riskAdmin = login("risk_admin", "RiskAdmin@Prism2026");
    }

    @Test
    void allNineSimulationsDriveAnalyticsAndTheThreeBffs() {
        var simulated = request(HttpMethod.POST, "/api/etl/simulate", sysAdmin, Map.of(), HttpStatus.OK);
        String batch = simulated.path("batchId").asText();
        var quality = simulated.path("qualityReport");
        int count = quality.path("successCount").asInt();
        assertThat(count).isGreaterThan(300);
        assertThat(quality.path("successRate").asDouble()).isEqualTo(1.0);
        assertThat(simulated.path("seedAddresses").size()).isEqualTo(9);
        Map<String, Object> storedBatch = mysql.queryForMap(
                "SELECT status, success_count FROM import_batch WHERE batch_no = ?", batch);
        assertThat(storedBatch.get("status")).isEqualTo("SUCCEEDED");
        assertThat(((Number) storedBatch.get("success_count")).intValue()).isEqualTo(count);
        assertThat(query("MATCH ()-[r:TRANSFER {batchId: $batch}]->() RETURN count(r) AS n",
                Map.of("batch", batch)).get("n").asInt()).isEqualTo(count);

        String fan = seed(simulated, Typology.FAN_OUT_SPRAY);
        String otc = seed(simulated, Typology.OTC_CLUSTER_SETTLE);
        String mixer = seed(simulated, Typology.MIXER_INTERACTION);
        String bridge = seed(simulated, Typology.CROSS_CHAIN_HOPPING);
        String wash = seed(simulated, Typology.CYCLIC_WASH_TRADING);
        verifyTypologies(simulated, batch, fan, otc, mixer, wash);

        mysql.update("""
                INSERT INTO alert_record (alert_no, wallet_address, rule_id, typology, risk_score, risk_level, evidence_json)
                SELECT 'TEST-W1-ALERT', ?, id, typology, 85, 'HIGH', JSON_OBJECT('feature', 'fan')
                FROM risk_rule WHERE rule_code = 'FAN_OUT_SPRAY'
                """, fan);
        mysql.update("""
                INSERT INTO case_info (case_no, title, typology, lead_address, alert_ids_json)
                VALUES ('TEST-W1-CASE', 'WaveOne 归集调查', 'FAN_OUT_SPRAY', ?, JSON_ARRAY())
                """, fan);

        var run = request(HttpMethod.POST, "/api/graph/algorithms/run", sysAdmin, null, HttpStatus.OK);
        assertThat(run.path("pageRankIterations").asInt()).isEqualTo(20);
        assertThat(run.path("communityCount").asInt()).isGreaterThan(1);
        for (String hub : List.of(fan, otc)) {
            var stats = query("""
                    MATCH (w:Wallet {address: $address})-[:TRANSFER]-(peer:Wallet)
                    WITH DISTINCT w, peer
                    RETURN w.pageRank AS hub, avg(peer.pageRank) AS periphery,
                           count(CASE WHEN w.communityId <> peer.communityId THEN 1 END) AS outliers
                    """, Map.of("address", hub));
            assertThat(stats.get("hub").asDouble()).isGreaterThan(stats.get("periphery").asDouble() * 2);
            assertThat(stats.get("outliers").asInt()).isZero();
        }

        var dossier = dossier(fan);
        assertThat(dossier.path("wallet").path("address").asText()).isEqualTo(fan);
        assertThat(dossier.path("wallet").path("chain").asText()).isEqualTo("ETH");
        assertThat(dossier.path("wallet").path("totalIn").asDouble()).isPositive();
        assertThat(dossier.path("risk").path("ruleScore").asDouble()).isCloseTo(72.25,
                org.assertj.core.data.Offset.offset(0.001));
        assertThat(dossier.path("risk").path("totalScore").asDouble()).isEqualTo(dossier.path("wallet").path("riskScore").asDouble());
        assertThat(dossier.path("pageRankPercentile").asDouble()).isBetween(0.0, 100.0);
        assertThat(dossier.path("communityMembers").size()).isEqualTo(dossier.path("community").path("memberCount").asInt() - 1);
        assertThat(dossier.path("topInboundCounterparties").size()).isBetween(8, 10);
        assertThat(dossier.path("recentTransactions").size()).isBetween(8, 50);
        assertThat(dossier.path("alerts").get(0).path("evidence").path("feature").asText()).isEqualTo("fan");
        assertThat(textValues(dossier(mixer).path("annotations"), "tagCode")).contains("MIXER_SERVICE");

        var expanded = expand(bridge, "OUT", List.of(bridge), 3);
        assertThat(textValues(expanded.path("nodes"), "id")).doesNotContain(bridge);
        assertThat(textValues(expanded.path("edges"), "type")).contains("TRANSFER", "BRIDGE_LINK");
        assertThat(expanded.path("communities").isEmpty()).isFalse();

        var address = search(fan.substring(0, 12), analyst);
        assertThat(textValues(address.path("addresses"), "address")).contains(fan);
        String hash = dossier.path("recentTransactions").get(0).path("txHash").asText();
        assertThat(textValues(search(hash.substring(2), analyst).path("transactions"), "txHash")).containsExactly(hash);
        assertThat(textValues(search("混币器", analyst).path("labels"), "tagCode")).contains("MIXER_SERVICE");
        assertThat(textValues(search("归集调查", riskAdmin).path("cases"), "caseNo")).contains("TEST-W1-CASE");
        assertThat(textValues(search("TEST-W1", analyst).path("cases"), "caseNo")).contains("TEST-W1-CASE");
        assertThat(search("0x", analyst).path("addresses").size()).isEqualTo(5);

        var page = request(HttpMethod.GET, "/api/etl/batches?page=1&size=2", sysAdmin, null, HttpStatus.OK);
        assertThat(page.path("records").size()).isBetween(1, 2);
        assertThat(request(HttpMethod.GET, "/api/etl/batches/" + batch, sysAdmin, null, HttpStatus.OK)
                .path("qualityReport").path("successCount").asInt()).isEqualTo(count);
        request(HttpMethod.POST, "/api/etl/simulate", analyst, Map.of(), HttpStatus.FORBIDDEN);
        request(HttpMethod.GET, "/api/graph/dossier/" + fan, sysAdmin, null, HttpStatus.FORBIDDEN);
    }

    @Test
    void csvAndJsonDeduplicateQuarantineAndNeverTraverseBackwardInTime() {
        String a = address(101);
        String b = address(102);
        String c = address(103);
        String d = address(104);
        String csv = """
                txHash,fromAddress,toAddress,chain,amount,currency,timestamp,gasFee
                %s,%s,%s,ETH,100,USDT,1000,0.05
                %s,%s,%s,ETH,90,USDT,900,0
                %s,%s,%s,ETH,80,USDT,1100,0
                %s,%s,%s,ETH,100,USDT,1000,0.05
                %s,invalid,%s,ETH,-1,USDT,1200,0
                """.formatted(hash(201), a, b, hash(202), b, c, hash(203), b, d,
                hash(201).substring(2).toUpperCase(), a, b, hash(204), d);
        var first = upload("wave-one.csv", csv);
        var quality = first.path("qualityReport");
        assertThat(quality.path("successCount").asInt()).isEqualTo(3);
        assertThat(quality.path("duplicateCount").asInt()).isEqualTo(1);
        assertThat(quality.path("invalidCount").asInt()).isEqualTo(1);
        assertThat(quality.path("quarantine").get(0).path("row").asInt()).isEqualTo(5);
        assertThat(quality.path("qualityScore").asDouble()).isEqualTo(80);

        var second = upload("wave-one.csv", csv).path("qualityReport");
        assertThat(second.path("successCount").asInt()).isZero();
        assertThat(second.path("duplicateCount").asInt()).isEqualTo(4);
        assertThat(dossier(b).path("wallet").path("txCount").asInt()).isEqualTo(3);

        var incremental = expand(a, "OUT", List.of(a, b), 3);
        assertThat(textValues(incremental.path("nodes"), "address")).containsExactly(d);
        assertThat(textValues(incremental.path("edges"), "txHash")).containsExactly(hash(203));
        var incoming = expand(d, "IN", List.of(d), 3);
        assertThat(textValues(incoming.path("nodes"), "address")).containsExactlyInAnyOrder(a, b);
        assertThat(textValues(incoming.path("edges"), "txHash")).containsExactlyInAnyOrder(hash(201), hash(203));
        var filtered = request(HttpMethod.POST, "/api/graph/expand", analyst, Map.of("centerAddress", a,
                "direction", "OUT", "hops", 3, "startTime", 1000, "endTime", 1050, "minAmount", 90,
                "existingNodeIds", List.of(a)), HttpStatus.OK);
        assertThat(textValues(filtered.path("nodes"), "address")).containsExactly(b);

        String json = """
                [
                  {"txHash":"%s","fromAddress":"%s","toAddress":"%s","chain":"ETH","amount":5,
                   "currency":"ETH","timestamp":"2025-01-01T12:00:00Z"},
                  {"txHash":"%s","fromAddress":"1BoatSLRHtKNngkdXEeobR76b53LETtpyT",
                   "toAddress":"1BitcoinEaterAddressDontSendf59kuE","chain":"BTC","amount":0.1,
                   "currency":"BTC","timestamp":1735733100000},
                  {"txHash":"%s","fromAddress":"%s","toAddress":"%s","chain":"ETH","amount":0,
                   "currency":"ETH","timestamp":1735733100000}
                ]
                """.formatted(hash(205), d, a, hash(206), hash(207), a, d);
        var jsonQuality = upload("wave-one.json", json).path("qualityReport");
        assertThat(jsonQuality.path("successCount").asInt()).isEqualTo(2);
        assertThat(jsonQuality.path("invalidCount").asInt()).isEqualTo(1);
        assertThat(dossier("1BoatSLRHtKNngkdXEeobR76b53LETtpyT").path("wallet").path("chain").asText())
                .isEqualTo("BTC");
    }

    @Test
    void addressAndTransactionAnnotationsAreProjectedAndAudited() {
        var simulated = request(HttpMethod.POST, "/api/etl/simulate", sysAdmin,
                Map.of("noiseTxCount", 0, "typologies", List.of("DEFI_NFT_ANOMALY")), HttpStatus.OK);
        assertThat(simulated.path("seedAddresses").size()).isEqualTo(1);
        String address = seed(simulated, Typology.DEFI_NFT_ANOMALY);
        String hash = dossier(address).path("recentTransactions").get(0).path("txHash").asText();
        var annotation = Map.of("targetType", "ADDRESS", "targetValue", address,
                "tagCode", "MONEY_MULE", "note", "WaveOne 人工线索", "riskWeight", 0.99);
        long id = request(HttpMethod.POST, "/api/graph/annotations", analyst, annotation, HttpStatus.OK).path("id").asLong();
        assertThat(request(HttpMethod.POST, "/api/graph/annotations", analyst, annotation, HttpStatus.OK)
                .path("id").asLong()).isEqualTo(id);
        assertThat(textValues(dossier(address).path("annotations"), "tagCode")).contains("MONEY_MULE");
        assertThat(dossier(address).path("risk").path("tagScore").asDouble()).isEqualTo(99);
        assertThat(textValues(search("人工线索", analyst).path("labels"), "targetValue")).contains(address);

        long txId = request(HttpMethod.POST, "/api/graph/annotations", analyst, Map.of("targetType", "TRANSACTION",
                "targetValue", hash, "tagCode", "SUSPICIOUS_TRANSFER", "riskWeight", 1.0), HttpStatus.OK).path("id").asLong();
        assertThat(dossier(address).path("risk").path("tagScore").asDouble()).isEqualTo(100);
        assertThat(dossier(address).path("recentTransactions").get(0).path("tags").toString()).contains("SUSPICIOUS_TRANSFER");
        request(HttpMethod.POST, "/api/graph/annotations", analyst,
                Map.of("targetType", "ADDRESS", "targetValue", address, "tagCode", "NOT_A_TAG"), HttpStatus.BAD_REQUEST);
        assertThat(query("MATCH (w:Wallet {address: $address}) RETURN w.annotationDirty IS NULL AS clean",
                Map.of("address", address)).get("clean").asBoolean()).isTrue();

        request(HttpMethod.DELETE, "/api/graph/annotations/" + txId, analyst, null, HttpStatus.OK);
        request(HttpMethod.DELETE, "/api/graph/annotations/" + id, analyst, null, HttpStatus.OK);
        assertThat(dossier(address).path("risk").path("tagScore").asDouble()).isLessThan(99);
        assertThat(mysql.queryForObject("SELECT COUNT(*) FROM address_annotation WHERE id IN (?, ?)",
                Integer.class, id, txId)).isZero();

        var stats = request(HttpMethod.POST, "/api/graph/rebuild", sysAdmin, null, HttpStatus.OK);
        assertThat(stats.path("walletCount").asLong()).isPositive();
        assertThat(request(HttpMethod.GET, "/api/graph/stats", analyst, null, HttpStatus.OK)).isEqualTo(stats);
        var errors = request(HttpMethod.GET, "/api/system/logs?logType=EXCEPTION&success=false", sysAdmin, null, HttpStatus.OK);
        assertThat(textValues(errors.path("records"), "action")).contains("graph.annotation.upsert");
        var logs = request(HttpMethod.GET, "/api/system/logs?logType=OPERATION&page=1&size=100", sysAdmin, null, HttpStatus.OK);
        assertThat(textValues(logs.path("records"), "action")).contains("etl.simulate", "graph.annotation.upsert",
                "graph.annotation.delete", "graph.rebuild");
        request(HttpMethod.GET, "/api/system/logs", analyst, null, HttpStatus.FORBIDDEN);
    }

    @Test
    void interruptedMysqlFinalizationCanRecoverFromTheNeo4jReceipt() {
        mysql.update("UPDATE tag_dict SET tag_code = 'WAVE1_TEMP_MULE' WHERE tag_code = 'MONEY_MULE'");
        try {
            request(HttpMethod.POST, "/api/etl/simulate", sysAdmin,
                    Map.of("noiseTxCount", 0, "typologies", List.of("FAN_OUT_SPRAY")), HttpStatus.INTERNAL_SERVER_ERROR);
        } finally {
            mysql.update("UPDATE tag_dict SET tag_code = 'MONEY_MULE' WHERE tag_code = 'WAVE1_TEMP_MULE'");
        }
        String batch = mysql.queryForObject("SELECT batch_no FROM import_batch WHERE status = 'RUNNING'", String.class);
        assertThat(batch).isNotBlank();
        long written = query("MATCH ()-[r:TRANSFER {batchId: $batch}]->() RETURN count(r) AS n",
                Map.of("batch", batch)).get("n").asLong();
        assertThat(written).isPositive();
        request(HttpMethod.POST, "/api/graph/algorithms/run", sysAdmin, null, HttpStatus.OK);
        var recovered = request(HttpMethod.GET, "/api/etl/batches/" + batch, sysAdmin, null, HttpStatus.OK);
        assertThat(recovered.path("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(recovered.path("qualityReport").path("successCount").asLong()).isEqualTo(written);
        assertThat(query("MATCH (w:Wallet {simulationBatchId: $batch}) WHERE 'MONEY_MULE' IN w.tags RETURN count(w) AS n",
                Map.of("batch", batch)).get("n").asInt()).isBetween(8, 12);
    }

    private void verifyTypologies(JsonNode data, String batch, String fan, String otc, String mixer, String wash) {
        assertThat(query("""
                MATCH (source:Wallet)-[a:TRANSFER]->(mule:Wallet)-[b:TRANSFER]->(collector:Wallet {address: $address})
                WHERE 'MONEY_MULE' IN mule.tags AND a.timestamp < b.timestamp
                RETURN count(DISTINCT mule) AS n, count(DISTINCT source) AS sources
                """, Map.of("address", fan)).get("n").asInt()).isBetween(8, 12);
        String turnover = seed(data, Typology.HIGH_FREQ_TURNOVER);
        assertThat(query("MATCH (w:Wallet {address: $address}) RETURN w.txCount AS n, w.totalOut / w.totalIn AS rate",
                Map.of("address", turnover)).get("rate").asDouble()).isGreaterThan(0.98);
        assertThat(query("""
                MATCH ()-[r:TRANSFER]->(w:Wallet {address: $address})
                RETURN count(DISTINCT r.amount) AS denominations, count(r) AS n
                """, Map.of("address", mixer)).get("denominations").asInt()).isEqualTo(1);
        assertThat(query("""
                MATCH (w:Wallet {address: $address})-[r:TRANSFER]->(contract:Wallet)
                WHERE r.amount > 5000 RETURN count(contract) AS n
                """, Map.of("address", seed(data, Typology.DEFI_NFT_ANOMALY))).get("n").asInt()).isEqualTo(2);
        String peel = seed(data, Typology.PEEL_CHAIN_RELAY);
        double lastAmount = Double.MAX_VALUE;
        long lastTime = 0;
        for (int hop = 0; hop < 5; hop++) {
            var edge = query("""
                    MATCH (:Wallet {address: $address})-[r:TRANSFER]->(peer:Wallet)
                    RETURN peer.address AS next, r.amount AS amount, r.timestamp AS time ORDER BY amount DESC LIMIT 1
                    """, Map.of("address", peel));
            assertThat(edge.get("amount").asDouble()).isLessThan(lastAmount);
            assertThat(edge.get("time").asLong()).isGreaterThan(lastTime);
            lastAmount = edge.get("amount").asDouble();
            lastTime = edge.get("time").asLong();
            peel = edge.get("next").asString();
        }
        assertThat(query("""
                MATCH (w:Wallet {address: $address})-[:TRANSFER]-(peer:Wallet)
                WHERE 'OTC_DESK' IN w.tags RETURN count(DISTINCT peer) AS n
                """, Map.of("address", otc)).get("n").asInt()).isBetween(6, 9);
        String exit = seed(data, Typology.PRIVACY_COIN_EXIT);
        assertThat(query("""
                MATCH (w:Wallet {address: $address}) WHERE 'PRIVACY_GATEWAY' IN w.tags
                RETURN w.totalIn AS funds, w.totalOut AS spent
                """, Map.of("address", exit)).get("spent").asDouble()).isZero();
        assertThat(query("""
                MATCH ()-[r:BRIDGE_LINK {batchId: $batch}]->()
                RETURN collect(DISTINCT r.fromChain + '>' + r.toChain) AS chains
                """, Map.of("batch", batch)).get("chains").asList(value -> value.asString()))
                .containsExactlyInAnyOrder("ETH>TRON", "TRON>BSC");
        assertThat(query("""
                MATCH (a:Wallet {address: $address})-[x:TRANSFER]->(b:Wallet)-[y:TRANSFER]->(c:Wallet)-[z:TRANSFER]->(a)
                WHERE x.timestamp < y.timestamp AND y.timestamp < z.timestamp AND a <> b AND b <> c AND a <> c
                RETURN count(z) AS n
                """, Map.of("address", wash)).get("n").asInt()).isEqualTo(1);
        assertThat(mysql.queryForObject("""
                SELECT COUNT(*) FROM address_annotation a JOIN tag_dict t ON a.tag_id = t.id
                WHERE a.target_type = 'ADDRESS' AND a.target_value = ? AND t.tag_code = 'MIXER_SERVICE'
                """, Integer.class, mixer)).isEqualTo(1);
    }

    private JsonNode upload(String name, String content) {
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new ByteArrayResource(content.getBytes(StandardCharsets.UTF_8)) {
            @Override
            public String getFilename() {
                return name;
            }
        });
        var headers = new HttpHeaders();
        headers.setBearerAuth(sysAdmin);
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        var reply = http.postForEntity("/api/etl/upload", new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(reply.getStatusCode()).as("upload " + name + " " + reply.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(reply.getBody().path("code").asInt()).isZero();
        return reply.getBody().path("data");
    }

    private JsonNode expand(String address, String direction, List<String> existing, int hops) {
        return request(HttpMethod.POST, "/api/graph/expand", analyst, Map.of("centerAddress", address,
                "direction", direction, "hops", hops, "minAmount", 0, "existingNodeIds", existing), HttpStatus.OK);
    }

    private JsonNode dossier(String address) {
        return request(HttpMethod.GET, "/api/graph/dossier/" + address, analyst, null, HttpStatus.OK);
    }

    private JsonNode search(String query, String token) {
        return request(HttpMethod.GET, "/api/omni/search?q=" + query, token, null, HttpStatus.OK);
    }

    private String login(String username, String password) {
        return request(HttpMethod.POST, "/api/auth/login", null, Map.of("username", username, "password", password),
                HttpStatus.OK).path("accessToken").asText();
    }

    private JsonNode request(HttpMethod method, String path, String token, Object body, HttpStatus status) {
        var headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (body != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        var reply = http.exchange(path, method, new HttpEntity<>(body, headers), JsonNode.class);
        assertThat(reply.getStatusCode()).as(method + " " + path + " " + reply.getBody()).isEqualTo(status);
        assertThat(reply.getBody()).isNotNull();
        assertThat(reply.getBody().path("code").asInt(-1)).isEqualTo(status == HttpStatus.OK ? 0 : status.value());
        return reply.getBody().path("data");
    }

    private Record query(String cypher, Map<String, Object> parameters) {
        try (var session = neo4j.session(SessionConfig.forDatabase("neo4j"))) {
            return session.run(cypher, parameters).single();
        }
    }

    private List<String> textValues(JsonNode array, String key) {
        return StreamSupport.stream(array.spliterator(), false).map(row -> row.path(key).asText()).toList();
    }

    private String seed(JsonNode data, Typology typology) {
        String value = data.path("seedAddresses").path(typology.name()).asText();
        assertThat(value).isNotBlank();
        return value;
    }

    private static String address(int number) {
        return "0x%040x".formatted(number);
    }

    private static String hash(int number) {
        return "0x%064x".formatted(number);
    }

    private static Path infrastructure(String relative) {
        Path fromBackend = Path.of("..", "docker-env", relative);
        return (Files.isRegularFile(fromBackend) ? fromBackend : Path.of("docker-env", relative)).toAbsolutePath().normalize();
    }
}
