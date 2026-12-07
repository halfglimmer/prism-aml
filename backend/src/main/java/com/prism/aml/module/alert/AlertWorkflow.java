package com.prism.aml.module.alert;

import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.alert.AlertStore.Alert;
import com.prism.aml.module.alert.AlertStore.Status;
import com.prism.aml.module.graph.GraphProjectionUnit;
import com.prism.aml.security.RbacPrincipal;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
public class AlertWorkflow {
    public record Action(
            @NotNull Status status, @Size(max = 4000) String comment, @Positive Long assigneeId) {}

    private final AlertStore alerts;
    private final GraphProjectionUnit projection;
    private final JdbcTemplate jdbc;

    public AlertWorkflow(AlertStore alerts, GraphProjectionUnit projection, JdbcTemplate jdbc) {
        this.alerts = alerts;
        this.projection = projection;
        this.jdbc = jdbc;
    }

    public Alert apply(long id, Action action, RbacPrincipal user, boolean review) {
        if (action.status() == Status.PENDING || (!review && action.assigneeId() != null)) {
            throw SqlSupport.bad("无效的处置状态或移交参数");
        }
        if (review
                && (action.status() == Status.ESCALATED || action.assigneeId() != null)
                && !user.profile().permissions().contains("alerts:escalate")) {
            throw new AccessDeniedException("缺少预警升级权限");
        }
        return projection.change(
                false,
                () -> {
                    Alert current = alerts.forUpdate(id);
                    if (!review
                            && current.status() == Status.CLOSED
                            && action.status() != Status.CLOSED) {
                        throw SqlSupport.conflict("该预警已结案，请由风控管理员复核");
                    }
                    Long assignee = action.assigneeId();
                    if (assignee != null
                            && !Boolean.TRUE.equals(
                                    jdbc.queryForObject(
                                            """
                    SELECT EXISTS(SELECT 1 FROM sys_user WHERE id=? AND enabled=1 AND locked=0)
                    """,
                                            Boolean.class,
                                            assignee))) {
                        throw SqlSupport.bad("移交对象须为启用且未锁定的用户");
                    }
                    return alerts.update(
                            current,
                            action.status(),
                            action.comment(),
                            assignee == null ? user.profile().userId() : assignee,
                            review);
                });
    }
}
