package com.prism.aml.module.omni;

import com.prism.aml.common.Result;
import com.prism.aml.module.etl.ChainIdentifiers;
import com.prism.aml.module.graph.GraphStore;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/omni")
public class OmniController {

    public record AddressHit(String address, String chain, String riskLevel, double riskScore) {
    }

    public record TransferHit(String txHash, String fromAddress, String toAddress, String chain, long timestamp) {
    }

    public record LabelHit(long id, String targetType, String targetValue, String tagCode, String tagName, String note) {
    }

    public record CaseHit(String caseNo, String title, String typology, String status) {
    }

    public record SearchResults(List<AddressHit> addresses, List<TransferHit> transactions, List<LabelHit> labels,
                                List<CaseHit> cases) {
    }

    private final GraphStore graph;
    private final JdbcTemplate jdbc;

    public OmniController(GraphStore graph, JdbcTemplate jdbc) {
        this.graph = graph;
        this.jdbc = jdbc;
    }

    @GetMapping("/search")
    @PreAuthorize("hasAnyRole('ANALYST', 'RISK_ADMIN') and hasPermission(null, 'omni:search')")
    public Result<SearchResults> search(@RequestParam @NotBlank @Size(max = 180) String q) {
        String keyword = q.strip();
        String prefix = keyword.matches("(?i)0x[0-9a-f]*") || keyword.regionMatches(true, 0, "bc1", 0, 3)
                ? keyword.toLowerCase(Locale.ROOT) : ChainIdentifiers.lookupAddress(keyword);
        var graphHits = graph.read(tx -> {
            var addresses = tx.run("""
                    MATCH (w:Wallet) WHERE w.address STARTS WITH $prefix
                    RETURN w.address AS address, w.chain AS chain, w.riskLevel AS riskLevel, w.riskScore AS riskScore
                    ORDER BY (w.address = $prefix) DESC, w.address LIMIT 5
                    """, Map.of("prefix", prefix)).list(row -> new AddressHit(row.get("address").asString(),
                    row.get("chain").asString(null), row.get("riskLevel").asString("LOW"), row.get("riskScore").asDouble(0)));
            var transfers = tx.run("""
                    MATCH (a:Wallet)-[r:TRANSFER]->(b:Wallet) WHERE r.txHash STARTS WITH $prefix
                    RETURN r.txHash AS hash, a.address AS source, b.address AS target, r.chain AS chain, r.timestamp AS time
                    ORDER BY (r.txHash = $prefix) DESC, r.txHash LIMIT 5
                    """, Map.of("prefix", ChainIdentifiers.hashPrefix(keyword))).list(row -> new TransferHit(
                    row.get("hash").asString(), row.get("source").asString(), row.get("target").asString(),
                    row.get("chain").asString(null), row.get("time").asLong(0)));
            return new SearchResults(addresses, transfers, List.of(), List.of());
        });
        String asciiCode = keyword.chars().allMatch(character -> character < 128)
                ? keyword.toUpperCase(Locale.ROOT) : null;
        var labels = jdbc.query("""
                SELECT a.id, a.target_type, a.target_value, t.tag_code, t.tag_name, a.note
                FROM address_annotation a LEFT JOIN tag_dict t ON a.tag_id = t.id
                WHERE LOCATE(?, t.tag_code) > 0 OR LOCATE(?, t.tag_name) > 0 OR LOCATE(?, a.note) > 0
                ORDER BY (t.tag_code = ? OR t.tag_name = ?) DESC, a.updated_at DESC, a.id DESC LIMIT 5
                """, (row, index) -> new LabelHit(row.getLong("id"), row.getString("target_type"), row.getString("target_value"),
                row.getString("tag_code"), row.getString("tag_name"), row.getString("note")),
                asciiCode, keyword, keyword, asciiCode, keyword);
        var cases = jdbc.query("""
                SELECT case_no, title, typology, status FROM case_info
                WHERE LOCATE(?, case_no) = 1 OR LOCATE(?, title) > 0
                ORDER BY (case_no = ?) DESC, updated_at DESC, id DESC LIMIT 5
                """, (row, index) -> new CaseHit(row.getString("case_no"), row.getString("title"),
                row.getString("typology"), row.getString("status")),
                asciiCode, keyword, asciiCode);
        return Result.success(new SearchResults(graphHits.addresses(), graphHits.transactions(), labels, cases));
    }
}
