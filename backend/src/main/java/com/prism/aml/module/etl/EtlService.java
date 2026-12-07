package com.prism.aml.module.etl;

import com.prism.aml.common.GraphWriteLock;
import com.prism.aml.module.etl.BatchStore.Batch;
import com.prism.aml.module.etl.BatchStore.Quality;
import com.prism.aml.module.etl.LedgerData.Bridge;
import com.prism.aml.module.etl.LedgerData.Input;
import com.prism.aml.module.etl.LedgerData.Transfer;
import com.prism.aml.module.etl.LedgerData.Typology;
import com.prism.aml.module.graph.AnnotationStore;
import com.prism.aml.module.graph.GraphIngestion;
import com.prism.aml.module.graph.GraphTagProjection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class EtlService {

    private static final Logger LOGGER = LoggerFactory.getLogger(EtlService.class);
    private final GraphWriteLock writeLock;
    private final GraphIngestion graph;
    private final GraphTagProjection tagProjection;
    private final AnnotationStore annotations;
    private final BatchStore batches;
    private final LedgerFileReader reader;
    private final SimulationGenerator simulator;
    private final TransactionTemplate mysql;

    public EtlService(GraphWriteLock writeLock, GraphIngestion graph, GraphTagProjection tagProjection,
                      AnnotationStore annotations, BatchStore batches,
                      LedgerFileReader reader, SimulationGenerator simulator,
                      @Qualifier("mysqlTransactionManager") PlatformTransactionManager transactionManager) {
        this.writeLock = writeLock;
        this.graph = graph;
        this.tagProjection = tagProjection;
        this.annotations = annotations;
        this.batches = batches;
        this.reader = reader;
        this.simulator = simulator;
        this.mysql = new TransactionTemplate(transactionManager);
    }

    public record ImportResult(String batchId, String status, Quality qualityReport, Map<Typology, String> seedAddresses) {
    }

    public ImportResult simulate(Integer noiseCount, List<Typology> typologies, long actor) {
        return simulate(noiseCount, typologies, actor, false);
    }

    public ImportResult simulateEmptyDemo(long actor) {
        return simulate(null, null, actor, true);
    }

    private ImportResult simulate(Integer noiseCount, List<Typology> typologies, long actor, boolean requireEmpty) {
        UUID namespace = UUID.randomUUID();
        int count = noiseCount == null ? 300 : noiseCount;
        List<Typology> selected = typologies == null ? Arrays.asList(Typology.values())
                : typologies.stream().distinct().toList();
        if (count == 0 && selected.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "仿真批次必须至少包含一笔交易");
        }
        var simulation = simulator.generate(namespace, count, selected);
        return writeLock.execute(() -> {
            if (requireEmpty && graph.hasWallets()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "仅可在空图谱中初始化演示数据");
            }
            return persist(batchNumber(namespace), null, "SIMULATION",
                    new Input(simulation.transfers().size(), simulation.transfers(), List.of()), simulation.bridges(),
                    simulation.labels(), simulation.seedAddresses(), actor);
        });
    }

    public ImportResult upload(MultipartFile file, long actor) {
        Input input = reader.read(file);
        String original = file.getOriginalFilename().replace('\\', '/');
        String fileName = original.substring(original.lastIndexOf('/') + 1);
        return writeLock.execute(() -> persist(batchNumber(UUID.randomUUID()),
                fileName.substring(0, Math.min(fileName.length(), 255)), "FILE", input,
                List.of(), Map.of(), Map.of(), actor));
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverAtStartup() {
        try {
            if (!batches.unfinished().isEmpty()) {
                writeLock.execute(() -> {
                    recoverPendingUnderLock();
                    return null;
                });
            }
        } catch (RuntimeException exception) {
            LOGGER.warn("导入批次恢复将在下次图谱维护或导入时重试", exception);
        }
    }

    public void recoverPendingUnderLock() {
        for (Batch batch : batches.unfinished()) {
            settle(batch);
        }
    }

    private ImportResult persist(String batchId, String fileName, String source, Input input, List<Bridge> bridges,
                                 Map<String, List<String>> labels, Map<Typology, String> seeds, long actor) {
        recoverPendingUnderLock();
        tagProjection.recoverDirtyUnderLock();
        var unique = new LinkedHashMap<String, Transfer>();
        input.transfers().forEach(transfer -> unique.putIfAbsent(transfer.txHash(), transfer));
        if (!unique.isEmpty()) {
            graph.existingHashes(unique.keySet()).forEach(unique::remove);
        }
        var pending = List.copyOf(unique.values());
        int invalid = input.rejectedRows().size();
        double qualityScore = Math.round((input.totalCount() - invalid) * 10_000.0 / input.totalCount()) / 100.0;
        var quality = new Quality(input.totalCount(), pending.size(), input.transfers().size() - pending.size(),
                invalid, qualityScore, input.rejectedRows());
        var tagStates = labels.isEmpty() ? Map.<String, AnnotationStore.TagState>of() : annotations.previewSimulationTags(labels);

        // The committed MySQL batch records the expected result before the single Neo4j transaction.
        batches.prepare(batchId, fileName, source, quality, actor);
        if (!pending.isEmpty()) {
            try {
                graph.writeBatch(batchId, pending, bridges, labels, tagStates);
            } catch (RuntimeException failure) {
                // A lost commit response can still represent a successful Neo4j transaction.
                try {
                    if (settle(batches.get(batchId))) {
                        return new ImportResult(batchId, "SUCCEEDED", quality, seeds);
                    }
                } catch (RuntimeException settlementFailure) {
                    failure.addSuppressed(settlementFailure);
                }
                throw failure;
            }
        }
        finish(batchId, labels, actor);
        return new ImportResult(batchId, "SUCCEEDED", quality, seeds);
    }

    private boolean settle(Batch batch) {
        int expected = batch.qualityReport().successCount();
        if (expected == 0) {
            finish(batch.batchId(), Map.of(), batch.createdBy());
            return true;
        }
        long persisted = graph.persistedTransfers(batch.batchId());
        if (persisted == 0) {
            batches.finish(batch.batchId(), false);
            return false;
        }
        if (persisted != expected) {
            throw new IllegalStateException("无法核对导入批次 " + batch.batchId() + " 的图谱写入结果");
        }
        var labels = "SIMULATION".equals(batch.sourceType()) ? graph.simulationLabels(batch.batchId())
                : Map.<String, List<String>>of();
        if (!labels.isEmpty()) {
            graph.restoreSimulationTags(batch.batchId(), labels, annotations.previewSimulationTags(labels));
        }
        finish(batch.batchId(), labels, batch.createdBy());
        return true;
    }

    private void finish(String batchId, Map<String, List<String>> labels, Long actor) {
        mysql.executeWithoutResult(status -> {
            annotations.insertSimulationTags(labels, actor);
            batches.finish(batchId, true);
        });
    }

    private String batchNumber(UUID namespace) {
        return "B-" + namespace.toString().replace("-", "");
    }
}
