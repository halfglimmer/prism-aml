package com.prism.aml.common;

import org.apache.commons.csv.CSVFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class ReportFile {
    private ReportFile() {}

    public static ResponseEntity<byte[]> csv(String filename, List<? extends List<?>> rows) {
        var output = new StringWriter();
        try (var printer = CSVFormat.DEFAULT.print(output)) {
            for (List<?> row : rows) {
                printer.printRecord(row.stream().map(ReportFile::safeCell).toList());
            }
        } catch (IOException exception) {
            throw new IllegalStateException("无法生成 CSV", exception);
        }
        return download(filename, "text/csv", "\ufeff" + output);
    }

    public static ResponseEntity<byte[]> download(String filename, String mediaType, String text) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(mediaType + ";charset=UTF-8"))
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(filename, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(text.getBytes(StandardCharsets.UTF_8));
    }

    private static Object safeCell(Object cell) {
        if (cell instanceof String text && !text.isEmpty()) {
            String trimmed = text.stripLeading();
            if ("\t\r\n".indexOf(text.charAt(0)) >= 0
                    || (!trimmed.isEmpty() && "=+-@".indexOf(trimmed.charAt(0)) >= 0)) {
                return "'" + text;
            }
        }
        return cell;
    }
}
