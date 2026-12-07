package com.prism.aml.module.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.etl.EtlService;
import com.prism.aml.module.graph.GraphProjectionUnit;
import com.prism.aml.module.graph.GraphStore;
import com.prism.aml.module.graph.GraphTagProjection;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class BackupService {
    private static final Logger LOGGER = LoggerFactory.getLogger(BackupService.class);
    private static final String TOKEN = "internal.restoreToken";
    private static final List<String> TABLES =
            List.of(
                    "sys_user",
                    "sys_role",
                    "sys_permission",
                    "sys_user_role",
                    "sys_role_permission",
                    "risk_rule",
                    "detection_task",
                    "alert_record",
                    "case_info",
                    "tag_dict",
                    "address_annotation",
                    "import_batch",
                    "sys_audit_log",
                    "sys_config");

    public record Info(UUID backupId, Instant createdAt, long sizeBytes) {}

    public record Restored(
            UUID backupId,
            int tableCount,
            int walletCount,
            int relationshipCount,
            boolean verified) {}

    public record Snapshot(
            int version,
            UUID id,
            Instant createdAt,
            Map<String, List<Map<String, String>>> mysql,
            GraphSnapshot graph) {}

    public record GraphSnapshot(
            List<Map<String, Object>> wallets, List<Relationship> relationships) {}

    public record Relationship(
            String type, String from, String to, Map<String, Object> properties) {}

    public record Journal(UUID operationId, GraphSnapshot previous) {}

    private final JdbcTemplate jdbc;
    private final GraphStore graph;
    private final GraphWriteLock lock;
    private final GraphProjectionUnit projection;
    private final GraphTagProjection tags;
    private final EtlService etl;
    private final ObjectMapper json;
    private final TransactionTemplate write;
    private final TransactionTemplate read;
    private final Path directory;

    public BackupService(
            JdbcTemplate jdbc,
            GraphStore graph,
            GraphWriteLock lock,
            GraphProjectionUnit projection,
            GraphTagProjection tags,
            EtlService etl,
            ObjectMapper json,
            @Qualifier("mysqlTransactionManager") PlatformTransactionManager manager,
            @Value("${prism.operations.backup-dir:.prism-backups}") String directory) {
        this.jdbc = jdbc;
        this.graph = graph;
        this.lock = lock;
        this.projection = projection;
        this.tags = tags;
        this.etl = etl;
        this.json = json;
        this.directory = Path.of(directory).toAbsolutePath().normalize();
        write = new TransactionTemplate(manager);
        read = new TransactionTemplate(manager);
        read.setReadOnly(true);
        read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
    }

    public Info backup() {
        return lock.execute(
                () -> {
                    recoverUnderLock();
                    etl.recoverPendingUnderLock();
                    projection.recoverUnderLock();
                    tags.recoverDirtyUnderLock();
                    Map<String, List<Map<String, String>>> rows =
                            read.execute(transaction -> captureSql());
                    UUID id = UUID.randomUUID();
                    var snapshot = new Snapshot(1, id, Instant.now(), rows, captureGraph());
                    Path target = path(id);
                    save(target, snapshot);
                    return info(target, id);
                });
    }

    public List<Info> list() {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (var files = Files.list(directory)) {
            return files.filter(f -> Files.isRegularFile(f, LinkOption.NOFOLLOW_LINKS))
                    .filter(
                            f ->
                                    f.getFileName()
                                            .toString()
                                            .matches(
                                                    "[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.json"))
                    .map(
                            file ->
                                    info(
                                            file,
                                            UUID.fromString(
                                                    file.getFileName()
                                                            .toString()
                                                            .substring(0, 36))))
                    .sorted(Comparator.comparing(Info::createdAt).reversed())
                    .toList();
        } catch (IOException error) {
            throw new IllegalStateException("无法读取备份清单", error);
        }
    }

    public Restored restore(UUID id) {
        return lock.execute(
                () -> {
                    recoverUnderLock();
                    Path file = path(id);
                    if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        throw SqlSupport.missing("备份");
                    }
                    Snapshot snapshot = load(file, Snapshot.class);
                    if (snapshot.version() != 1
                            || !id.equals(snapshot.id())
                            || snapshot.mysql() == null
                            || snapshot.graph() == null
                            || !snapshot.mysql().keySet().equals(Set.copyOf(TABLES))) {
                        throw SqlSupport.bad("备份结构或版本无效");
                    }
                    UUID operation = UUID.randomUUID();
                    save(journal(), new Journal(operation, captureGraph()));
                    try {
                        write.executeWithoutResult(
                                status -> {
                                    replaceSql(snapshot.mysql());
                                    replaceGraph(snapshot.graph());
                                    jdbc.update(
                                            "INSERT INTO sys_config(config_key,config_value) VALUES(?,JSON_QUOTE(?))",
                                            TOKEN,
                                            operation.toString());
                                });
                    } catch (RuntimeException failure) {
                        try {
                            recoverUnderLock();
                        } catch (RuntimeException repair) {
                            failure.addSuppressed(repair);
                        }
                        throw failure;
                    }
                    try {
                        recoverUnderLock();
                    } catch (RuntimeException cleanup) {
                        LOGGER.warn("恢复已提交，恢复凭证将于下次维护时清理", cleanup);
                    }
                    return new Restored(
                            id,
                            TABLES.size(),
                            snapshot.graph().wallets().size(),
                            snapshot.graph().relationships().size(),
                            true);
                });
    }

    @EventListener(ApplicationReadyEvent.class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void recoveryAtStartup() {
        if (!Files.isRegularFile(journal(), LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            lock.execute(
                    () -> {
                        recoverUnderLock();
                        return null;
                    });
        } catch (RuntimeException failure) {
            LOGGER.error("未完成的快照恢复将在下次备份或恢复时重试", failure);
        }
    }

    private void recoverUnderLock() {
        if (!Files.isRegularFile(journal(), LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        Journal pending = load(journal(), Journal.class);
        boolean committed =
                Boolean.TRUE.equals(
                        jdbc.queryForObject(
                                """
                SELECT EXISTS(SELECT 1 FROM sys_config WHERE config_key=? AND JSON_UNQUOTE(config_value)=?)
                """,
                                Boolean.class,
                                TOKEN,
                                pending.operationId().toString()));
        if (!committed) {
            replaceGraph(pending.previous());
        }
        try {
            Files.delete(journal());
        } catch (IOException error) {
            throw new IllegalStateException("无法清理恢复凭证", error);
        }
    }

    private Map<String, List<Map<String, String>>> captureSql() {
        var result = new LinkedHashMap<String, List<Map<String, String>>>();
        for (String table : TABLES) {
            List<String> columns = columns(table);
            String where =
                    table.equals("sys_config") ? " WHERE config_key NOT LIKE 'internal.%'" : "";
            result.put(
                    table,
                    jdbc.query(
                            "SELECT "
                                    + String.join(
                                            ",", columns.stream().map(this::identifier).toList())
                                    + " FROM "
                                    + identifier(table)
                                    + where,
                            (row, index) -> {
                                var values = new LinkedHashMap<String, String>();
                                for (String column : columns) {
                                    values.put(column, row.getString(column));
                                }
                                return values;
                            }));
        }
        return result;
    }

    private List<String> columns(String table) {
        return jdbc.queryForList(
                """
                SELECT column_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=?
                  AND COALESCE(generation_expression,'')='' ORDER BY ordinal_position
                """,
                String.class,
                table);
    }

    private void replaceSql(Map<String, List<Map<String, String>>> data) {
        Map<Long, Long> versions = new LinkedHashMap<>();
        jdbc.query(
                "SELECT id,token_version FROM sys_user",
                row -> {
                    versions.put(row.getLong(1), row.getLong(2));
                });
        List<String> reverse = new ArrayList<>(TABLES);
        Collections.reverse(reverse);
        for (String table : reverse) {
            if (table.equals("sys_permission")) {
                var current =
                        jdbc.query(
                                "SELECT id,parent_id FROM sys_permission",
                                (row, i) -> {
                                    Map<String, String> values = new LinkedHashMap<>();
                                    values.put("id", row.getString("id"));
                                    values.put("parent_id", row.getString("parent_id"));
                                    return values;
                                });
                var ordered = orderedPermissions(current);
                Collections.reverse(ordered);
                for (var permission : ordered) {
                    jdbc.update("DELETE FROM sys_permission WHERE id=?", permission.get("id"));
                }
            } else {
                jdbc.update("DELETE FROM " + identifier(table));
            }
        }
        for (String table : TABLES) {
            var rows =
                    table.equals("sys_permission")
                            ? orderedPermissions(data.get(table))
                            : data.get(table);
            var columns = columns(table);
            String fields = String.join(",", columns.stream().map(this::identifier).toList());
            String values = String.join(",", Collections.nCopies(columns.size(), "?"));
            var parameters = new ArrayList<Object[]>();
            for (var row : rows) {
                if (!row.keySet().equals(Set.copyOf(columns))) {
                    throw SqlSupport.bad("备份表字段与当前数据库不一致");
                }
                if (table.equals("sys_user")) {
                    row = new LinkedHashMap<>(row);
                    long user = Long.parseLong(row.get("id"));
                    long max =
                            Math.max(
                                    Long.parseLong(row.get("token_version")),
                                    versions.getOrDefault(user, 0L));
                    row.put("token_version", Long.toString(Math.addExact(max, 1)));
                }
                Map<String, String> valuesForRow = row;
                parameters.add(columns.stream().map(valuesForRow::get).toArray());
            }
            if (!parameters.isEmpty()) {
                jdbc.batchUpdate(
                        "INSERT INTO "
                                + identifier(table)
                                + " ("
                                + fields
                                + ") VALUES ("
                                + values
                                + ")",
                        parameters);
            }
            long count =
                    jdbc.queryForObject("SELECT COUNT(*) FROM " + identifier(table), Long.class);
            if (count != rows.size()) {
                throw new IllegalStateException("恢复后的 MySQL 记录数不匹配");
            }
        }
    }

    private List<Map<String, String>> orderedPermissions(List<Map<String, String>> rows) {
        var result = new ArrayList<Map<String, String>>();
        var pending = new ArrayList<>(rows);
        var inserted = new HashSet<String>();
        while (!pending.isEmpty()) {
            int before = pending.size();
            pending.removeIf(
                    row -> {
                        String parent = row.get("parent_id");
                        if (parent == null || inserted.contains(parent)) {
                            inserted.add(row.get("id"));
                            result.add(row);
                            return true;
                        }
                        return false;
                    });
            if (pending.size() == before) {
                throw SqlSupport.bad("权限树包含断裂父节点或环");
            }
        }
        return result;
    }

    private GraphSnapshot captureGraph() {
        return graph.read(
                tx -> {
                    var wallets =
                            tx.run("MATCH (w:Wallet) RETURN properties(w) AS props LIMIT 100001")
                                    .list(row -> row.get("props").asMap());
                    var edges =
                            tx.run(
                                            """
                    MATCH (a:Wallet)-[r:TRANSFER|BRIDGE_LINK]->(b:Wallet)
                    RETURN type(r) AS type,a.address AS from,b.address AS to,properties(r) AS props LIMIT 500001
                    """)
                                    .list(
                                            row ->
                                                    new Relationship(
                                                            row.get("type").asString(),
                                                            row.get("from").asString(),
                                                            row.get("to").asString(),
                                                            row.get("props").asMap()));
                    if (wallets.size() > 100000 || edges.size() > 500000) {
                        throw SqlSupport.bad("快照超过 100000 个钱包或 500000 条关系");
                    }
                    return new GraphSnapshot(wallets, edges);
                });
    }

    private void replaceGraph(GraphSnapshot snapshot) {
        graph.write(
                tx -> {
                    tx.run("MATCH (:Wallet)-[r:TRANSFER|BRIDGE_LINK]->(:Wallet) DELETE r")
                            .consume();
                    tx.run("MATCH (w:Wallet) DELETE w").consume();
                    var wallets = snapshot.wallets();
                    for (int offset = 0; offset < wallets.size(); offset += 500) {
                        tx.run(
                                        """
                        UNWIND $rows AS row MERGE (w:Wallet {address:row.address}) SET w=row
                        """,
                                        Map.of(
                                                "rows",
                                                wallets.subList(
                                                        offset,
                                                        Math.min(offset + 500, wallets.size()))))
                                .consume();
                    }
                    Set<String> types = Set.of("TRANSFER", "BRIDGE_LINK");
                    if (snapshot.relationships().stream()
                            .anyMatch(edge -> !types.contains(edge.type()))) {
                        throw SqlSupport.bad("快照包含未知关系类型");
                    }
                    for (String type : types) {
                        String key = type.equals("TRANSFER") ? "txHash" : "bridgeId";
                        var rows =
                                snapshot.relationships().stream()
                                        .filter(edge -> edge.type().equals(type))
                                        .map(
                                                edge ->
                                                        Map.of(
                                                                "from",
                                                                edge.from(),
                                                                "to",
                                                                edge.to(),
                                                                "properties",
                                                                edge.properties(),
                                                                "identity",
                                                                Objects.requireNonNull(
                                                                        edge.properties()
                                                                                .get(key))))
                                        .toList();
                        for (int offset = 0; offset < rows.size(); offset += 500) {
                            tx.run(
                                            """
                            UNWIND $rows AS row
                            MATCH (a:Wallet {address:row.from}),(b:Wallet {address:row.to})
                            MERGE (a)-[r:%s {%s:row.identity}]->(b) SET r=row.properties
                            """
                                                    .formatted(type, key),
                                            Map.of(
                                                    "rows",
                                                    rows.subList(
                                                            offset,
                                                            Math.min(offset + 500, rows.size()))))
                                    .consume();
                        }
                    }
                    long walletsInDb =
                            tx.run("MATCH (w:Wallet) RETURN count(w) AS n")
                                    .single()
                                    .get("n")
                                    .asLong();
                    long edgesInDb =
                            tx.run(
                                            "MATCH (:Wallet)-[r:TRANSFER|BRIDGE_LINK]->(:Wallet) RETURN count(r) AS n")
                                    .single()
                                    .get("n")
                                    .asLong();
                    if (walletsInDb != wallets.size()
                            || edgesInDb != snapshot.relationships().size()) {
                        throw new IllegalStateException("恢复后的图谱节点或关系数不匹配");
                    }
                    return null;
                });
    }

    private Path path(UUID id) {
        return directory.resolve(id + ".json");
    }

    private Path journal() {
        return directory.resolve(".restore.pending");
    }

    private String identifier(String value) {
        if (!value.matches("[A-Za-z0-9_]+")) {
            throw new IllegalStateException("无效的数据库标识符");
        }
        return "`" + value + "`";
    }

    private void save(Path target, Object value) {
        Path temporary = null;
        try {
            Files.createDirectories(directory);
            temporary = Files.createTempFile(directory, ".prism-", ".tmp");
            json.writeValue(temporary.toFile(), value);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException error) {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException cleanup) {
                    error.addSuppressed(cleanup);
                }
            }
            throw new IllegalStateException("无法原子保存双库快照", error);
        }
    }

    private <T> T load(Path file, Class<T> type) {
        try {
            return json.readValue(file.toFile(), type);
        } catch (IOException error) {
            throw new IllegalStateException("无法读取本地双库快照", error);
        }
    }

    private Info info(Path file, UUID id) {
        try {
            return new Info(
                    id,
                    Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS).toInstant(),
                    Files.size(file));
        } catch (IOException error) {
            throw new IllegalStateException("无法读取备份元数据", error);
        }
    }
}
