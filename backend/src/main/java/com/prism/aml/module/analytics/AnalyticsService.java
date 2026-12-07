package com.prism.aml.module.analytics;

import com.prism.aml.common.SqlSupport;
import com.prism.aml.module.alert.AlertStore;
import com.prism.aml.module.alert.AlertStore.Alert;
import com.prism.aml.module.etl.LedgerData.Typology;
import com.prism.aml.module.graph.GraphStore;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class AnalyticsService {
    public enum Granularity {
        DAY,
        WEEK,
        MONTH
    }

    public record Amount(String currency, double amount) {}

    public record Wallet(
            String address, String chain, double riskScore, double pageRank, Long communityId) {}

    public record Radar(
            long pendingCount,
            long todayNewCount,
            long highRiskWalletCount,
            double trackedTotalAmount,
            List<Amount> trackedAmounts,
            Map<String, Long> typologyDistribution,
            List<Wallet> topRiskWallets,
            List<Alert> recentAlerts) {}

    public record Trend(LocalDate period, long total, long high, long medium, long low) {}

    public record RuleRank(long ruleId, String ruleCode, String ruleName, long hits) {}

    public record Funnel(
            long total,
            long handled,
            long pending,
            long confirmed,
            long falsePositive,
            long escalated,
            long closed,
            double handledRate) {}

    public record Community(
            long communityId, long memberCount, long highRiskCount, double averageRiskScore) {}

    public record Report(
            Granularity granularity,
            Instant startTime,
            Instant endTime,
            List<Trend> trend,
            Map<String, Long> riskCounts,
            Map<String, Double> riskShare,
            List<RuleRank> ruleRanking,
            Funnel dispositionFunnel,
            List<Community> communityRisk) {}

    private final JdbcTemplate jdbc;
    private final GraphStore graph;
    private final AlertStore alerts;

    public AnalyticsService(JdbcTemplate jdbc, GraphStore graph, AlertStore alerts) {
        this.jdbc = jdbc;
        this.graph = graph;
        this.alerts = alerts;
    }

    public Radar radar() {
        var counters =
                jdbc.queryForMap(
                        """
                SELECT COUNT(CASE WHEN status='PENDING' THEN 1 END) AS pending,
                       COUNT(CASE WHEN created_at>=UTC_DATE() AND created_at<UTC_DATE()+INTERVAL 1 DAY THEN 1 END) AS today
                FROM alert_record
                """);
        Map<String, Long> typologies = new LinkedHashMap<>();
        for (Typology type : Typology.values()) {
            typologies.put(type.name(), 0L);
        }
        jdbc.query(
                "SELECT typology,COUNT(*) AS hits FROM alert_record GROUP BY typology",
                row -> {
                    typologies.put(row.getString("typology"), row.getLong("hits"));
                });
        var recent =
                alerts.page(new AlertStore.Filters(null, null, null, null, null, null, null), 1, 10)
                        .records();
        return graph.read(
                tx -> {
                    long count =
                            tx.run("MATCH (w:Wallet {riskLevel:'HIGH'}) RETURN count(w) AS n")
                                    .single()
                                    .get("n")
                                    .asLong();
                    var amounts =
                            tx.run(
                                            """
                    MATCH ()-[r:TRANSFER]->() RETURN coalesce(r.currency,'UNKNOWN') AS currency,sum(r.amount) AS amount
                    ORDER BY currency
                    """)
                                    .list(
                                            row ->
                                                    new Amount(
                                                            row.get("currency").asString(),
                                                            row.get("amount").asDouble()));
                    var wallets =
                            tx.run(
                                            """
                    MATCH (w:Wallet {riskLevel:'HIGH'}) RETURN w.address AS address,w.chain AS chain,
                    w.riskScore AS score,coalesce(w.pageRank,0.0) AS rank,w.communityId AS communityId
                    ORDER BY score DESC,rank DESC,address LIMIT 10
                    """)
                                    .list(
                                            row ->
                                                    new Wallet(
                                                            row.get("address").asString(),
                                                            row.get("chain").asString(null),
                                                            row.get("score").asDouble(),
                                                            row.get("rank").asDouble(),
                                                            row.get("communityId").isNull()
                                                                    ? null
                                                                    : row.get("communityId")
                                                                            .asLong()));
                    return new Radar(
                            ((Number) counters.get("pending")).longValue(),
                            ((Number) counters.get("today")).longValue(),
                            count,
                            amounts.stream().mapToDouble(Amount::amount).sum(),
                            amounts,
                            typologies,
                            wallets,
                            recent);
                });
    }

    public Report report(Granularity granularity, Instant start, Instant end) {
        Instant until = end == null ? Instant.now() : end;
        Instant from =
                start == null
                        ? until.minus(29, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS)
                        : start;
        if (from.isAfter(until)
                || from.isBefore(Instant.EPOCH)
                || until.isAfter(Instant.parse("9999-12-31T23:59:59Z"))
                || ChronoUnit.DAYS.between(from, until) > 1827) {
            throw SqlSupport.bad("报表时间窗口无效或已超过五年");
        }
        Object[] arguments = {SqlSupport.utc(from), SqlSupport.utc(until)};
        Map<LocalDate, long[]> calendar = new TreeMap<>();
        LocalDate first = period(from.atZone(ZoneOffset.UTC).toLocalDate(), granularity);
        LocalDate last = period(until.atZone(ZoneOffset.UTC).toLocalDate(), granularity);
        for (LocalDate day = first; !day.isAfter(last); day = next(day, granularity)) {
            calendar.put(day, new long[3]);
        }
        var levels = new LinkedHashMap<String, Long>();
        for (AlertStore.RiskLevel value : AlertStore.RiskLevel.values()) {
            levels.put(value.name(), 0L);
        }
        var statuses = new LinkedHashMap<String, Long>();
        jdbc.query(
                """
                SELECT DATE(created_at) AS day,risk_level,status,COUNT(*) AS n
                FROM alert_record WHERE created_at BETWEEN ? AND ?
                GROUP BY DATE(created_at),risk_level,status
                """,
                row -> {
                    long count = row.getLong("n");
                    String level = row.getString("risk_level");
                    var bucket =
                            calendar.get(
                                    period(row.getObject("day", LocalDate.class), granularity));
                    bucket[AlertStore.RiskLevel.valueOf(level).ordinal()] += count;
                    levels.merge(level, count, Long::sum);
                    statuses.merge(row.getString("status"), count, Long::sum);
                },
                arguments);
        long total = levels.values().stream().mapToLong(Long::longValue).sum();
        long pending = statuses.getOrDefault("PENDING", 0L);
        var shares = new LinkedHashMap<String, Double>();
        levels.forEach((level, count) -> shares.put(level, ratio(count, total)));
        var funnel =
                new Funnel(
                        total,
                        total - pending,
                        pending,
                        statuses.getOrDefault("CONFIRMED", 0L),
                        statuses.getOrDefault("FALSE_POSITIVE", 0L),
                        statuses.getOrDefault("ESCALATED", 0L),
                        statuses.getOrDefault("CLOSED", 0L),
                        ratio(total - pending, total));
        var ranking =
                jdbc.query(
                        """
                SELECT r.id,r.rule_code,r.rule_name,COUNT(*) AS n FROM alert_record a JOIN risk_rule r ON r.id=a.rule_id
                WHERE a.created_at BETWEEN ? AND ? GROUP BY r.id,r.rule_code,r.rule_name ORDER BY n DESC,r.id
                """,
                        (r, i) ->
                                new RuleRank(
                                        r.getLong("id"),
                                        r.getString("rule_code"),
                                        r.getString("rule_name"),
                                        r.getLong("n")),
                        arguments);
        var involved =
                jdbc.queryForList(
                        """
                SELECT DISTINCT wallet_address FROM alert_record WHERE created_at BETWEEN ? AND ?
                """,
                        String.class,
                        arguments);
        var communities =
                involved.isEmpty()
                        ? List.<Community>of()
                        : graph.read(
                                tx ->
                                        tx.run(
                                                        """
                UNWIND $addresses AS address
                MATCH (hit:Wallet {address:address}) WHERE hit.communityId IS NOT NULL
                WITH DISTINCT hit.communityId AS id
                MATCH (w:Wallet {communityId:id})
                RETURN id,count(w) AS members,count(CASE WHEN w.riskLevel='HIGH' THEN 1 END) AS high,
                       avg(coalesce(w.riskScore,0.0)) AS average ORDER BY average DESC,id
                """,
                                                        Map.of("addresses", involved))
                                                .list(
                                                        row ->
                                                                new Community(
                                                                        row.get("id").asLong(),
                                                                        row.get("members").asLong(),
                                                                        row.get("high").asLong(),
                                                                        row.get("average")
                                                                                .asDouble())));
        List<Trend> trend = new ArrayList<>();
        calendar.forEach(
                (day, counts) ->
                        trend.add(
                                new Trend(
                                        day,
                                        counts[0] + counts[1] + counts[2],
                                        counts[2],
                                        counts[1],
                                        counts[0])));
        return new Report(
                granularity, from, until, trend, levels, shares, ranking, funnel, communities);
    }

    private LocalDate period(LocalDate day, Granularity granularity) {
        return switch (granularity) {
            case DAY -> day;
            case WEEK -> day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case MONTH -> day.withDayOfMonth(1);
        };
    }

    private LocalDate next(LocalDate day, Granularity granularity) {
        return switch (granularity) {
            case DAY -> day.plusDays(1);
            case WEEK -> day.plusWeeks(1);
            case MONTH -> day.plusMonths(1);
        };
    }

    private double ratio(long amount, long total) {
        return total == 0 ? 0 : (double) amount / total;
    }
}
