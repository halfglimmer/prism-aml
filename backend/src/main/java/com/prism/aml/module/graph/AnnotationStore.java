package com.prism.aml.module.graph;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class AnnotationStore {

    private static final String FIELDS = """
            SELECT a.id, a.target_type, a.target_value, a.note, a.risk_weight, a.updated_at,
                   t.tag_code, t.tag_name, t.enabled, t.risk_weight AS default_weight
            FROM address_annotation a LEFT JOIN tag_dict t ON t.id = a.tag_id
            """;
    private final JdbcTemplate jdbc;

    public AnnotationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public enum TargetType { ADDRESS, TRANSACTION }

    public record Target(TargetType type, String value) {
    }

    public record TagState(List<String> tags, double score) {
    }

    public record Annotation(long id, TargetType targetType, String targetValue, String tagCode, String tagName,
                             String note, BigDecimal riskWeight, LocalDateTime updatedAt) {
        public Target target() {
            return new Target(targetType, targetValue);
        }
    }

    private record Row(Annotation annotation, boolean enabled, double defaultWeight) {
    }

    public List<Annotation> annotations(Target target) {
        return rows("WHERE a.target_type = ? AND a.target_value = ? ORDER BY a.id",
                target.type().name(), target.value()).stream().map(Row::annotation).toList();
    }

    public Optional<Annotation> find(long id) {
        return rows("WHERE a.id = ?", id).stream().map(Row::annotation).findFirst();
    }

    public TagState projection(Target target) {
        return tagState(rows("WHERE a.target_type = ? AND a.target_value = ? ORDER BY t.tag_code",
                target.type().name(), target.value()));
    }

    public Map<Target, TagState> projections() {
        Map<Target, List<Row>> grouped = new LinkedHashMap<>();
        for (Row row : rows("ORDER BY a.target_type, a.target_value, t.tag_code")) {
            grouped.computeIfAbsent(row.annotation().target(), key -> new ArrayList<>()).add(row);
        }
        Map<Target, TagState> result = new LinkedHashMap<>();
        grouped.forEach((target, rows) -> result.put(target, tagState(rows)));
        return result;
    }

    public Map<String, TagState> previewSimulationTags(Map<String, List<String>> labels) {
        Map<String, Double> enabled = new LinkedHashMap<>();
        jdbc.query("SELECT tag_code, risk_weight FROM tag_dict WHERE enabled = 1 AND target_type IN ('ADDRESS','BOTH')",
                row -> { enabled.put(row.getString("tag_code"), row.getDouble("risk_weight")); });
        Map<String, TagState> preview = new LinkedHashMap<>();
        labels.forEach((address, codes) -> {
            List<String> tags = codes.stream().filter(enabled::containsKey).toList();
            preview.put(address, new TagState(tags, tags.stream().mapToDouble(enabled::get).max().orElse(0) * 100));
        });
        return preview;
    }

    public void insertSimulationTags(Map<String, List<String>> labels, Long actor) {
        List<Object[]> inserts = new ArrayList<>();
        labels.forEach((address, codes) -> codes.forEach(code -> inserts.add(new Object[]{address, actor, actor, code})));
        if (!inserts.isEmpty()) {
            int[] changes = jdbc.batchUpdate("""
                    INSERT INTO address_annotation (target_type, target_value, tag_id, created_by, updated_by)
                    SELECT 'ADDRESS', ?, id, ?, ? FROM tag_dict WHERE tag_code = ?
                    ON DUPLICATE KEY UPDATE id = address_annotation.id
                    """, inserts);
            // An existing annotation counts as an idempotent write. Check the dictionary separately.
            if (java.util.Arrays.stream(changes).anyMatch(count -> count == 0)) {
                for (List<String> codes : labels.values()) {
                    for (String code : codes) {
                        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM tag_dict WHERE tag_code = ?",
                                Integer.class, code);
                        if (count == null || count == 0) {
                            throw new IllegalStateException("缺少仿真标签 " + code);
                        }
                    }
                }
            }
        }
    }

    public Annotation upsert(Target target, String tagCode, String note, BigDecimal riskWeight, long actor) {
        Long tagId = null;
        if (tagCode != null) {
            tagId = jdbc.query("""
                    SELECT id FROM tag_dict WHERE tag_code = ? AND enabled = 1 AND target_type IN (?, 'BOTH')
                    """, (rs, row) -> rs.getLong(1), tagCode, target.type().name()).stream().findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.BAD_REQUEST, "标签不存在、已停用或不适用于该目标"));
        }
        jdbc.update("""
                INSERT INTO address_annotation (target_type, target_value, tag_id, note, risk_weight, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?) AS incoming
                ON DUPLICATE KEY UPDATE note = incoming.note, risk_weight = incoming.risk_weight, updated_by = incoming.updated_by
                """, target.type().name(), target.value(), tagId, note, riskWeight, actor, actor);
        return rows("WHERE a.target_type = ? AND a.target_value = ? AND a.tag_id <=> ?",
                target.type().name(), target.value(), tagId).get(0).annotation();
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM address_annotation WHERE id = ?", id);
    }

    private List<Row> rows(String clause, Object... parameters) {
        return jdbc.query(FIELDS + clause, (rs, row) -> new Row(new Annotation(rs.getLong("id"),
                TargetType.valueOf(rs.getString("target_type")), rs.getString("target_value"), rs.getString("tag_code"),
                rs.getString("tag_name"), rs.getString("note"), rs.getBigDecimal("risk_weight"),
                rs.getObject("updated_at", LocalDateTime.class)), rs.getBoolean("enabled"),
                rs.getDouble("default_weight")), parameters);
    }

    private TagState tagState(List<Row> rows) {
        List<String> tags = new ArrayList<>();
        double score = 0;
        for (Row row : rows) {
            Annotation annotation = row.annotation();
            if (annotation.tagCode() != null) {
                if (!row.enabled()) {
                    continue;
                }
                tags.add(annotation.tagCode());
            }
            double weight = annotation.riskWeight() == null ? row.defaultWeight() : annotation.riskWeight().doubleValue();
            score = Math.max(score, weight);
        }
        return new TagState(List.copyOf(tags), score * 100);
    }
}
