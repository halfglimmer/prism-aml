package com.prism.aml.module.etl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.prism.aml.module.etl.LedgerData.Input;
import com.prism.aml.module.etl.LedgerData.RejectedRow;
import com.prism.aml.module.etl.LedgerData.Transfer;
import org.apache.commons.csv.CSVFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PushbackReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

@Component
public class LedgerFileReader {

    private static final int MAX_ROWS = 20_000;
    private static final List<String> REQUIRED = List.of("txHash", "fromAddress", "toAddress", "chain",
            "amount", "currency", "timestamp");
    private final ObjectMapper json;

    public LedgerFileReader(ObjectMapper json) {
        this.json = json;
    }

    public Input read(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null || file.isEmpty()) {
            throw badRequest("请选择非空 CSV 或 JSON 文件");
        }

        Rows rows = new Rows();
        try (var reader = new PushbackReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8), 1)) {
            int first = reader.read();
            if (first != 0xfeff && first != -1) {
                reader.unread(first);
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".csv")) {
                readCsv(reader, rows);
            } else if (lower.endsWith(".json")) {
                readJson(reader, rows);
            } else {
                throw badRequest("仅支持 CSV 或 JSON 流水文件");
            }
        } catch (IOException | IllegalStateException exception) {
            throw badRequest("无法解析上传文件");
        }
        if (rows.count == 0) {
            throw badRequest("文件中没有交易流水");
        }
        return new Input(rows.count, rows.transfers, rows.rejected);
    }

    private void readCsv(PushbackReader reader, Rows rows) throws IOException {
        var format = CSVFormat.DEFAULT.builder().setHeader().setSkipHeaderRecord(true).build();
        try (var parser = format.parse(reader)) {
            if (!parser.getHeaderMap().keySet().containsAll(REQUIRED)) {
                throw badRequest("CSV 缺少必要表头");
            }
            boolean gasFeePresent = parser.getHeaderMap().containsKey("gasFee");
            for (var record : parser) {
                if (!record.isConsistent()) {
                    rows.add(field -> {
                        if (field.equals("txHash") && record.isSet("txHash")) {
                            return record.get("txHash");
                        }
                        throw new IllegalArgumentException("CSV 列数与表头不一致");
                    });
                    continue;
                }
                rows.add(field -> field.equals("gasFee") && !gasFeePresent ? "" : record.get(field));
            }
        } catch (IllegalArgumentException exception) {
            throw badRequest("CSV 表头格式错误");
        }
    }

    private void readJson(PushbackReader reader, Rows rows) throws IOException {
        try (var parser = json.createParser(reader)) {
            if (parser.nextToken() != com.fasterxml.jackson.core.JsonToken.START_ARRAY) {
                throw badRequest("JSON 文件顶层必须是交易数组");
            }
            while (parser.nextToken() != com.fasterxml.jackson.core.JsonToken.END_ARRAY) {
                if (parser.currentToken() == null) {
                    throw badRequest("JSON 数组未结束");
                }
                JsonNode record = json.readTree(parser);
                rows.add(field -> record.path(field).asText(""));
            }
            if (parser.nextToken() != null) {
                throw badRequest("JSON 数组后包含多余内容");
            }
        }
    }

    private static class Rows {
        private final List<Transfer> transfers = new ArrayList<>();
        private final List<RejectedRow> rejected = new ArrayList<>();
        private int count;

        void add(Function<String, String> value) {
            if (++count > MAX_ROWS) {
                throw badRequest("单个文件最多包含 " + MAX_ROWS + " 行交易");
            }
            String hash = "";
            try {
                hash = value.apply("txHash").strip();
                String chain = value.apply("chain").strip().toUpperCase(Locale.ROOT);
                String from = ChainIdentifiers.address(chain, value.apply("fromAddress").strip());
                String to = ChainIdentifiers.address(chain, value.apply("toAddress").strip());
                String currency = value.apply("currency").strip().toUpperCase(Locale.ROOT);
                if (!currency.matches("[A-Z0-9][A-Z0-9._-]{0,15}")) {
                    throw new IllegalArgumentException("无效的币种代码");
                }
                double amount = decimal(value.apply("amount"), true);
                String fee = value.apply("gasFee").strip();
                transfers.add(new Transfer(ChainIdentifiers.hash(hash), from, to, chain, amount, currency,
                        timestamp(value.apply("timestamp").strip()), fee.isEmpty() ? 0 : decimal(fee, false)));
            } catch (IllegalArgumentException exception) {
                rejected.add(new RejectedRow(count, hash.substring(0, Math.min(hash.length(), 128)),
                        exception instanceof NumberFormatException ? "金额或手续费不是有效数字" : exception.getMessage()));
            }
        }
    }

    private static double decimal(String raw, boolean positive) {
        var value = new BigDecimal(raw.strip()).stripTrailingZeros();
        if ((positive && value.signum() <= 0) || value.signum() < 0
                || value.scale() > 18 || (long) value.precision() - value.scale() > 20) {
            throw new IllegalArgumentException(positive ? "金额须为正数且符合精度范围" : "手续费须为非负数且符合精度范围");
        }
        return value.doubleValue();
    }

    private static long timestamp(String value) {
        try {
            long millis = value.matches("[0-9]+") ? Long.parseLong(value) : Instant.parse(value).toEpochMilli();
            if (millis > 0 && millis <= 253402300799999L) {
                return millis;
            }
        } catch (DateTimeParseException | NumberFormatException | ArithmeticException ignored) {
            // Report a row-local validation failure below.
        }
        throw new IllegalArgumentException("时间须为正的毫秒时间戳或 ISO-8601 时间");
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
