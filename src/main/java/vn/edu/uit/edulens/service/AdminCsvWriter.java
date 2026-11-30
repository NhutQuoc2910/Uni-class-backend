package vn.edu.uit.edulens.service;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;

final class AdminCsvWriter {

    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final ZoneId VN_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter VN_DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")
            .withZone(VN_ZONE);

    private static final Set<Character> FORMULA_TRIGGERS = Set.of(
            '=', '+', '-', '@', '\t', '\r', '\n',
            '\uFF1D', // ＝
            '\uFF0B', // ＋
            '\uFF0D', // －
            '\uFF20', // ＠
            '\u2212', // −
            '\uFE63', // ﹣
            '\uFE66'  // ﹦
    );

    private AdminCsvWriter() {
    }

    static byte[] toCsvBytes(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        appendRow(sb, headers);
        for (List<String> row : rows) {
            appendRow(sb, row);
        }
        byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream(UTF8_BOM.length + body.length);
        out.writeBytes(UTF8_BOM);
        out.writeBytes(body);
        return out.toByteArray();
    }

    static String rawText(String value) {
        return value == null ? "" : value;
    }

    static String formulaSafe(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        return startsWithFormulaTrigger(value) ? "'" + value : value;
    }

    static String formatInstant(Instant value) {
        return value == null ? "" : VN_DATE_TIME.format(value);
    }

    static String formatPercent(Double value) {
        return value == null ? "" : value + "%";
    }

    static String formatDecimal(Double value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static boolean startsWithFormulaTrigger(String value) {
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (isFormulaChar(ch)) {
                return true;
            }
            if (!isSkippableLeadingChar(ch)) {
                return false;
            }
        }
        return false;
    }

    private static boolean isSkippableLeadingChar(char ch) {
        return ch != '\t' && ch != '\r' && ch != '\n'
                && (ch < 0x20 || ch == 0x7F || Character.isWhitespace(ch) || Character.isSpaceChar(ch));
    }

    private static boolean isFormulaChar(char ch) {
        if (FORMULA_TRIGGERS.contains(ch)) {
            return true;
        }
        String normalized = Normalizer.normalize(String.valueOf(ch), Normalizer.Form.NFKC);
        return !normalized.isEmpty() && FORMULA_TRIGGERS.contains(normalized.charAt(0));
    }

    private static void appendRow(StringBuilder sb, List<String> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            appendEscapedCell(sb, cells.get(i));
        }
        sb.append("\r\n");
    }

    private static void appendEscapedCell(StringBuilder sb, String raw) {
        String cell = raw == null ? "" : raw;
        boolean needsQuotes = cell.indexOf(',') >= 0
                || cell.indexOf('"') >= 0
                || cell.indexOf('\r') >= 0
                || cell.indexOf('\n') >= 0;
        if (!needsQuotes) {
            sb.append(cell);
            return;
        }
        sb.append('"');
        for (int i = 0; i < cell.length(); i++) {
            char ch = cell.charAt(i);
            if (ch == '"') {
                sb.append("\"\"");
            } else {
                sb.append(ch);
            }
        }
        sb.append('"');
    }
}
