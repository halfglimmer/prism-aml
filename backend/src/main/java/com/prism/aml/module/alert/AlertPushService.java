package com.prism.aml.module.alert;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.prism.aml.module.alert.AlertStore.Alert;
import com.prism.aml.module.alert.AlertStore.RiskLevel;
import com.prism.aml.module.alert.AlertStore.Status;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Service
public class AlertPushService {
    public static final String DESTINATION = "/topic/alerts";
    private static final int PUSH_PATH_LIMIT = 10;
    private static final Logger LOGGER = LoggerFactory.getLogger(AlertPushService.class);
    private final SimpMessagingTemplate broker;

    public AlertPushService(SimpMessagingTemplate broker) {
        this.broker = broker;
    }

    public void publish(List<Alert> alerts) {
        for (Alert alert : alerts) {
            if (alert.riskLevel() != RiskLevel.LOW) {
                try {
                    broker.convertAndSend(DESTINATION, pushView(alert));
                } catch (RuntimeException exception) {
                    LOGGER.warn("实时预警发送失败，预警号 {}", alert.alertNo(), exception);
                }
            }
        }
    }

    private Alert pushView(Alert alert) {
        if (!(alert.evidenceJson() instanceof ObjectNode original)) {
            return alert;
        }
        ObjectNode evidence = original.deepCopy();
        boolean pathTrimmed = capEvidence(evidence, "path", PUSH_PATH_LIMIT);
        boolean hashesTrimmed = capEvidence(evidence, "txHashes", PUSH_PATH_LIMIT);
        boolean addressesTrimmed = capEvidence(evidence, "addresses", PUSH_PATH_LIMIT * 2);
        if (pathTrimmed || hashesTrimmed || addressesTrimmed) {
            evidence.put("truncated", true);
        }
        return new Alert(
                alert.id(),
                alert.alertNo(),
                alert.walletAddress(),
                alert.txHash(),
                alert.ruleId(),
                alert.ruleCode(),
                alert.typology(),
                alert.riskScore(),
                alert.riskLevel(),
                evidence,
                alert.status(),
                alert.assigneeId(),
                alert.reviewComment(),
                alert.createdAt(),
                alert.updatedAt());
    }

    private boolean capEvidence(ObjectNode evidence, String field, int maximum) {
        var entries = evidence.path(field);
        if (!entries.isArray() || entries.size() <= maximum) {
            return false;
        }
        var preview = JsonNodeFactory.instance.arrayNode();
        for (int i = 0; i < maximum; i++) {
            preview.add(entries.get(i));
        }
        evidence.put(field + "Count", entries.size());
        evidence.set(field, preview);
        return true;
    }

    public Alert test() {
        var evidence = JsonNodeFactory.instance.objectNode();
        evidence.put("test", true);
        evidence.putArray("addresses");
        evidence.putArray("txHashes");
        evidence.putArray("path");
        evidence.putObject("actual").put("message", "Prism AML WebSocket 联调");
        evidence.putObject("thresholds");
        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        var alert =
                new Alert(
                        0,
                        "TEST-" + UUID.randomUUID().toString().substring(0, 8),
                        null,
                        null,
                        0,
                        null,
                        null,
                        65,
                        RiskLevel.MEDIUM,
                        evidence,
                        Status.PENDING,
                        null,
                        null,
                        now,
                        now);
        broker.convertAndSend(DESTINATION, alert);
        return alert;
    }
}
