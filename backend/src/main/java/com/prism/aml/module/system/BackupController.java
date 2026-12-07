package com.prism.aml.module.system;

import com.prism.aml.common.Result;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/system")
public class BackupController {
    private final BackupService service;

    public BackupController(BackupService service) {
        this.service = service;
    }

    @PostMapping("/backup")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null,'ops:backup:create')")
    @AuditLog("system.backup")
    public Result<BackupService.Info> backup() {
        return Result.success(service.backup());
    }

    @GetMapping("/backups")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null,'ops:backup:view')")
    public Result<List<BackupService.Info>> backups() {
        return Result.success(service.list());
    }

    @PostMapping("/restore/{backupId}")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null,'ops:backup:restore')")
    @AuditLog("system.restore")
    public Result<BackupService.Restored> restore(@PathVariable UUID backupId) {
        return Result.success(service.restore(backupId));
    }
}
