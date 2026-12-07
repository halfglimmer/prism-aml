package com.prism.aml.module.graph;

import com.prism.aml.common.Result;
import com.prism.aml.module.graph.AnnotationStore.Annotation;
import com.prism.aml.module.graph.AnnotationStore.TargetType;
import com.prism.aml.module.graph.GraphQueryService.Direction;
import com.prism.aml.module.system.AuditLog;
import com.prism.aml.security.RbacPrincipal;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;

@RestController
@RequestMapping("/api/graph")
public class GraphController {

    private static final String CAN_ANNOTATE = "hasRole('ANALYST') and "
            + "(hasPermission(null, 'annotation:address:write') or hasPermission(null, 'annotation:transaction:write'))";
    private final GraphMaintenanceService maintenance;
    private final GraphAlgorithmService algorithms;
    private final GraphQueryService queries;
    private final AnnotationService annotations;

    public GraphController(GraphMaintenanceService maintenance, GraphAlgorithmService algorithms,
                           GraphQueryService queries, AnnotationService annotations) {
        this.maintenance = maintenance;
        this.algorithms = algorithms;
        this.queries = queries;
        this.annotations = annotations;
    }

    @PostMapping("/rebuild")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null, 'ops:graph:rebuild')")
    @AuditLog("graph.rebuild")
    public Result<GraphMaintenanceService.Stats> rebuild() {
        return Result.success(maintenance.rebuild());
    }

    @GetMapping("/stats")
    @PreAuthorize("(hasRole('SYS_ADMIN') and hasPermission(null, 'ops:graph:rebuild')) or "
            + "(hasRole('ANALYST') and hasPermission(null, 'graph:view'))")
    public Result<GraphMaintenanceService.Stats> stats() {
        return Result.success(maintenance.stats());
    }

    @PostMapping("/algorithms/run")
    @PreAuthorize("hasRole('SYS_ADMIN') and hasPermission(null, 'ops:graph:refresh-metrics')")
    @AuditLog("graph.algorithms")
    public Result<GraphAlgorithmService.RunResult> algorithms() {
        return Result.success(algorithms.run());
    }

    @PostMapping("/expand")
    @PreAuthorize("hasRole('ANALYST') and hasPermission(null, 'graph:expand')")
    public Result<GraphQueryService.Expansion> expand(@Valid @RequestBody ExpandRequest request) {
        return Result.success(queries.expand(request.centerAddress(),
                request.direction() == null ? Direction.BOTH : request.direction(), request.hops() == null ? 1 : request.hops(),
                request.minAmount() == null ? 0 : request.minAmount().doubleValue(), request.startTime(), request.endTime(),
                request.existingNodeIds() == null ? List.of() : request.existingNodeIds()));
    }

    @GetMapping("/dossier/{address}")
    @PreAuthorize("hasRole('ANALYST') and hasPermission(null, 'graph:dossier:view')")
    public Result<GraphQueryService.Dossier> dossier(@PathVariable @Size(max = 128) String address) {
        return Result.success(queries.dossier(address));
    }

    @PostMapping("/annotations")
    @PreAuthorize(CAN_ANNOTATE)
    @AuditLog("graph.annotation.upsert")
    public Result<Annotation> annotate(@Valid @RequestBody AnnotationRequest request,
                                       @AuthenticationPrincipal RbacPrincipal user) {
        return Result.success(annotations.upsert(request.targetType(), request.targetValue(), request.tagCode(),
                request.note(), request.riskWeight(), user));
    }

    @DeleteMapping("/annotations/{id}")
    @PreAuthorize(CAN_ANNOTATE)
    @AuditLog("graph.annotation.delete")
    public Result<Void> delete(@PathVariable @Positive long id, @AuthenticationPrincipal RbacPrincipal user) {
        annotations.delete(id, user);
        return Result.success(null);
    }

    public record ExpandRequest(@NotBlank @Size(max = 128) String centerAddress, Direction direction,
                                @Min(1) @Max(3) Integer hops, @DecimalMin("0") @Digits(integer = 20, fraction = 18) BigDecimal minAmount,
                                @PositiveOrZero Long startTime, @PositiveOrZero Long endTime,
                                @Size(max = 5000) List<@NotBlank @Size(max = 128) String> existingNodeIds) {
    }

    public record AnnotationRequest(@NotNull TargetType targetType, @NotBlank @Size(max = 128) String targetValue,
                                    @Size(max = 64) String tagCode, @Size(max = 4000) String note,
                                    @DecimalMin("0") @DecimalMax("1") @Digits(integer = 1, fraction = 4) BigDecimal riskWeight) {
    }
}
