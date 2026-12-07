package com.prism.aml.module.cases;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.common.PageResult;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.alert.AlertStore;
import com.prism.aml.module.alert.AlertStore.Alert;
import com.prism.aml.module.graph.GraphStore;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class CaseService {
    public enum Status {
        OPEN,
        INVESTIGATING,
        CLOSED
    }

    public record Create(
            @NotBlank @Size(max = 180) String title,
            @NotEmpty @Size(max = 200) List<@NotNull @Positive Long> alertIds,
            JsonNode graphSnapshotJson,
            @Size(max = 10000) String summary) {}

    public record Update(
            @Size(max = 180) String title,
            Status status,
            @Size(max = 10000) String summary,
            JsonNode graphSnapshotJson) {}

    public record Case(
            long id,
            String caseNo,
            String title,
            String typology,
            BigDecimal involvedAmount,
            String leadAddress,
            JsonNode graphSnapshotJson,
            JsonNode alertIds,
            Status status,
            String summary,
            Long createdBy,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {}

    private final JdbcTemplate jdbc;
    private final SqlSupport sql;
    private final GraphStore graph;
    private final AlertStore alerts;
    private final GraphWriteLock lock;
    private final TransactionTemplate transaction;
    private final RowMapper<Case> mapper =
            (r, i) ->
                    new Case(
                            r.getLong("id"),
                            r.getString("case_no"),
                            r.getString("title"),
                            r.getString("typology"),
                            r.getBigDecimal("involved_amount"),
                            r.getString("lead_address"),
                            sql().parse(r.getString("graph_snapshot_json")),
                            sql().parse(r.getString("alert_ids_json")),
                            Status.valueOf(r.getString("status")),
                            r.getString("summary"),
                            r.getObject("created_by", Long.class),
                            r.getObject("created_at", LocalDateTime.class),
                            r.getObject("updated_at", LocalDateTime.class));

    public CaseService(
            JdbcTemplate jdbc,
            SqlSupport sql,
            GraphStore graph,
            AlertStore alerts,
            GraphWriteLock lock,
            @Qualifier("mysqlTransactionManager") PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.sql = sql;
        this.graph = graph;
        this.alerts = alerts;
        this.lock = lock;
        this.transaction = new TransactionTemplate(manager);
    }

    private SqlSupport sql() {
        return sql;
    }

    public Case get(long id) {
        return SqlSupport.require(
                jdbc.query("SELECT * FROM case_info WHERE id=?", mapper, id), "案件");
    }

    public PageResult<Case> list(int page, int size, Status status, String q) {
        var where = new StringBuilder(" FROM case_info WHERE 1=1");
        var args = new ArrayList<Object>();
        if (status != null) {
            where.append(" AND status=?");
            args.add(status.name());
        }
        if (q != null && !q.isBlank()) {
            where.append(" AND (LOCATE(?,title)>0 OR LOCATE(?,CONVERT(case_no USING utf8mb4))=1)");
            args.add(q.strip());
            args.add(q.strip());
        }
        long count = jdbc.queryForObject("SELECT COUNT(*)" + where, Long.class, args.toArray());
        args.add(size);
        args.add(PageResult.offset(page, size));
        return new PageResult<>(
                page,
                size,
                count,
                jdbc.query(
                        "SELECT *" + where + " ORDER BY updated_at DESC,id DESC LIMIT ? OFFSET ?",
                        mapper,
                        args.toArray()));
    }

    public Case create(Create input, long actor) {
        sql.object(input.graphSnapshotJson(), "graphSnapshotJson");
        return lock.execute(
                () ->
                        transaction.execute(
                                status -> {
                                    var ids = input.alertIds().stream().distinct().toList();
                                    var source = ids.stream().map(alerts::get).toList();
                                    var byWallet =
                                            source.stream()
                                                    .collect(
                                                            Collectors.groupingBy(
                                                                    Alert::walletAddress));
                                    String lead =
                                            byWallet.entrySet().stream()
                                                    .max(
                                                            Comparator
                                                                    .<Map.Entry<
                                                                                    String,
                                                                                    List<Alert>>>
                                                                            comparingInt(
                                                                                    e ->
                                                                                            e.getValue()
                                                                                                    .size())
                                                                    .thenComparingDouble(
                                                                            e ->
                                                                                    e
                                                                                            .getValue()
                                                                                            .stream()
                                                                                            .mapToDouble(
                                                                                                    Alert
                                                                                                            ::riskScore)
                                                                                            .max()
                                                                                            .orElse(
                                                                                                    0))
                                                                    .thenComparing(
                                                                            Map.Entry::getKey))
                                                    .orElseThrow()
                                                    .getKey();
                                    String typology =
                                            source.stream()
                                                    .filter(
                                                            alert ->
                                                                    lead.equals(
                                                                            alert.walletAddress()))
                                                    .max(
                                                            Comparator.comparingDouble(
                                                                            Alert::riskScore)
                                                                    .thenComparingLong(Alert::id))
                                                    .orElseThrow()
                                                    .typology();
                                    BigDecimal amount = caseAmount(source);
                                    String number =
                                            "C-" + UUID.randomUUID().toString().replace("-", "");
                                    return get(
                                            sql.insert(
                                                    """
                    INSERT INTO case_info(case_no,title,typology,involved_amount,lead_address,graph_snapshot_json,
                        alert_ids_json,summary,created_by) VALUES(?,?,?,?,?,?,?,?,?)
                    """,
                                                    number,
                                                    input.title().strip(),
                                                    typology,
                                                    amount,
                                                    lead,
                                                    sql.json(input.graphSnapshotJson()),
                                                    sql.json(ids),
                                                    input.summary(),
                                                    actor));
                                }));
    }

    public Case update(long id, Update input) {
        sql.object(input.graphSnapshotJson(), "graphSnapshotJson");
        if (input.title() != null && input.title().isBlank()) {
            throw SqlSupport.bad("案件标题不可为空");
        }
        return lock.execute(
                () ->
                        transaction.execute(
                                status -> {
                                    var current = get(id);
                                    jdbc.update(
                                            """
                    UPDATE case_info SET title=COALESCE(?,title),status=COALESCE(?,status),summary=COALESCE(?,summary),
                       graph_snapshot_json=COALESCE(?,graph_snapshot_json) WHERE id=?
                    """,
                                            input.title() == null ? null : input.title().strip(),
                                            input.status() == null ? null : input.status().name(),
                                            input.summary(),
                                            sql.json(input.graphSnapshotJson()),
                                            current.id());
                                    return get(id);
                                }));
    }

    private BigDecimal caseAmount(List<Alert> source) {
        var hashes = new LinkedHashSet<String>();
        for (Alert alert : source) {
            alert.evidenceJson()
                    .path("txHashes")
                    .forEach(
                            value -> {
                                if (value.isTextual()) {
                                    hashes.add(value.asText());
                                }
                            });
            if (alert.txHash() != null) {
                hashes.add(alert.txHash());
            }
        }
        var ordered = List.copyOf(hashes);
        BigDecimal amount =
                graph.read(
                        tx -> {
                            BigDecimal total = BigDecimal.ZERO;
                            for (int i = 0; i < ordered.size(); i += 1000) {
                                for (var record :
                                        tx.run(
                                                        """
                        UNWIND $hashes AS hash MATCH ()-[r:TRANSFER {txHash:hash}]->() RETURN r.amount AS amount
                        """,
                                                        Map.of(
                                                                "hashes",
                                                                ordered.subList(
                                                                        i,
                                                                        Math.min(
                                                                                i + 1000,
                                                                                ordered.size()))))
                                                .list()) {
                                    total =
                                            total.add(
                                                    BigDecimal.valueOf(
                                                            record.get("amount").asDouble()));
                                }
                            }
                            return total;
                        });
        amount = amount.setScale(18, RoundingMode.HALF_UP);
        if (amount.precision() > 38) {
            throw SqlSupport.bad("涉案金额超出可存储范围");
        }
        return amount;
    }
}
