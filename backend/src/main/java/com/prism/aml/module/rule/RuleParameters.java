package com.prism.aml.module.rule;

import com.fasterxml.jackson.databind.JsonNode;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.etl.LedgerData.Typology;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

record RuleParameters(JsonNode values) {
    static RuleParameters validated(Typology type, JsonNode values) {
        if (values == null || !values.isObject() || values.toString().length() > 16_384) {
            throw SqlSupport.bad("paramsJson 必须为 JSON 对象且不超过 16384 字符");
        }
        var p = new RuleParameters(values);
        switch (type) {
            case FAN_OUT_SPRAY -> {
                p.integer("windowMinutes", 60, 1, 10080);
                p.integer("minRecipients", 8, 2, 10000);
                p.number("minTotalAmount", 10000, 0, 1e20);
                p.currency();
            }
            case HIGH_FREQ_TURNOVER -> {
                p.hours(24);
                p.integer("minTransfers", 40, 2, 100000);
                p.number("maxRetentionRatio", 0.05, 0, 1);
                p.integer("maxHoldingSeconds", 300, 1, 604800);
                p.currency();
            }
            case MIXER_INTERACTION -> {
                p.hours(24);
                p.tags("MIXER_SERVICE");
                p.integer("maxPropagationHops", 3, 1, 3);
                p.number("minTaintScore", 35, 0, 100);
                p.integer("minEqualTransfers", 3, 2, 1000);
            }
            case DEFI_NFT_ANOMALY -> {
                p.tags("UNREGULATED_DEFI", "NFT_WASH");
                p.number("minAmount", 5000, 0, 1e20);
                p.number("minValuationDeviationRatio", 0.5, 0, 100);
                p.currency();
            }
            case PEEL_CHAIN_RELAY -> {
                int min = p.integer("minHops", 3, 3, 6);
                p.integer("maxHops", Math.max(min, 6), min, 6);
                p.number("minAmountDecreaseRatio", 0.02, 0, 0.9999);
                p.hours(24);
            }
            case OTC_CLUSTER_SETTLE -> {
                p.hours(48);
                int min = p.integer("minClusterSize", 3, 2, 1000);
                p.integer("maxClusterSize", Math.max(12, min), min, 1000);
                p.integer("minInternalTransfers", 15, 2, 100000);
                p.number("minPairReciprocity", 0.5, 0, 1);
                p.number("minDensity", 0.25, 0, 1);
            }
            case PRIVACY_COIN_EXIT -> {
                p.tags("PRIVACY_GATEWAY");
                p.integer("maxHops", 3, 1, 3);
                p.hours(48);
            }
            case CROSS_CHAIN_HOPPING -> {
                p.tags("CROSS_CHAIN_BRIDGE");
                int min = p.integer("minBridgeHops", 2, 1, 3);
                p.integer("maxHops", 3, min, 3);
                p.integer("minDistinctChains", 3, 2, 4);
                p.hours(6);
            }
            case CYCLIC_WASH_TRADING -> {
                p.integer("minHops", 3, 3, 3);
                p.integer("maxHops", 3, 3, 3);
                p.number("minReturnRatio", 0.9, 0, 1);
                p.hours(24);
            }
        }
        return p;
    }

    long hours(int fallback) {
        return integer("windowHours", fallback, 1, 168) * 3_600_000L;
    }

    int integer(String key, int fallback, int min, int max) {
        var value = values.get(key);
        if (value == null) {
            return fallback;
        }
        if (!value.isIntegralNumber()
                || !value.canConvertToInt()
                || value.intValue() < min
                || value.intValue() > max) {
            throw SqlSupport.bad(key + " 必须为 " + min + " 至 " + max + " 的整数");
        }
        return value.intValue();
    }

    double number(String key, double fallback, double min, double max) {
        var value = values.get(key);
        if (value == null) {
            return fallback;
        }
        if (!value.isNumber()
                || !Double.isFinite(value.doubleValue())
                || value.doubleValue() < min
                || value.doubleValue() > max) {
            throw SqlSupport.bad(key + " 超出允许范围");
        }
        return value.doubleValue();
    }

    String currency() {
        var value = values.get("currency");
        if (value == null) {
            return "USDT";
        }
        if (!value.isTextual() || !value.asText().matches("[a-zA-Z0-9][a-zA-Z0-9._-]{0,15}")) {
            throw SqlSupport.bad("currency 格式无效");
        }
        return value.asText().toUpperCase(Locale.ROOT);
    }

    List<String> tags(String... defaults) {
        var value = values.get("targetTagCodes");
        if (value == null) {
            return List.of(defaults);
        }
        if (!value.isArray() || value.isEmpty() || value.size() > 20) {
            throw SqlSupport.bad("targetTagCodes 必须是包含 1 至 20 项的数组");
        }
        var result = new ArrayList<String>();
        for (JsonNode tag : value) {
            if (!tag.isTextual() || !tag.asText().matches("[A-Z0-9_]{1,64}")) {
                throw SqlSupport.bad("无效的标签代码");
            }
            result.add(tag.asText());
        }
        return result;
    }
}
