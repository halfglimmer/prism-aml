package com.prism.aml.module.system;

import com.prism.aml.common.PageResult;
import com.prism.aml.common.Result;
import com.prism.aml.security.RbacPrincipal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/system")
public class SystemAdministrationController {
    private static final String ADMIN = "hasRole('SYS_ADMIN') and hasPermission(null,";
    private final SystemAdministration service;

    public SystemAdministrationController(SystemAdministration service) {
        this.service = service;
    }

    @GetMapping("/users")
    @PreAuthorize(ADMIN + "'ops:users:view')")
    public Result<PageResult<SystemAdministration.User>> users(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Size(max = 100) String q) {
        return Result.success(service.users(page, size, q));
    }

    @PostMapping("/users")
    @PreAuthorize(ADMIN + "'ops:users:write') and hasPermission(null,'ops:users:assign-roles')")
    @AuditLog("system.user.create")
    public Result<SystemAdministration.User> create(
            @Valid @RequestBody SystemAdministration.CreateUser input) {
        return Result.success(service.create(input));
    }

    @PutMapping("/users/{id}")
    @PreAuthorize(
            ADMIN
                    + "'ops:users:write') and (#input.roleIds() == null or hasPermission(null,'ops:users:assign-roles'))")
    @AuditLog("system.user.update")
    public Result<SystemAdministration.User> update(
            @PathVariable @Positive long id,
            @Valid @RequestBody SystemAdministration.UpdateUser input) {
        return Result.success(service.update(id, input));
    }

    @PatchMapping("/users/{id}/status")
    @PreAuthorize(ADMIN + "'ops:users:write')")
    @AuditLog("system.user.status")
    public Result<SystemAdministration.User> status(
            @PathVariable @Positive long id, @RequestBody SystemAdministration.SetStatus input) {
        return Result.success(service.status(id, input));
    }

    @PostMapping("/users/{id}/reset-password")
    @PreAuthorize(ADMIN + "'ops:users:reset-password')")
    @AuditLog("system.user.reset-password")
    public Result<Void> reset(
            @PathVariable @Positive long id,
            @Valid @RequestBody SystemAdministration.PasswordChange input) {
        service.reset(id, input);
        return Result.success(null);
    }

    @GetMapping("/roles")
    @PreAuthorize(ADMIN + "'ops:roles:view')")
    public Result<List<SystemAdministration.Role>> roles() {
        return Result.success(service.roles());
    }

    @GetMapping("/permissions")
    @PreAuthorize(ADMIN + "'ops:permissions:view')")
    public Result<List<SystemAdministration.Permission>> permissions() {
        return Result.success(service.permissions());
    }

    @PutMapping("/roles/{id}/permissions")
    @PreAuthorize(ADMIN + "'ops:permissions:assign')")
    @AuditLog("system.role.permissions")
    public Result<SystemAdministration.Role> assign(
            @PathVariable @Positive long id,
            @Valid @RequestBody SystemAdministration.PermissionsChange input) {
        return Result.success(service.assignPermissions(id, input));
    }

    @GetMapping("/configs")
    @PreAuthorize(ADMIN + "'ops:config:view')")
    public Result<List<SystemAdministration.Config>> configs() {
        return Result.success(service.configs());
    }

    @PutMapping("/configs")
    @PreAuthorize(ADMIN + "'ops:config:write')")
    @AuditLog("system.config.update")
    public Result<SystemAdministration.Config> config(
            @Valid @RequestBody SystemAdministration.ConfigChange input,
            @AuthenticationPrincipal RbacPrincipal user) {
        return Result.success(service.saveConfig(input, user.profile().userId()));
    }
}
