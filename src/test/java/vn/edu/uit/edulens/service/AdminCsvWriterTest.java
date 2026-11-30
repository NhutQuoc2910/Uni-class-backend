package vn.edu.uit.edulens.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AdminCsvWriterTest {

    @Test
    void writesUtf8BomCrlfEscapedQuotesAndRawLeadingZeroCodes() {
        byte[] bytes = AdminCsvWriter.toCsvBytes(
                List.of("MSSV", "Họ và tên", "Ghi chú", "Ngày tạo"),
                List.of(
                        List.of(
                                AdminCsvWriter.rawText("00123456"),
                                AdminCsvWriter.formulaSafe("Nguyễn \"Quốc\" Bảo"),
                                AdminCsvWriter.formulaSafe("Lớp CNTT, Nhóm 1\nGhi chú"),
                                AdminCsvWriter.formatInstant(Instant.parse("2026-11-30T14:05:00Z"))
                        ),
                        List.of(
                                AdminCsvWriter.rawText(null),
                                AdminCsvWriter.formulaSafe("Trần Thị Hoa"),
                                AdminCsvWriter.formatPercent(null),
                                AdminCsvWriter.formatPercent(85.5)
                        )
                )
        );

        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        assertThat(bytes[1]).isEqualTo((byte) 0xBB);
        assertThat(bytes[2]).isEqualTo((byte) 0xBF);

        String content = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(content).contains("\r\n");
        assertThat(content).startsWith("MSSV,Họ và tên,Ghi chú,Ngày tạo\r\n");
        assertThat(content).contains("00123456,\"Nguyễn \"\"Quốc\"\" Bảo\",\"Lớp CNTT, Nhóm 1\nGhi chú\",30/11/2026 21:05\r\n");
        assertThat(content).contains(",Trần Thị Hoa,,85.5%\r\n");
        assertThat(content).doesNotContain("=\"00123456\"");
    }

    @Test
    void neutralizesAsciiNewlineLeadingWhitespaceAndUnicodeFormulaTriggers() {
        byte[] bytes = AdminCsvWriter.toCsvBytes(
                List.of("Payload", "Kết quả"),
                List.of(
                        List.of(AdminCsvWriter.formulaSafe("=1+1"), AdminCsvWriter.formulaSafe("+1+1")),
                        List.of(AdminCsvWriter.formulaSafe("-1+1"), AdminCsvWriter.formulaSafe("@SUM(1,1)")),
                        List.of(AdminCsvWriter.formulaSafe("\t=1+1"), AdminCsvWriter.formulaSafe("\r=1+1")),
                        List.of(AdminCsvWriter.formulaSafe("\n=1+1"), AdminCsvWriter.formulaSafe("  =CMD()")),
                        List.of(AdminCsvWriter.formulaSafe("\uFF1D1+1"), AdminCsvWriter.formulaSafe("\uFF0B1+1")),
                        List.of(AdminCsvWriter.formulaSafe("\uFF0D1+1"), AdminCsvWriter.formulaSafe("\uFF20SUM(1,1)")),
                        List.of(AdminCsvWriter.formulaSafe("\u22121+1"), AdminCsvWriter.formulaSafe("\uFE631+1")),
                        List.of(AdminCsvWriter.formulaSafe("\uFE661+1"), AdminCsvWriter.formulaSafe("An toàn bình thường"))
                )
        );

        String content = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(content).contains("'=1+1,'+1+1\r\n");
        assertThat(content).contains("'-1+1,\"'@SUM(1,1)\"\r\n");
        assertThat(content).contains("'\t=1+1,\"'\r=1+1\"\r\n");
        assertThat(content).contains("\"'\n=1+1\",'  =CMD()\r\n");
        assertThat(content).contains("'\uFF1D1+1,'\uFF0B1+1\r\n");
        assertThat(content).contains("'\uFF0D1+1,\"'\uFF20SUM(1,1)\"\r\n");
        assertThat(content).contains("'\u22121+1,'\uFE631+1\r\n");
        assertThat(content).contains("'\uFE661+1,An toàn bình thường\r\n");
    }

    @Test
    void neutralizesFormulaPrecededByVerticalTabOrFormFeedWhilePreservingBomCrlfAndRawCodes() {
        byte[] bytes = AdminCsvWriter.toCsvBytes(
                List.of("MSSV", "VT", "FF", "Mô tả"),
                List.of(List.of(
                        AdminCsvWriter.formulaSafe("00123456"),
                        AdminCsvWriter.formulaSafe("\u000B=1+1"),
                        AdminCsvWriter.formulaSafe("\u000C=1+1"),
                        AdminCsvWriter.formulaSafe("Chuỗi \"an toàn\", bình thường")
                ))
        );

        assertThat(bytes[0]).isEqualTo((byte) 0xEF);
        assertThat(bytes[1]).isEqualTo((byte) 0xBB);
        assertThat(bytes[2]).isEqualTo((byte) 0xBF);

        String content = new String(bytes, 3, bytes.length - 3, StandardCharsets.UTF_8);
        assertThat(content).isEqualTo(
                "MSSV,VT,FF,Mô tả\r\n"
                        + "00123456,'\u000B=1+1,'\u000C=1+1,\"Chuỗi \"\"an toàn\"\", bình thường\"\r\n"
        );
    }
}
