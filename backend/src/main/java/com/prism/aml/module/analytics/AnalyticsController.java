package com.prism.aml.module.analytics;

import com.prism.aml.common.ReportFile;
import com.prism.aml.common.Result;

import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {
    public enum Format {
        CSV,
        MARKDOWN,
        MD
    }

    private final AnalyticsService service;

    public AnalyticsController(AnalyticsService service) {
        this.service = service;
    }

    @GetMapping("/radar")
    @PreAuthorize("hasRole('ANALYST') and hasPermission(null,'radar:workbench:view')")
    public Result<AnalyticsService.Radar> radar() {
        return Result.success(service.radar());
    }

    @GetMapping("/reports")
    @PreAuthorize(
            "(hasRole('ANALYST') and hasPermission(null,'analytics:analyst:view')) or "
                    + "(hasRole('RISK_ADMIN') and hasPermission(null,'analytics:risk:view'))")
    public Result<AnalyticsService.Report> report(
            @RequestParam(defaultValue = "DAY") AnalyticsService.Granularity granularity,
            @RequestParam(required = false) Instant startTime,
            @RequestParam(required = false) Instant endTime) {
        return Result.success(service.report(granularity, startTime, endTime));
    }

    @GetMapping("/reports/export")
    @PreAuthorize(
            "(hasRole('ANALYST') and hasPermission(null,'analytics:analyst:export')) or "
                    + "(hasRole('RISK_ADMIN') and hasPermission(null,'analytics:risk:export'))")
    public ResponseEntity<byte[]> export(
            @RequestParam(defaultValue = "DAY") AnalyticsService.Granularity granularity,
            @RequestParam(defaultValue = "CSV") Format format,
            @RequestParam(required = false) Instant startTime,
            @RequestParam(required = false) Instant endTime) {
        var report = service.report(granularity, startTime, endTime);
        var rows = rows(report);
        if (format == Format.CSV) {
            var fileRows = new ArrayList<List<?>>();
            fileRows.add(List.of("section", "key", "metric", "value"));
            fileRows.addAll(rows);
            return ReportFile.csv("prism-risk-report.csv", fileRows);
        }
        var text =
                new StringBuilder("# Prism AML 风险统计报告\n\n")
                        .append(report.startTime())
                        .append(" 至 ")
                        .append(report.endTime())
                        .append("\n\n| 分类 | 项目 | 指标 | 值 |\n| --- | --- | --- | --- |\n");
        for (var row : rows) {
            text.append("| ")
                    .append(String.join(" | ", row.stream().map(this::markdown).toList()))
                    .append(" |\n");
        }
        return ReportFile.download("prism-risk-report.md", "text/markdown", text.toString());
    }

    private List<List<?>> rows(AnalyticsService.Report report) {
        var result = new ArrayList<List<?>>();
        for (var item : report.trend()) {
            result.add(List.of("trend", item.period(), "total", item.total()));
            result.add(List.of("trend", item.period(), "high", item.high()));
            result.add(List.of("trend", item.period(), "medium", item.medium()));
            result.add(List.of("trend", item.period(), "low", item.low()));
        }
        report.riskCounts()
                .forEach((key, value) -> result.add(List.of("risk", key, "count", value)));
        report.riskShare()
                .forEach((key, value) -> result.add(List.of("risk", key, "share", value)));
        report.ruleRanking()
                .forEach(item -> result.add(List.of("rule", item.ruleCode(), "hits", item.hits())));
        var funnel = report.dispositionFunnel();
        result.add(List.of("disposition", "ALL", "total", funnel.total()));
        result.add(List.of("disposition", "ALL", "handledRate", funnel.handledRate()));
        result.add(List.of("disposition", "ALL", "handled", funnel.handled()));
        result.add(List.of("disposition", "PENDING", "count", funnel.pending()));
        result.add(List.of("disposition", "CONFIRMED", "count", funnel.confirmed()));
        result.add(List.of("disposition", "FALSE_POSITIVE", "count", funnel.falsePositive()));
        result.add(List.of("disposition", "ESCALATED", "count", funnel.escalated()));
        result.add(List.of("disposition", "CLOSED", "count", funnel.closed()));
        for (var item : report.communityRisk()) {
            result.add(List.of("community", item.communityId(), "members", item.memberCount()));
            result.add(
                    List.of(
                            "community",
                            item.communityId(),
                            "highRiskWallets",
                            item.highRiskCount()));
            result.add(
                    List.of(
                            "community",
                            item.communityId(),
                            "averageRisk",
                            item.averageRiskScore()));
        }
        return result;
    }

    private String markdown(Object value) {
        return value.toString().replace("|", "\\|").replace("\n", " ").replace("\r", " ");
    }
}
