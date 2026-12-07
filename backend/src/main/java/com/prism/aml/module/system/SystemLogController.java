package com.prism.aml.module.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.aml.common.PageResult;
import com.prism.aml.common.Result;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;

@RestController
@RequestMapping("/api/system/logs")
public class SystemLogController {

    public enum LogType { LOGIN, OPERATION, EXCEPTION }

    public record Entry(long id, LogType logType, Long userId, String username, String action, String httpMethod,
                        String requestPath, String clientIp, boolean success, JsonNode detail, LocalDateTime createdAt) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public SystemLogController(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @GetMapping
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null, 'ops:audit:view')")
    public Result<PageResult<Entry>> logs(@RequestParam(defaultValue = "1") @Min(1) int page,
                                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
                                         @RequestParam(required = false) LogType logType,
                                         @RequestParam(required = false) Boolean success) {
        var conditions = new StringBuilder(" FROM sys_audit_log WHERE 1 = 1 ");
        var arguments = new ArrayList<Object>();
        if (logType != null) {
            conditions.append(" AND log_type = ?");
            arguments.add(logType.name());
        }
        if (success != null) {
            conditions.append(" AND success = ?");
            arguments.add(success);
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*)" + conditions, Long.class, arguments.toArray());
        arguments.add(size);
        arguments.add(PageResult.offset(page, size));
        var entries = jdbc.query("SELECT id, log_type, user_id, username, action, http_method, request_path, "
                + "client_ip, success, detail_json, created_at" + conditions + " ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?",
                (row, index) -> new Entry(row.getLong("id"), LogType.valueOf(row.getString("log_type")),
                        row.getObject("user_id", Long.class), row.getString("username"), row.getString("action"),
                        row.getString("http_method"), row.getString("request_path"), row.getString("client_ip"),
                        row.getBoolean("success"), details(row.getString("detail_json")),
                        row.getObject("created_at", LocalDateTime.class)), arguments.toArray());
        return Result.success(new PageResult<>(page, size, total == null ? 0 : total, entries));
    }

    private JsonNode details(String value) {
        try {
            return value == null ? null : json.readTree(value);
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new IllegalStateException("无法读取审计日志详情", exception);
        }
    }
}
