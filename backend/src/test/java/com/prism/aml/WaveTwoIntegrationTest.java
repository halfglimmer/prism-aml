package com.prism.aml;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.aml.module.etl.LedgerData.Typology;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.driver.Driver;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.messaging.converter.MappingJackson2MessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;
import org.springframework.web.socket.sockjs.client.RestTemplateXhrTransport;
import org.springframework.web.socket.sockjs.client.SockJsClient;
import org.springframework.web.socket.sockjs.client.WebSocketTransport;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.containers.Neo4jContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.StreamSupport;

@Testcontainers
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"prism.detection.poll-millis=1000"})
class WaveTwoIntegrationTest {
    private static final Path BACKUP_DIRECTORY = temporaryDirectory();

    @Container
    private static final MySQLContainer<?> MYSQL =
            new MySQLContainer<>("mysql:8.0")
                    .withDatabaseName("prism_aml")
                    .withUsername("prism_aml")
                    .withPassword("prism-wave2-mysql")
                    .withCopyFileToContainer(
                            MountableFile.forHostPath(
                                    infrastructure("mysql/init/01_init_mysql.sql")),
                            "/docker-entrypoint-initdb.d/01_init_mysql.sql");

    @Container
    private static final Neo4jContainer<?> NEO4J =
            new Neo4jContainer<>("neo4j:5.26").withAdminPassword("prism-wave2-neo4j");

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.neo4j.uri", NEO4J::getBoltUrl);
        registry.add("spring.neo4j.authentication.username", () -> "neo4j");
        registry.add("spring.neo4j.authentication.password", NEO4J::getAdminPassword);
        registry.add("spring.data.neo4j.database", () -> "neo4j");
        registry.add(
                "prism.security.jwt.secret", () -> "MTIzNDU2Nzg5MDEyMzQ1Njc4OTAxMjM0NTY3ODkwMTI=");
        registry.add("prism.operations.backup-dir", BACKUP_DIRECTORY::toString);
    }

    @Autowired private TestRestTemplate http;
    @Autowired private ObjectMapper json;
    @Autowired private Driver graph;
    @LocalServerPort private int port;
    private String system;
    private String risk;
    private String analyst;

    @BeforeEach
    void setUp() throws IOException {
        http.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
        try (var session = graph.session()) {
            for (String statement :
                    Files.readString(infrastructure("neo4j/init/01_constraints.cypher"))
                            .split(";")) {
                if (!statement.isBlank()) {
                    session.run(statement).consume();
                }
            }
        }
        system = login("sys_admin", "SysAdmin@Prism2026");
        risk = login("risk_admin", "RiskAdmin@Prism2026");
        analyst = login("analyst", "Analyst@Prism2026");
    }

    @Test
    void nineDetectorsPublishPersistedEvidenceAndSupportReviewCaseReportsAndSnapshotRestore()
            throws Exception {
        var simulation = ok(HttpMethod.POST, "/api/etl/simulate", system, Map.of());
        assertThat(simulation.path("seedAddresses").size()).isEqualTo(9);
        var metrics = ok(HttpMethod.POST, "/api/graph/algorithms/run", system, null);
        assertThat(metrics.path("communityCount").asInt()).isPositive();
        var sockInfo = http.getForEntity("/ws/info", JsonNode.class);
        assertThat(sockInfo.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sockInfo.getBody().path("websocket").asBoolean()).isTrue();

        var channel = new LinkedBlockingQueue<JsonNode>();
        var client = new WebSocketStompClient(new StandardWebSocketClient());
        var converter = new MappingJackson2MessageConverter();
        converter.setObjectMapper(json);
        client.setMessageConverter(converter);
        StompHeaders credentials = new StompHeaders();
        credentials.add("Authorization", "Bearer " + analyst);
        WebSocketHttpHeaders handshake = new WebSocketHttpHeaders();
        handshake.setOrigin("http://localhost:5173");
        StompSession subscription =
                client.connectAsync(
                                "ws://127.0.0.1:" + port + "/ws",
                                handshake,
                                credentials,
                                new StompSessionHandlerAdapter() {})
                        .get(15, TimeUnit.SECONDS);
        try {
            subscribe(subscription, channel);
            awaitTestPush(channel);
            verifySockJs(handshake, credentials, converter);
            channel.clear();

            Instant until = Instant.now().plus(2, ChronoUnit.SECONDS);
            Instant from = until.minus(4, ChronoUnit.DAYS);
            var task = runTask("wave2 全量验证", "FULL", from, until, true);
            assertThat(task.path("hitCount").asInt()).isGreaterThanOrEqualTo(9);
            assertThat(task.path("execLog").asText())
                    .contains("FAN_OUT_SPRAY", "OTC_CLUSTER_SETTLE", "CYCLIC_WASH_TRADING");

            JsonNode delivered = channel.poll(10, TimeUnit.SECONDS);
            while (delivered != null
                    && (delivered.path("evidenceJson").path("test").asBoolean()
                            || !delivered.path("riskLevel").asText().equals("HIGH"))) {
                delivered = channel.poll(10, TimeUnit.SECONDS);
            }
            assertThat(delivered).as("检测任务发布的真实预警").isNotNull();
            assertThat(delivered.path("riskLevel").asText()).isEqualTo("HIGH");
            assertThat(delivered.path("evidenceJson").path("path").isEmpty()).isFalse();
            var persisted =
                    ok(
                            HttpMethod.GET,
                            "/api/alerts/" + delivered.path("id").asLong(),
                            analyst,
                            null);
            assertThat(persisted.path("alertNo").asText())
                    .isEqualTo(delivered.path("alertNo").asText());

            var alerts = ok(HttpMethod.GET, "/api/alerts?size=100", analyst, null);
            var records = new ArrayList<>(nodes(alerts.path("records")));
            for (int page = 2; records.size() < alerts.path("total").asLong(); page++) {
                var next =
                        ok(HttpMethod.GET, "/api/alerts?page=" + page + "&size=100", analyst, null);
                var batch = nodes(next.path("records"));
                assertThat(batch).isNotEmpty();
                records.addAll(batch);
            }
            assertThat(
                            records.stream()
                                    .map(item -> item.path("typology").asText())
                                    .distinct()
                                    .toList())
                    .containsExactlyInAnyOrderElementsOf(
                            Arrays.stream(Typology.values()).map(Enum::name).toList());
            for (var item : records) {
                var evidence = item.path("evidenceJson");
                assertThat(evidence.path("addresses").isEmpty()).isFalse();
                assertThat(evidence.path("txHashes").isArray()).isTrue();
                assertThat(evidence.path("actual").isObject()).isTrue();
                assertThat(evidence.path("thresholds").isObject()).isTrue();
                assertThat(evidence.path("taskId").asLong()).isEqualTo(task.path("id").asLong());
            }
            long total = alerts.path("total").asLong();
            assertThat(runTask("复算同窗口", "FULL", from, until, false).path("hitCount").asLong())
                    .isEqualTo(total);
            assertThat(
                            runTask("增量同窗口", "INCREMENTAL", from, until, false)
                                    .path("hitCount")
                                    .asLong())
                    .isZero();
            assertThat(ok(HttpMethod.GET, "/api/alerts", analyst, null).path("total").asLong())
                    .isEqualTo(total);
            assertThat(
                            ok(HttpMethod.GET, "/api/rules/tasks?status=SUCCEEDED", risk, null)
                                    .path("total")
                                    .asInt())
                    .isGreaterThanOrEqualTo(3);

            String cyclicWallet =
                    simulation.path("seedAddresses").path("CYCLIC_WASH_TRADING").asText();
            var cyclic =
                    records.stream()
                            .filter(
                                    item ->
                                            item.path("typology")
                                                            .asText()
                                                            .equals("CYCLIC_WASH_TRADING")
                                                    && item.path("walletAddress")
                                                            .asText()
                                                            .equals(cyclicWallet))
                            .findFirst()
                            .orElseThrow();
            long alertId = cyclic.path("id").asLong();
            long ruleId = cyclic.path("ruleId").asLong();
            String wallet = cyclic.path("walletAddress").asText();
            var cycle = nodes(cyclic.path("evidenceJson").path("path"));
            Instant cycleStart = Instant.ofEpochMilli(cycle.get(0).path("timestamp").asLong());
            Instant cycleEnd =
                    Instant.ofEpochMilli(cycle.get(cycle.size() - 1).path("timestamp").asLong());
            var beforeRisk =
                    ok(HttpMethod.GET, "/api/graph/dossier/" + wallet, analyst, null).path("risk");
            double expected =
                    beforeRisk.path("ruleScore").asDouble() * 0.5
                            + beforeRisk.path("graphScore").asDouble() * 0.3
                            + beforeRisk.path("tagScore").asDouble() * 0.2;
            assertThat(beforeRisk.path("totalScore").asDouble()).isCloseTo(expected, offset(0.011));
            var disposed =
                    ok(
                            HttpMethod.POST,
                            "/api/alerts/" + alertId + "/dispose",
                            analyst,
                            Map.of("status", "FALSE_POSITIVE", "comment", "人工确认是正常周转"));
            assertThat(disposed.path("status").asText()).isEqualTo("FALSE_POSITIVE");
            var afterRisk =
                    ok(HttpMethod.GET, "/api/graph/dossier/" + wallet, analyst, null).path("risk");
            assertThat(afterRisk.path("totalScore").asDouble())
                    .isLessThan(beforeRisk.path("totalScore").asDouble());
            var evaluation =
                    nodes(ok(HttpMethod.GET, "/api/rules/evaluation", risk, null)).stream()
                            .filter(item -> item.path("ruleId").asLong() == ruleId)
                            .findFirst()
                            .orElseThrow();
            assertThat(evaluation.path("falsePositiveRate").asDouble()).isEqualTo(1.0);
            assertThat(evaluation.path("verifiedCount").asInt()).isEqualTo(1);
            assertThat(evaluation.path("accuracyRate").asDouble()).isZero();
            assertThat(
                            ok(
                                            HttpMethod.GET,
                                            "/api/rules/tasks/" + task.path("id").asLong(),
                                            risk,
                                            null)
                                    .path("falsePositiveRate")
                                    .asDouble())
                    .isEqualTo(1.0);

            var threshold =
                    ok(
                            HttpMethod.POST,
                            "/api/rules/" + ruleId + "/simulate-threshold",
                            risk,
                            Map.of(
                                    "windowStart",
                                    cycleStart.toString(),
                                    "windowEnd",
                                    cycleEnd.toString(),
                                    "paramsJson",
                                    Map.of("minReturnRatio", 1)));
            assertThat(threshold.path("before").path("hitCount").asInt()).isPositive();
            assertThat(threshold.path("before").path("falsePositiveRate").asDouble())
                    .isEqualTo(1.0);
            assertThat(threshold.path("after").path("hitCount").asInt()).isZero();
            assertThat(threshold.path("after").path("falsePositiveRate").isNull()).isTrue();
            long peelRule =
                    records.stream()
                            .filter(
                                    item ->
                                            item.path("typology")
                                                    .asText()
                                                    .equals("PEEL_CHAIN_RELAY"))
                            .findFirst()
                            .orElseThrow()
                            .path("ruleId")
                            .asLong();
            var longerPeel =
                    ok(
                            HttpMethod.POST,
                            "/api/rules/" + peelRule + "/simulate-threshold",
                            risk,
                            Map.of(
                                    "windowStart",
                                    from.toString(),
                                    "windowEnd",
                                    until.toString(),
                                    "paramsJson",
                                    Map.of("minHops", 5, "maxHops", 6)));
            assertThat(longerPeel.path("after").path("hitCount").asInt()).isPositive();
            var other =
                    records.stream()
                            .filter(item -> item.path("id").asLong() != alertId)
                            .findFirst()
                            .orElseThrow();
            long otherId = other.path("id").asLong();
            var review =
                    ok(
                            HttpMethod.POST,
                            "/api/alerts/" + otherId + "/review",
                            risk,
                            Map.of("status", "ESCALATED", "comment", "重大线索移交", "assigneeId", 2));
            assertThat(review.path("status").asText()).isEqualTo("ESCALATED");
            assertThat(review.path("assigneeId").asInt()).isEqualTo(2);
            assertThat(
                            ok(
                                            HttpMethod.GET,
                                            "/api/alerts?status=FALSE_POSITIVE&ruleId=" + ruleId,
                                            analyst,
                                            null)
                                    .path("total")
                                    .asInt())
                    .isEqualTo(1);
            assertThat(download("/api/alerts/export?status=FALSE_POSITIVE", analyst))
                    .contains("alertNo", "FALSE_POSITIVE");
            expect(HttpMethod.POST, "/api/alerts/test-push", analyst, null, HttpStatus.FORBIDDEN);

            var linked =
                    ok(
                            HttpMethod.POST,
                            "/api/cases",
                            risk,
                            Map.of(
                                    "title",
                                    "Wave 2 案件",
                                    "alertIds",
                                    List.of(alertId, otherId, otherId),
                                    "summary",
                                    "验证归并",
                                    "graphSnapshotJson",
                                    Map.of(
                                            "nodes",
                                            List.of(Map.of("id", wallet)),
                                            "edges",
                                            List.of())));
            long caseId = linked.path("id").asLong();
            assertThat(linked.path("involvedAmount").asDouble()).isPositive();
            assertThat(linked.path("alertIds").size()).isEqualTo(2);
            assertThat(linked.path("graphSnapshotJson").path("nodes").get(0).path("id").asText())
                    .isEqualTo(wallet);
            assertThat(
                            ok(
                                            HttpMethod.PUT,
                                            "/api/cases/" + caseId,
                                            risk,
                                            Map.of("status", "INVESTIGATING", "summary", "追踪中"))
                                    .path("status")
                                    .asText())
                    .isEqualTo("INVESTIGATING");
            assertThat(
                            ok(HttpMethod.GET, "/api/cases?status=INVESTIGATING", risk, null)
                                    .path("total")
                                    .asInt())
                    .isPositive();
            var radar = ok(HttpMethod.GET, "/api/analytics/radar", analyst, null);
            assertThat(radar.path("trackedTotalAmount").asDouble()).isPositive();
            assertThat(radar.path("typologyDistribution").size()).isEqualTo(9);
            assertThat(radar.path("recentAlerts").size()).isBetween(1, 10);
            var reports = ok(HttpMethod.GET, "/api/analytics/reports?granularity=WEEK", risk, null);
            assertThat(reports.path("dispositionFunnel").path("total").asLong()).isEqualTo(total);
            assertThat(reports.path("ruleRanking").size()).isEqualTo(9);
            assertThat(reports.path("communityRisk").isEmpty()).isFalse();
            assertThat(download("/api/analytics/reports/export?format=CSV", analyst))
                    .contains("section,key,metric,value");
            assertThat(download("/api/analytics/reports/export?format=MD", risk))
                    .contains("Prism AML", "| community |");

            verifyImmediateRbac();
            var before = ok(HttpMethod.GET, "/api/graph/stats", system, null);
            var backup = ok(HttpMethod.POST, "/api/system/backup", system, null);
            String backupId = backup.path("backupId").asText();
            assertThat(Files.isRegularFile(BACKUP_DIRECTORY.resolve(backupId + ".json"))).isTrue();
            assertThat(
                            nodes(ok(HttpMethod.GET, "/api/system/backups", system, null)).stream()
                                    .anyMatch(
                                            value ->
                                                    backupId.equals(
                                                            value.path("backupId").asText())))
                    .isTrue();
            ok(
                    HttpMethod.PUT,
                    "/api/system/configs",
                    system,
                    Map.of("configKey", "wave2.afterBackup", "configValue", true));
            ok(
                    HttpMethod.POST,
                    "/api/etl/simulate",
                    system,
                    Map.of("noiseTxCount", 0, "typologies", List.of("CROSS_CHAIN_HOPPING")));
            var moved = ok(HttpMethod.GET, "/api/graph/stats", system, null);
            assertThat(moved.path("transferCount").asInt())
                    .isGreaterThan(before.path("transferCount").asInt());
            var restored = ok(HttpMethod.POST, "/api/system/restore/" + backupId, system, null);
            assertThat(restored.path("verified").asBoolean()).isTrue();
            assertThat(restored.path("tableCount").asInt()).isEqualTo(14);
            expect(HttpMethod.GET, "/api/auth/me", system, null, HttpStatus.UNAUTHORIZED);
            system = login("sys_admin", "SysAdmin@Prism2026");
            risk = login("risk_admin", "RiskAdmin@Prism2026");
            assertThat(ok(HttpMethod.GET, "/api/graph/stats", system, null)).isEqualTo(before);
            assertThat(
                            ok(HttpMethod.GET, "/api/cases/" + caseId, risk, null)
                                    .path("summary")
                                    .asText())
                    .isEqualTo("追踪中");
            assertThat(
                            nodes(ok(HttpMethod.GET, "/api/system/configs", system, null)).stream()
                                    .noneMatch(
                                            config ->
                                                    "wave2.afterBackup"
                                                            .equals(
                                                                    config.path("configKey")
                                                                            .asText())))
                    .isTrue();
            assertThat(BACKUP_DIRECTORY.resolve(".restore.pending")).doesNotExist();
        } finally {
            if (subscription.isConnected()) {
                subscription.disconnect();
            }
            client.stop();
        }
    }

    @Test
    void ruleTagAndUserManagementEnforcePermissionsAndInvalidateTokens() {
        var body =
                Map.of(
                        "ruleCode",
                        "WAVE2_CUSTOM",
                        "ruleName",
                        "Wave2 自定义规则",
                        "typology",
                        "FAN_OUT_SPRAY",
                        "paramsJson",
                        Map.of("minRecipients", 10, "minTotalAmount", 1234),
                        "weight",
                        0.8,
                        "priority",
                        100);
        long id = ok(HttpMethod.POST, "/api/rules", risk, body).path("id").asLong();
        assertThat(
                        ok(HttpMethod.GET, "/api/rules?q=WAVE2_CUSTOM", risk, null)
                                .path("total")
                                .asInt())
                .isEqualTo(1);
        var changed =
                ok(
                        HttpMethod.PUT,
                        "/api/rules/" + id,
                        risk,
                        Map.of("ruleName", "Wave2 修改", "paramsJson", Map.of("minRecipients", 12)));
        assertThat(changed.path("paramsJson").path("minRecipients").asInt()).isEqualTo(12);
        assertThat(
                        ok(
                                        HttpMethod.PATCH,
                                        "/api/rules/" + id + "/toggle",
                                        risk,
                                        Map.of("enabled", false))
                                .path("enabled")
                                .asBoolean())
                .isFalse();
        ok(HttpMethod.DELETE, "/api/rules/" + id, risk, null);
        expect(HttpMethod.POST, "/api/rules", analyst, body, HttpStatus.FORBIDDEN);

        var label =
                Map.of(
                        "tagCode",
                        "WAVE2_TAG",
                        "tagName",
                        "Wave2 标签",
                        "targetType",
                        "BOTH",
                        "riskLevel",
                        "MEDIUM",
                        "riskWeight",
                        0.65);
        long tag = ok(HttpMethod.POST, "/api/rules/tags", risk, label).path("id").asLong();
        assertThat(
                        ok(
                                        HttpMethod.PUT,
                                        "/api/rules/tags/" + tag,
                                        risk,
                                        Map.of(
                                                "tagName",
                                                "Wave2 标签更新",
                                                "targetType",
                                                "TRANSACTION",
                                                "riskLevel",
                                                "LOW",
                                                "riskWeight",
                                                0.3,
                                                "enabled",
                                                false))
                                .path("enabled")
                                .asBoolean())
                .isFalse();
        assertThat(
                        nodes(
                                ok(
                                        HttpMethod.GET,
                                        "/api/rules/tags?targetType=TRANSACTION&enabled=false",
                                        risk,
                                        null)))
                .anyMatch(item -> item.path("id").asLong() == tag);
        ok(HttpMethod.DELETE, "/api/rules/tags/" + tag, risk, null);

        long user =
                ok(
                                HttpMethod.POST,
                                "/api/system/users",
                                system,
                                Map.of(
                                        "username",
                                        "wave2_demo",
                                        "displayName",
                                        "Wave2 测试用户",
                                        "password",
                                        "Wave2-Temp-Pass",
                                        "roleIds",
                                        List.of(1)))
                        .path("id")
                        .asLong();
        assertThat(
                        ok(HttpMethod.GET, "/api/system/users?q=wave2_demo", system, null)
                                .path("total")
                                .asInt())
                .isEqualTo(1);
        var edited =
                ok(
                        HttpMethod.PUT,
                        "/api/system/users/" + user,
                        system,
                        Map.of("displayName", "修改用户", "roleIds", List.of(1, 2)));
        assertThat(edited.path("roleIds").size()).isEqualTo(2);
        String old = login("wave2_demo", "Wave2-Temp-Pass");
        long version =
                ok(
                                HttpMethod.PATCH,
                                "/api/system/users/" + user + "/status",
                                system,
                                Map.of("locked", true))
                        .path("tokenVersion")
                        .asLong();
        assertThat(version).isPositive();
        expect(HttpMethod.GET, "/api/auth/me", old, null, HttpStatus.UNAUTHORIZED);
        assertThat(
                        ok(
                                        HttpMethod.PATCH,
                                        "/api/system/users/" + user + "/status",
                                        system,
                                        Map.of("locked", false))
                                .path("tokenVersion")
                                .asLong())
                .isGreaterThan(version);
        expect(HttpMethod.GET, "/api/auth/me", old, null, HttpStatus.UNAUTHORIZED);
        ok(
                HttpMethod.POST,
                "/api/system/users/" + user + "/reset-password",
                system,
                Map.of("newPassword", "Wave2-Reset-Pass"));
        expect(
                HttpMethod.POST,
                "/api/auth/login",
                null,
                Map.of("username", "wave2_demo", "password", "Wave2-Temp-Pass"),
                HttpStatus.UNAUTHORIZED);
        assertThat(login("wave2_demo", "Wave2-Reset-Pass")).isNotBlank();

        expect(
                HttpMethod.PUT,
                "/api/system/configs",
                system,
                Map.of(
                        "configKey",
                        "risk.weights",
                        "configValue",
                        Map.of("ruleWeight", 0.5, "graphWeight", 0.4, "tagWeight", 0.3)),
                HttpStatus.BAD_REQUEST);
        ok(
                HttpMethod.PUT,
                "/api/system/configs",
                system,
                Map.of(
                        "configKey",
                        "risk.weights",
                        "configValue",
                        Map.of("ruleWeight", 0.5, "graphWeight", 0.3, "tagWeight", 0.2)));
        assertThat(nodes(ok(HttpMethod.GET, "/api/system/configs", system, null)))
                .anyMatch(item -> item.path("configKey").asText().equals("risk.weights"));
    }

    private void verifyImmediateRbac() {
        var role =
                nodes(ok(HttpMethod.GET, "/api/system/roles", system, null)).stream()
                        .filter(item -> item.path("code").asText().equals("ANALYST"))
                        .findFirst()
                        .orElseThrow();
        long permission =
                nodes(ok(HttpMethod.GET, "/api/system/permissions", system, null)).stream()
                        .filter(item -> item.path("code").asText().equals("graph:view"))
                        .findFirst()
                        .orElseThrow()
                        .path("id")
                        .asLong();
        var original = nodes(role.path("permissionIds")).stream().map(JsonNode::asLong).toList();
        String path = "/api/system/roles/" + role.path("id").asLong() + "/permissions";
        try {
            ok(
                    HttpMethod.PUT,
                    path,
                    system,
                    Map.of(
                            "permissionIds",
                            original.stream().filter(value -> value != permission).toList()));
            expect(HttpMethod.GET, "/api/graph/stats", analyst, null, HttpStatus.FORBIDDEN);
        } finally {
            ok(HttpMethod.PUT, path, system, Map.of("permissionIds", original));
        }
        ok(HttpMethod.GET, "/api/graph/stats", analyst, null);
    }

    private void awaitTestPush(LinkedBlockingQueue<JsonNode> messages) throws InterruptedException {
        for (int attempt = 0; attempt < 5; attempt++) {
            ok(HttpMethod.POST, "/api/alerts/test-push", system, null);
            var message = messages.poll(1, TimeUnit.SECONDS);
            if (message != null && message.path("evidenceJson").path("test").asBoolean()) {
                messages.clear();
                return;
            }
        }
        throw new AssertionError("STOMP 订阅未收到测试推送");
    }

    private void verifySockJs(
            WebSocketHttpHeaders handshake,
            StompHeaders headers,
            MappingJackson2MessageConverter converter)
            throws Exception {
        var sockJs =
                new SockJsClient(
                        List.of(
                                new WebSocketTransport(new StandardWebSocketClient()),
                                new RestTemplateXhrTransport()));
        var client = new WebSocketStompClient(sockJs);
        client.setMessageConverter(converter);
        client.start();
        try {
            var messages = new LinkedBlockingQueue<JsonNode>();
            var session =
                    client.connectAsync(
                                    "http://127.0.0.1:" + port + "/ws",
                                    handshake,
                                    headers,
                                    new StompSessionHandlerAdapter() {})
                            .get(15, TimeUnit.SECONDS);
            try {
                subscribe(session, messages);
                awaitTestPush(messages);
            } finally {
                session.disconnect();
            }
        } finally {
            client.stop();
        }
    }

    private void subscribe(StompSession session, LinkedBlockingQueue<JsonNode> messages) {
        session.subscribe(
                "/topic/alerts",
                new StompFrameHandler() {
                    @Override
                    public Type getPayloadType(StompHeaders headers) {
                        return JsonNode.class;
                    }

                    @Override
                    public void handleFrame(StompHeaders headers, Object payload) {
                        messages.offer((JsonNode) payload);
                    }
                });
    }

    private JsonNode runTask(String name, String type, Instant from, Instant until, boolean async)
            throws InterruptedException {
        var result =
                ok(
                        HttpMethod.POST,
                        "/api/rules/tasks",
                        risk,
                        Map.of(
                                "taskName",
                                name,
                                "taskType",
                                type,
                                "windowStart",
                                from.toString(),
                                "windowEnd",
                                until.toString(),
                                "async",
                                async));
        long id = result.path("id").asLong();
        for (int count = 0;
                count < 120
                        && (result.path("status").asText().equals("PENDING")
                                || result.path("status").asText().equals("RUNNING"));
                count++) {
            Thread.sleep(250);
            result = ok(HttpMethod.GET, "/api/rules/tasks/" + id, risk, null);
        }
        assertThat(result.path("status").asText()).as(result.toString()).isEqualTo("SUCCEEDED");
        return result;
    }

    private String login(String username, String password) {
        return ok(
                        HttpMethod.POST,
                        "/api/auth/login",
                        null,
                        Map.of("username", username, "password", password))
                .path("accessToken")
                .asText();
    }

    private JsonNode ok(HttpMethod method, String url, String token, Object payload) {
        return expect(method, url, token, payload, HttpStatus.OK);
    }

    private JsonNode expect(
            HttpMethod method, String url, String token, Object payload, HttpStatus expected) {
        var headers = new HttpHeaders();
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (payload != null) {
            headers.setContentType(MediaType.APPLICATION_JSON);
        }
        var response =
                http.exchange(url, method, new HttpEntity<>(payload, headers), JsonNode.class);
        assertThat(response.getStatusCode())
                .as(method + " " + url + " " + response.getBody())
                .isEqualTo(expected);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().path("code").asInt(-1))
                .isEqualTo(expected == HttpStatus.OK ? 0 : expected.value());
        return response.getBody().path("data");
    }

    private String download(String url, String token) {
        var headers = new HttpHeaders();
        headers.setBearerAuth(token);
        var result = http.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), String.class);
        assertThat(result.getStatusCode()).as(url).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION))
                .contains("attachment");
        return result.getBody();
    }

    private List<JsonNode> nodes(JsonNode array) {
        return StreamSupport.stream(array.spliterator(), false).toList();
    }

    @AfterAll
    static void cleanup() throws IOException {
        try (var files = Files.walk(BACKUP_DIRECTORY)) {
            for (var file : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(file);
            }
        }
    }

    private static Path temporaryDirectory() {
        try {
            return Files.createTempDirectory("prism-wave2-backups-");
        } catch (IOException error) {
            throw new IllegalStateException(error);
        }
    }

    private static Path infrastructure(String relative) {
        Path backend = Path.of("..", "docker-env", relative);
        return (Files.isRegularFile(backend) ? backend : Path.of("docker-env", relative))
                .toAbsolutePath()
                .normalize();
    }
}
