package com.prism.aml.module.rule;

import com.prism.aml.common.PageResult;
import com.prism.aml.common.Result;
import com.prism.aml.module.etl.LedgerData.Typology;
import com.prism.aml.module.graph.GraphProjectionUnit;
import com.prism.aml.module.rule.RuleStore.Rule;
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

import java.util.List;

@RestController
@RequestMapping("/api/rules")
public class RuleController {
    private static final String RISK = "hasRole('RISK_ADMIN') and hasPermission(null,";
    private static final String WRITE = RISK + "'rules:update')";
    private static final String EVALUATE = RISK + "'rules:effectiveness:view')";
    private static final String TAG_WRITE = RISK + "'tags:write')";

    public record Toggle(Boolean enabled) {}

    private final RuleStore rules;
    private final RuleEvaluation evaluation;
    private final DetectionTaskService tasks;
    private final TagDictionary tags;
    private final GraphProjectionUnit projection;

    public RuleController(
            RuleStore rules,
            RuleEvaluation evaluation,
            DetectionTaskService tasks,
            TagDictionary tags,
            GraphProjectionUnit projection) {
        this.rules = rules;
        this.evaluation = evaluation;
        this.tasks = tasks;
        this.tags = tags;
        this.projection = projection;
    }

    @GetMapping
    @PreAuthorize(RISK + "'rules:view')")
    public Result<PageResult<Rule>> list(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) Typology typology,
            @RequestParam(required = false) Boolean enabled,
            @RequestParam(required = false) @Size(max = 100) String q) {
        return Result.success(rules.list(page, size, typology, enabled, q));
    }

    @PostMapping
    @PreAuthorize(WRITE)
    @AuditLog("rule.create")
    public Result<Rule> create(@RequestBody RuleStore.Change input) {
        return Result.success(projection.change(false, () -> rules.save(null, input)));
    }

    @PutMapping("/{id}")
    @PreAuthorize(WRITE)
    @AuditLog("rule.update")
    public Result<Rule> update(
            @PathVariable @Positive long id, @RequestBody RuleStore.Change input) {
        return Result.success(projection.change(false, () -> rules.save(id, input)));
    }

    @PatchMapping("/{id}/toggle")
    @PreAuthorize(RISK + "'rules:toggle')")
    @AuditLog("rule.toggle")
    public Result<Rule> toggle(
            @PathVariable @Positive long id, @RequestBody(required = false) Toggle input) {
        return Result.success(
                projection.change(
                        false, () -> rules.toggle(id, input == null ? null : input.enabled())));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(WRITE)
    @AuditLog("rule.delete")
    public Result<Void> delete(@PathVariable @Positive long id) {
        return Result.success(
                projection.change(
                        false,
                        () -> {
                            rules.delete(id);
                            return null;
                        }));
    }

    @GetMapping("/evaluation")
    @PreAuthorize(EVALUATE)
    public Result<List<RuleEvaluation.Metrics>> evaluation() {
        return Result.success(evaluation.evaluate());
    }

    @PostMapping("/{id}/simulate-threshold")
    @PreAuthorize(EVALUATE)
    public Result<RuleEvaluation.Comparison> simulate(
            @PathVariable @Positive long id, @RequestBody RuleEvaluation.Trial input) {
        return Result.success(evaluation.simulate(id, input));
    }

    @PostMapping("/tasks")
    @PreAuthorize(RISK + "'tasks:start')")
    @AuditLog("rule.task.create")
    public Result<DetectionTaskService.Task> createTask(
            @Valid @RequestBody DetectionTaskService.Create input,
            @AuthenticationPrincipal RbacPrincipal user) {
        return Result.success(tasks.create(input, user.profile().userId()));
    }

    @GetMapping("/tasks")
    @PreAuthorize(RISK + "'tasks:view')")
    public Result<PageResult<DetectionTaskService.Task>> taskPage(
            @RequestParam(defaultValue = "1") @Min(1) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) DetectionTaskService.Status status,
            @RequestParam(required = false) DetectionTaskService.TaskType taskType) {
        return Result.success(tasks.page(page, size, status, taskType));
    }

    @GetMapping("/tasks/{id}")
    @PreAuthorize(RISK + "'tasks:view')")
    public Result<DetectionTaskService.Task> task(@PathVariable @Positive long id) {
        return Result.success(tasks.get(id));
    }

    @PostMapping("/tasks/{id}/cancel")
    @PreAuthorize(RISK + "'tasks:cancel')")
    @AuditLog("rule.task.cancel")
    public Result<DetectionTaskService.Task> cancel(@PathVariable @Positive long id) {
        return Result.success(tasks.cancel(id));
    }

    @GetMapping("/tags")
    @PreAuthorize(RISK + "'tags:view')")
    public Result<List<TagDictionary.Entry>> tags(
            @RequestParam(required = false) TagDictionary.Scope targetType,
            @RequestParam(required = false) Boolean enabled) {
        return Result.success(tags.list(targetType, enabled));
    }

    @PostMapping("/tags")
    @PreAuthorize(TAG_WRITE)
    @AuditLog("rule.tag.create")
    public Result<TagDictionary.Entry> addTag(@Valid @RequestBody TagDictionary.Change input) {
        return Result.success(tags.save(null, input));
    }

    @PutMapping("/tags/{id}")
    @PreAuthorize(TAG_WRITE)
    @AuditLog("rule.tag.update")
    public Result<TagDictionary.Entry> updateTag(
            @PathVariable @Positive long id, @Valid @RequestBody TagDictionary.Change input) {
        return Result.success(tags.save(id, input));
    }

    @DeleteMapping("/tags/{id}")
    @PreAuthorize(TAG_WRITE)
    @AuditLog("rule.tag.delete")
    public Result<Void> removeTag(@PathVariable @Positive long id) {
        tags.delete(id);
        return Result.success(null);
    }
}
