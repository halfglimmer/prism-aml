package com.prism.aml.module.demo;

import com.prism.aml.common.Result;
import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.etl.EtlService;
import com.prism.aml.module.etl.LedgerData.Typology;
import com.prism.aml.module.graph.GraphAlgorithmService;
import com.prism.aml.module.rule.DetectionTaskService;
import com.prism.aml.module.system.AuditLog;
import com.prism.aml.security.RbacPrincipal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/demo/initialize")
@ConditionalOnProperty(name = "prism.demo.enabled", havingValue = "true")
public class DemoController {
    private static final String ACCESS = "hasRole('ANALYST') and hasPermission(null, 'radar:workbench:view')";
    private final EtlService etl;
    private final GraphAlgorithmService algorithms;
    private final DetectionTaskService tasks;

    private String batchId;
    private Map<Typology, String> seeds = Map.of();
    private boolean calculated;
    private Long taskId;

    public DemoController(EtlService etl, GraphAlgorithmService algorithms, DetectionTaskService tasks) {
        this.etl = etl;
        this.algorithms = algorithms;
        this.tasks = tasks;
    }

    public enum Step { SIMULATE, ALGORITHMS, DETECT }

    public record Progress(String batchId, Map<Typology, String> seedAddresses, boolean calculated,
                           Long taskId, DetectionTaskService.Status taskStatus, Long hitCount) {}

    @GetMapping
    @PreAuthorize(ACCESS)
    public synchronized Result<Progress> status() {
        return Result.success(progress());
    }

    @PostMapping("/{step}")
    @PreAuthorize(ACCESS)
    @AuditLog("demo.initialize")
    public synchronized Result<Progress> next(@PathVariable Step step, @AuthenticationPrincipal RbacPrincipal user) {
        long actor = user.profile().userId();
        switch (step) {
            case SIMULATE -> {
                if (batchId == null) {
                    var result = etl.simulateEmptyDemo(actor);
                    batchId = result.batchId();
                    seeds = result.seedAddresses();
                }
            }
            case ALGORITHMS -> {
                if (batchId == null) {
                    throw SqlSupport.conflict("请先生成演示数据");
                }
                if (!calculated) {
                    algorithms.run();
                    calculated = true;
                }
            }
            case DETECT -> {
                if (!calculated) {
                    throw SqlSupport.conflict("请先计算图谱指标");
                }
                var status = taskId == null ? null : tasks.get(taskId).status();
                if (status == null || status == DetectionTaskService.Status.FAILED
                        || status == DetectionTaskService.Status.CANCELLED) {
                    Instant end = Instant.now();
                    taskId = tasks.create(new DetectionTaskService.Create("九大手法演示检测",
                            DetectionTaskService.TaskType.FULL, end.minus(3, ChronoUnit.DAYS), end, null, true), actor).id();
                }
            }
        }
        return Result.success(progress());
    }

    private Progress progress() {
        var task = taskId == null ? null : tasks.get(taskId);
        return new Progress(batchId, seeds, calculated, taskId, task == null ? null : task.status(),
                task == null ? null : task.hitCount());
    }
}
