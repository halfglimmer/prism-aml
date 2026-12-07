package com.prism.aml.module.cases;

import com.prism.aml.common.PageResult;
import com.prism.aml.common.Result;
import com.prism.aml.module.system.AuditLog;
import com.prism.aml.security.RbacPrincipal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/cases")
public class CaseController {
    private static final String VIEW = "hasRole('RISK_ADMIN') and hasPermission(null,'cases:view')";
    private final CaseService service;

    public CaseController(CaseService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public Result<PageResult<CaseService.Case>> list(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) CaseService.Status status,
            @RequestParam(required = false) @Size(max = 180) String q) {
        return Result.success(service.list(page, size, status, q));
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    public Result<CaseService.Case> get(@PathVariable @Positive long id) {
        return Result.success(service.get(id));
    }

    @PostMapping
    @PreAuthorize(
            "hasRole('RISK_ADMIN') and hasPermission(null,'cases:create') and hasPermission(null,'cases:attach-evidence')")
    @AuditLog("case.create")
    public Result<CaseService.Case> create(
            @Valid @RequestBody CaseService.Create input,
            @AuthenticationPrincipal RbacPrincipal user) {
        return Result.success(service.create(input, user.profile().userId()));
    }

    @PutMapping("/{id}")
    @PreAuthorize(
            "hasRole('RISK_ADMIN') and hasPermission(null,'cases:update') and "
                    + "(#input.status()?.name() != 'CLOSED' or hasPermission(null,'cases:close')) and "
                    + "(#input.graphSnapshotJson() == null or hasPermission(null,'cases:attach-evidence'))")
    @AuditLog("case.update")
    public Result<CaseService.Case> update(
            @PathVariable @Positive long id, @Valid @RequestBody CaseService.Update input) {
        return Result.success(service.update(id, input));
    }
}
