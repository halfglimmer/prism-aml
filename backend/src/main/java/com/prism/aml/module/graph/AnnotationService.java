package com.prism.aml.module.graph;

import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.module.etl.ChainIdentifiers;
import com.prism.aml.module.etl.EtlService;
import com.prism.aml.module.graph.AnnotationStore.Annotation;
import com.prism.aml.module.graph.AnnotationStore.Target;
import com.prism.aml.module.graph.AnnotationStore.TargetType;
import com.prism.aml.security.RbacPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.function.Supplier;

@Service
public class AnnotationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(AnnotationService.class);
    private final GraphWriteLock lock;
    private final AnnotationStore annotations;
    private final GraphTagProjection tags;
    private final EtlService etl;
    private final TransactionTemplate mysql;

    public AnnotationService(GraphWriteLock lock, AnnotationStore annotations, GraphTagProjection tags, EtlService etl,
                             @Qualifier("mysqlTransactionManager") PlatformTransactionManager manager) {
        this.lock = lock;
        this.annotations = annotations;
        this.tags = tags;
        this.etl = etl;
        this.mysql = new TransactionTemplate(manager);
    }

    public Annotation upsert(TargetType type, String value, String tag, String note, BigDecimal weight, RbacPrincipal user) {
        requirePermission(type, user);
        Target target;
        try {
            target = new Target(type, type == TargetType.ADDRESS ? ChainIdentifiers.lookupAddress(value)
                    : ChainIdentifiers.hash(value.strip()));
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage());
        }
        String code = blankToNull(tag);
        String comment = blankToNull(note);
        if (code == null && comment == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请填写标签或研判备注");
        }
        return lock.execute(() -> {
            etl.recoverPendingUnderLock();
            tags.recoverDirtyUnderLock();
            return change(target, true, () -> annotations.upsert(target, code, comment, weight, user.profile().userId()));
        });
    }

    public void delete(long id, RbacPrincipal user) {
        lock.execute(() -> {
            etl.recoverPendingUnderLock();
            tags.recoverDirtyUnderLock();
            Annotation annotation = annotations.find(id)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "标注不存在"));
            requirePermission(annotation.targetType(), user);
            return change(annotation.target(), false, () -> {
                annotations.delete(id);
                return null;
            });
        });
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverAtStartup() {
        try {
            if (tags.hasDirtyTargets()) {
                lock.execute(() -> {
                    tags.recoverDirtyUnderLock();
                    return null;
                });
            }
        } catch (RuntimeException exception) {
            LOGGER.warn("标注投影恢复将在下次标注或图谱维护时重试", exception);
        }
    }

    private <T> T change(Target target, boolean requireTarget, Supplier<T> mutation) {
        boolean exists = tags.markDirty(target);
        if (requireTarget && !exists) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "图谱中未找到标注目标");
        }
        T result;
        try {
            result = mysql.execute(status -> {
                T changed = mutation.get();
                if (exists) {
                    tags.refresh(target, false);
                }
                return changed;
            });
        } catch (RuntimeException failure) {
            if (exists) {
                try {
                    tags.refresh(target, true);
                } catch (RuntimeException repairFailure) {
                    failure.addSuppressed(repairFailure);
                }
            }
            throw failure;
        }
        if (exists) {
            try {
                tags.clearDirty(target);
            } catch (RuntimeException cleanupFailure) {
                LOGGER.warn("标注已同步，待清理图谱恢复标记", cleanupFailure);
            }
        }
        return result;
    }

    private void requirePermission(TargetType type, RbacPrincipal user) {
        String permission = type == TargetType.ADDRESS ? "annotation:address:write" : "annotation:transaction:write";
        if (!user.profile().permissions().contains(permission)) {
            throw new AccessDeniedException("没有该类型的标注权限");
        }
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
