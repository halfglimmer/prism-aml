package com.prism.aml.module.etl;

import com.prism.aml.common.PageResult;
import com.prism.aml.common.Result;
import com.prism.aml.module.etl.BatchStore.Batch;
import com.prism.aml.module.etl.EtlService.ImportResult;
import com.prism.aml.module.etl.LedgerData.Typology;
import com.prism.aml.module.system.AuditLog;
import com.prism.aml.security.RbacPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/etl")
public class EtlController {

    private final EtlService etl;
    private final BatchStore batches;

    public EtlController(EtlService etl, BatchStore batches) {
        this.etl = etl;
        this.batches = batches;
    }

    @PostMapping("/simulate")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null, 'ops:import:simulate')")
    @AuditLog("etl.simulate")
    public Result<ImportResult> simulate(@Valid @RequestBody(required = false) SimulationRequest request,
                                        @AuthenticationPrincipal RbacPrincipal user) {
        var parameters = request == null ? new SimulationRequest(null, null) : request;
        return Result.success(etl.simulate(parameters.noiseTxCount(), parameters.typologies(), user.profile().userId()));
    }

    @PostMapping(path = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null, 'ops:import:upload')")
    @AuditLog("etl.upload")
    public Result<ImportResult> upload(@RequestPart("file") MultipartFile file,
                                      @AuthenticationPrincipal RbacPrincipal user) {
        return Result.success(etl.upload(file, user.profile().userId()));
    }

    @GetMapping("/batches")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null, 'ops:import:view')")
    public Result<PageResult<Batch>> batches(@RequestParam(defaultValue = "1") @Min(1) int page,
                                            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return Result.success(batches.list(page, size));
    }

    @GetMapping("/batches/{batchId}")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null, 'ops:quality:view')")
    public Result<Batch> batch(@PathVariable @Size(max = 40) String batchId) {
        return Result.success(batches.get(batchId));
    }

    public record SimulationRequest(@Min(0) @Max(10_000) Integer noiseTxCount,
                                    @Size(max = 9) List<@NotNull Typology> typologies) {
    }
}
