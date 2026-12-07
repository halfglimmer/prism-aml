package com.prism.aml.module.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.SqlSupport;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class SystemSettings {
    private final JdbcTemplate jdbc;
    private final SqlSupport sql;

    public record Weights(double ruleWeight, double graphWeight, double tagWeight) {}

    public record Thresholds(double high, double medium) {
        public String level(double score) {
            return score >= high ? "HIGH" : score >= medium ? "MEDIUM" : "LOW";
        }
    }

    public SystemSettings(JdbcTemplate jdbc, SqlSupport sql) {
        this.jdbc = jdbc;
        this.sql = sql;
    }

    public Weights weights() {
        return weights(value("risk.weights"));
    }

    public Thresholds alertThresholds() {
        return thresholds(value("alerts.thresholds"));
    }

    public Weights weights(JsonNode value) {
        if (value == null || value.isNull()) {
            return new Weights(0.50, 0.30, 0.20);
        }
        double rule = number(value, "ruleWeight", 0, 1);
        double graph = number(value, "graphWeight", 0, 1);
        double tag = number(value, "tagWeight", 0, 1);
        if (Math.abs(rule + graph + tag - 1) > 0.000001) {
            throw SqlSupport.bad("风险权重之和必须为 1");
        }
        return new Weights(rule, graph, tag);
    }

    public Thresholds thresholds(JsonNode value) {
        if (value == null || value.isNull()) {
            return new Thresholds(80, 50);
        }
        double high = number(value, "high", 0, 100);
        double medium = number(value, "medium", 0, 100);
        if (high <= medium) {
            throw SqlSupport.bad("预警高危阈值必须大于中危阈值");
        }
        return new Thresholds(high, medium);
    }

    public Map<String, Object> riskParameters(Map<String, Double> score) {
        var weights = weights();
        return Map.of(
                "ruleScores",
                score,
                "ruleWeight",
                weights.ruleWeight(),
                "graphWeight",
                weights.graphWeight(),
                "tagWeight",
                weights.tagWeight());
    }

    private JsonNode value(String key) {
        return jdbc
                .query(
                        "SELECT config_value FROM sys_config WHERE config_key = ?",
                        (row, index) -> sql.parse(row.getString(1)),
                        key)
                .stream()
                .findFirst()
                .orElse(null);
    }

    private double number(JsonNode object, String key, double min, double max) {
        JsonNode node = object.path(key);
        double value = node.asDouble(Double.NaN);
        if (!node.isNumber() || !Double.isFinite(value) || value < min || value > max) {
            throw SqlSupport.bad("无效的配置字段 " + key);
        }
        return value;
    }
}
