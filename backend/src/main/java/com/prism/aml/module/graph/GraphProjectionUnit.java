package com.prism.aml.module.graph;

import com.prism.aml.common.GraphWriteLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

@Service
public class GraphProjectionUnit {
    private static final String MARKER = "internal.graphProjection";
    private static final Logger LOGGER = LoggerFactory.getLogger(GraphProjectionUnit.class);
    private final GraphWriteLock lock;
    private final JdbcTemplate jdbc;
    private final GraphStore graph;
    private final GraphRiskProjection risk;
    private final GraphTagProjection tags;
    private final AnnotationStore annotations;
    private final TransactionTemplate mysql;

    public GraphProjectionUnit(
            GraphWriteLock lock,
            JdbcTemplate jdbc,
            GraphStore graph,
            GraphRiskProjection risk,
            GraphTagProjection tags,
            AnnotationStore annotations,
            @Qualifier("mysqlTransactionManager") PlatformTransactionManager manager) {
        this.lock = lock;
        this.jdbc = jdbc;
        this.graph = graph;
        this.risk = risk;
        this.tags = tags;
        this.annotations = annotations;
        this.mysql = new TransactionTemplate(manager);
    }

    public <T> T change(boolean rebuildTags, Supplier<T> action) {
        return lock.execute(() -> changeUnderLock(rebuildTags, action));
    }

    public <T> T changeUnderLock(boolean rebuildTags, Supplier<T> action) {
        recoverUnderLock();
        jdbc.update(
                """
                INSERT INTO sys_config (config_key, config_value) VALUES (?, ?)
                ON DUPLICATE KEY UPDATE config_value = VALUES(config_value)
                """,
                MARKER,
                rebuildTags ? "true" : "false");
        T result;
        try {
            result =
                    mysql.execute(
                            status -> {
                                T value = action.get();
                                project(rebuildTags);
                                return value;
                            });
        } catch (RuntimeException failure) {
            try {
                recoverUnderLock();
            } catch (RuntimeException repairFailure) {
                failure.addSuppressed(repairFailure);
            }
            throw failure;
        }
        try {
            clear();
        } catch (RuntimeException failure) {
            LOGGER.warn("图谱投影恢复标记将在下次写入时清理", failure);
        }
        return result;
    }

    public void recoverUnderLock() {
        for (Boolean rebuild :
                jdbc.query(
                        "SELECT config_value FROM sys_config WHERE config_key = ?",
                        (row, index) -> Boolean.parseBoolean(row.getString(1)),
                        MARKER)) {
            project(rebuild);
            clear();
        }
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverAtStartup() {
        try {
            lock.execute(
                    () -> {
                        recoverUnderLock();
                        return null;
                    });
        } catch (RuntimeException failure) {
            LOGGER.warn("图谱评分投影将在下一次写操作时恢复", failure);
        }
    }

    private void project(boolean rebuildTags) {
        var scores = risk.ruleScores();
        var projections = rebuildTags ? annotations.projections() : null;
        graph.write(
                tx -> {
                    if (rebuildTags) {
                        tags.rebuild(tx, projections);
                    }
                    risk.refreshAll(tx, scores);
                    return null;
                });
    }

    private void clear() {
        jdbc.update("DELETE FROM sys_config WHERE config_key = ?", MARKER);
    }
}
