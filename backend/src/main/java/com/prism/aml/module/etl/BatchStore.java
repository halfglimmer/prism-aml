package com.prism.aml.module.etl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.aml.common.PageResult;
import com.prism.aml.module.etl.LedgerData.RejectedRow;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public class BatchStore {

    private static final String FIELDS = """
            SELECT batch_no, file_name, source_type, status, total_count, success_count, duplicate_count,
                   invalid_count, quality_score, %s AS quarantine_json, created_by, created_at, finished_at
            FROM import_batch
            """;
    private static final String DETAIL_FIELDS = FIELDS.formatted("COALESCE(quarantine_json, JSON_ARRAY())");
    private static final TypeReference<List<RejectedRow>> QUARANTINE_TYPE = new TypeReference<>() {};
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RowMapper<Batch> mapper = (rs, row) -> new Batch(rs.getString("batch_no"), rs.getString("file_name"),
            rs.getString("source_type"), rs.getString("status"), new Quality(rs.getInt("total_count"),
            rs.getInt("success_count"), rs.getInt("duplicate_count"), rs.getInt("invalid_count"),
            rs.getDouble("quality_score"), decode(rs.getString("quarantine_json"))),
            rs.getObject("created_by", Long.class), rs.getObject("created_at", LocalDateTime.class),
            rs.getObject("finished_at", LocalDateTime.class));

    public BatchStore(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Quality(int totalCount, int successCount, int duplicateCount, int invalidCount,
                          double qualityScore, @JsonInclude(JsonInclude.Include.NON_NULL) List<RejectedRow> quarantine) {
        public double getSuccessRate() {
            return ratio(successCount);
        }

        public double getDuplicateRate() {
            return ratio(duplicateCount);
        }

        private double ratio(int count) {
            return totalCount == 0 ? 0 : (double) count / totalCount;
        }
    }

    public record Batch(String batchId, String fileName, String sourceType, String status, Quality qualityReport,
                        Long createdBy, LocalDateTime createdAt, LocalDateTime finishedAt) {
    }

    public void prepare(String batchId, String fileName, String source, Quality quality, long actor) {
        jdbc.update("""
                INSERT INTO import_batch (batch_no, file_name, source_type, status, total_count, success_count,
                  duplicate_count, invalid_count, quality_score, quarantine_json, created_by)
                VALUES (?, ?, ?, 'RUNNING', ?, ?, ?, ?, ?, ?, ?)
                """, batchId, fileName, source, quality.totalCount(), quality.successCount(), quality.duplicateCount(),
                quality.invalidCount(), quality.qualityScore(), encode(quality.quarantine()), actor);
    }

    public void finish(String batchId, boolean success) {
        jdbc.update("""
                UPDATE import_batch SET status = ?, finished_at = CURRENT_TIMESTAMP(3),
                  success_count = CASE WHEN ? THEN success_count ELSE 0 END
                WHERE batch_no = ? AND status = 'RUNNING'
                """, success ? "SUCCEEDED" : "FAILED", success, batchId);
    }

    public Batch get(String batchId) {
        return jdbc.query(DETAIL_FIELDS + "WHERE batch_no = ?", mapper, batchId).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "导入批次不存在"));
    }

    public List<Batch> unfinished() {
        return jdbc.query(DETAIL_FIELDS + "WHERE status = 'RUNNING' ORDER BY id", mapper);
    }

    public PageResult<Batch> list(int page, int size) {
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM import_batch", Long.class);
        var records = jdbc.query(FIELDS.formatted("NULL")
                + "ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?", mapper, size, PageResult.offset(page, size));
        return new PageResult<>(page, size, total == null ? 0 : total, records);
    }

    private List<RejectedRow> decode(String value) {
        try {
            return value == null ? null : json.readValue(value, QUARANTINE_TYPE);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法读取导入隔离数据", exception);
        }
    }

    private String encode(List<RejectedRow> rows) {
        try {
            return json.writeValueAsString(rows);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("无法写入导入隔离数据", exception);
        }
    }
}
