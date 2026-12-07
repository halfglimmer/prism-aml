package com.prism.aml.common;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

@Component
public class SqlSupport {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public SqlSupport(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public String json(Object value) {
        try {
            return value == null ? null : json.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw bad("无法序列化 JSON 数据");
        }
    }

    public JsonNode parse(String value) {
        try {
            return value == null ? json.nullNode() : json.readTree(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("数据库包含无效 JSON", exception);
        }
    }

    public long insert(String sql, Object... values) {
        var key = new GeneratedKeyHolder();
        jdbc.update(
                connection -> {
                    var statement =
                            connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
                    for (int i = 0; i < values.length; i++) {
                        statement.setObject(i + 1, values[i]);
                    }
                    return statement;
                },
                key);
        return java.util.Objects.requireNonNull(key.getKey()).longValue();
    }

    public void object(JsonNode input, String field) {
        if (input != null && (!input.isObject() || input.toString().length() > 1_000_000)) {
            throw bad(field + " 必须为 JSON 对象，且长度不能超过 1000000 字符");
        }
    }

    public static <T> T require(List<T> rows, String noun) {
        return rows.stream().findFirst().orElseThrow(() -> missing(noun));
    }

    public static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public static ResponseStatusException missing(String noun) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, noun + "不存在");
    }

    public static ResponseStatusException conflict(String message) {
        return new ResponseStatusException(HttpStatus.CONFLICT, message);
    }

    public static LocalDateTime utc(Instant time) {
        return time == null ? null : LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }
}
