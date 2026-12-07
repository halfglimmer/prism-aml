package com.prism.aml.module.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.aml.security.RbacPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;

@Aspect
@Component
public class AuditLogAspect {

    private static final Logger LOGGER = LoggerFactory.getLogger(AuditLogAspect.class);
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;

    public AuditLogAspect(JdbcTemplate jdbc, ObjectMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Around("@annotation(audit)")
    public Object audit(ProceedingJoinPoint call, AuditLog audit) throws Throwable {
        try {
            Object result = call.proceed();
            record(audit.value(), null);
            return result;
        } catch (Throwable error) {
            record(audit.value(), error);
            throw error;
        }
    }

    private void record(String action, Throwable failure) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        var profile = authentication != null && authentication.getPrincipal() instanceof RbacPrincipal user
                ? user.profile() : null;
        HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                ? attributes.getRequest() : null;
        Map<String, Object> detail = new LinkedHashMap<>();
        if (failure != null) {
            detail.put("exception", failure.getClass().getSimpleName());
            if (failure instanceof ResponseStatusException status) {
                detail.put("httpStatus", status.getStatusCode().value());
                detail.put("reason", status.getReason());
            }
        }
        try {
            jdbc.update("""
                    INSERT INTO sys_audit_log (log_type, user_id, username, action, http_method, request_path,
                                               client_ip, success, detail_json)
                    VALUES (?, (SELECT id FROM sys_user WHERE id = ?), ?, ?, ?, ?, ?, ?, ?)
                    """, failure == null ? "OPERATION" : "EXCEPTION", profile == null ? null : profile.userId(),
                    profile == null ? null : profile.username(), action, request == null ? null : request.getMethod(),
                    request == null ? null : truncate(request.getRequestURI(), 512),
                    request == null ? null : truncate(request.getRemoteAddr(), 45), failure == null,
                    detail.isEmpty() ? null : json.writeValueAsString(detail));
        } catch (Exception persistenceError) {
            LOGGER.warn("审计日志写入失败，操作为 {}", action, persistenceError);
        }
    }

    private String truncate(String value, int length) {
        return value == null || value.length() <= length ? value : value.substring(0, length);
    }
}
