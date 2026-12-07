package com.prism.aml.module.alert;

import com.prism.aml.common.PageResult;
import com.prism.aml.common.ReportFile;
import com.prism.aml.common.Result;
import com.prism.aml.module.alert.AlertStore.Alert;
import com.prism.aml.module.alert.AlertStore.Filters;
import com.prism.aml.module.system.AuditLog;
import com.prism.aml.security.RbacPrincipal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

@RestController
@RequestMapping("/api/alerts")
public class AlertController {
    private static final String READ =
            "hasAnyRole('ANALYST','RISK_ADMIN') and hasPermission(null,'alerts:history:view')";
    private final AlertStore alerts;
    private final AlertWorkflow workflow;
    private final AlertPushService push;

    public AlertController(AlertStore alerts, AlertWorkflow workflow, AlertPushService push) {
        this.alerts = alerts;
        this.workflow = workflow;
        this.push = push;
    }

    @GetMapping
    @PreAuthorize(READ)
    public Result<PageResult<Alert>> list(
            @ModelAttribute Filters filters,
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Result.success(alerts.page(filters, page, size));
    }

    @GetMapping("/{id}")
    @PreAuthorize(READ)
    public Result<Alert> get(@PathVariable @Positive long id) {
        return Result.success(alerts.get(id));
    }

    @GetMapping("/export")
    @PreAuthorize(
            "hasAnyRole('ANALYST','RISK_ADMIN') and hasPermission(null,'alerts:history:export')")
    public ResponseEntity<byte[]> export(@ModelAttribute Filters filters) {
        List<List<?>> rows = new ArrayList<>();
        rows.add(
                List.of(
                        "alertNo",
                        "walletAddress",
                        "txHash",
                        "ruleCode",
                        "typology",
                        "riskScore",
                        "riskLevel",
                        "status",
                        "createdAt"));
        for (Alert a : alerts.export(filters)) {
            rows.add(
                    Arrays.asList(
                            a.alertNo(),
                            a.walletAddress(),
                            a.txHash(),
                            a.ruleCode(),
                            a.typology(),
                            a.riskScore(),
                            a.riskLevel(),
                            a.status(),
                            a.createdAt()));
        }
        return ReportFile.csv("prism-alerts.csv", rows);
    }

    @PostMapping("/{id}/dispose")
    @PreAuthorize("hasRole('ANALYST') and hasPermission(null,'alerts:handle')")
    @AuditLog("alert.dispose")
    public Result<Alert> dispose(
            @PathVariable @Positive long id,
            @Valid @RequestBody AlertWorkflow.Action action,
            @AuthenticationPrincipal RbacPrincipal user) {
        return Result.success(workflow.apply(id, action, user, false));
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasRole('RISK_ADMIN') and hasPermission(null,'alerts:review')")
    @AuditLog("alert.review")
    public Result<Alert> review(
            @PathVariable @Positive long id,
            @Valid @RequestBody AlertWorkflow.Action action,
            @AuthenticationPrincipal RbacPrincipal user) {
        return Result.success(workflow.apply(id, action, user, true));
    }

    @PostMapping("/test-push")
    @PreAuthorize(
            "(hasRole('RISK_ADMIN') and hasPermission(null,'alerts:escalate')) or "
                    + "(hasRole('SYS_ADMIN') and hasPermission(null,'ops:audit:view'))")
    @AuditLog("alert.test-push")
    public Result<Alert> testPush() {
        return Result.success(push.test());
    }
}
