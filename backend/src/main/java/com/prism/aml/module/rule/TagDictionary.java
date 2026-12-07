package com.prism.aml.module.rule;

import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.alert.AlertStore.RiskLevel;
import com.prism.aml.module.graph.GraphProjectionUnit;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

@Service
public class TagDictionary {
    public enum Scope {
        ADDRESS,
        TRANSACTION,
        BOTH
    }

    public record Entry(
            long id,
            String tagCode,
            String tagName,
            Scope targetType,
            RiskLevel riskLevel,
            BigDecimal riskWeight,
            String description,
            boolean enabled) {}

    public record Change(
            @Pattern(regexp = "[A-Z0-9_]{1,64}") String tagCode,
            @NotBlank @Size(max = 100) String tagName,
            @NotNull Scope targetType,
            @NotNull RiskLevel riskLevel,
            @NotNull @DecimalMin("0") @DecimalMax("1") BigDecimal riskWeight,
            @Size(max = 255) String description,
            Boolean enabled) {}

    private static final Set<String> SIMULATION =
            Set.of(
                    "MONEY_MULE",
                    "GAMBLING_POOL",
                    "MIXER_SERVICE",
                    "UNREGULATED_DEFI",
                    "NFT_WASH",
                    "P2P_RELAY",
                    "OTC_DESK",
                    "PRIVACY_GATEWAY",
                    "CROSS_CHAIN_BRIDGE",
                    "WASH_TRADING");
    private final JdbcTemplate jdbc;
    private final SqlSupport sql;
    private final GraphProjectionUnit projection;
    private final RowMapper<Entry> mapper =
            (r, i) ->
                    new Entry(
                            r.getLong("id"),
                            r.getString("tag_code"),
                            r.getString("tag_name"),
                            Scope.valueOf(r.getString("target_type")),
                            RiskLevel.valueOf(r.getString("risk_level")),
                            r.getBigDecimal("risk_weight"),
                            r.getString("description"),
                            r.getBoolean("enabled"));

    public TagDictionary(JdbcTemplate jdbc, SqlSupport sql, GraphProjectionUnit projection) {
        this.jdbc = jdbc;
        this.sql = sql;
        this.projection = projection;
    }

    public List<Entry> list(Scope scope, Boolean enabled) {
        String scopeName = scope == null ? null : scope.name();
        return jdbc.query(
                """
                SELECT * FROM tag_dict WHERE (? IS NULL OR target_type=?) AND (? IS NULL OR enabled=?)
                ORDER BY tag_code
                """,
                mapper,
                scopeName,
                scopeName,
                enabled,
                enabled);
    }

    public Entry save(Long id, Change input) {
        return projection.change(
                true,
                () -> {
                    Entry existing = id == null ? null : get(id);
                    if (existing == null && input.tagCode() == null) {
                        throw SqlSupport.bad("新增标签须提供 tagCode");
                    }
                    if (existing != null
                            && input.tagCode() != null
                            && !existing.tagCode().equals(input.tagCode())) {
                        throw SqlSupport.bad("已有标签的代码不可修改");
                    }
                    if (existing != null
                            && input.targetType() != Scope.BOTH
                            && (SIMULATION.contains(existing.tagCode())
                                            && input.targetType() == Scope.TRANSACTION
                                    || Boolean.TRUE.equals(
                                            jdbc.queryForObject(
                                                    """
                        SELECT EXISTS(SELECT 1 FROM address_annotation WHERE tag_id=? AND target_type<>?)
                        """,
                                                    Boolean.class,
                                                    id,
                                                    input.targetType().name())))) {
                        throw SqlSupport.conflict("标签仍被其他目标类型使用");
                    }
                    boolean enabled =
                            input.enabled() == null
                                    ? existing == null || existing.enabled()
                                    : input.enabled();
                    if (id == null) {
                        if (Boolean.TRUE.equals(
                                jdbc.queryForObject(
                                        "SELECT EXISTS(SELECT 1 FROM tag_dict WHERE tag_code=?)",
                                        Boolean.class,
                                        input.tagCode()))) {
                            throw SqlSupport.conflict("标签代码已存在");
                        }
                        return get(
                                sql.insert(
                                        """
                        INSERT INTO tag_dict(tag_code,tag_name,target_type,risk_level,risk_weight,description,enabled)
                        VALUES(?,?,?,?,?,?,?)
                        """,
                                        input.tagCode(),
                                        input.tagName().strip(),
                                        input.targetType().name(),
                                        input.riskLevel().name(),
                                        input.riskWeight(),
                                        input.description(),
                                        enabled));
                    }
                    jdbc.update(
                            "UPDATE tag_dict SET tag_name=?,target_type=?,risk_level=?,risk_weight=?,description=?,enabled=? WHERE id=?",
                            input.tagName().strip(),
                            input.targetType().name(),
                            input.riskLevel().name(),
                            input.riskWeight(),
                            input.description(),
                            enabled,
                            id);
                    return get(id);
                });
    }

    public void delete(long id) {
        projection.change(
                true,
                () -> {
                    if (SIMULATION.contains(get(id).tagCode())
                            || Boolean.TRUE.equals(
                                    jdbc.queryForObject(
                                            "SELECT EXISTS(SELECT 1 FROM address_annotation WHERE tag_id=?)",
                                            Boolean.class,
                                            id))) {
                        throw SqlSupport.conflict("仿真或现有标注正在使用该标签，可通过停用隐藏");
                    }
                    jdbc.update("DELETE FROM tag_dict WHERE id=?", id);
                    return null;
                });
    }

    private Entry get(long id) {
        return SqlSupport.require(
                jdbc.query("SELECT * FROM tag_dict WHERE id=?", mapper, id), "标签");
    }
}
