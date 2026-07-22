package com.aiia;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.BaseFont;
import com.lowagie.text.pdf.PdfWriter;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfChineseFontSmokeTest {

    private BaseFont loadChineseFont() throws Exception {
        for (String sp : new String[]{
                "C:/Windows/Fonts/msyh.ttc,0",
                "C:/Windows/Fonts/simsun.ttc,0"
        }) {
            try {
                return BaseFont.createFont(sp, BaseFont.IDENTITY_H, BaseFont.NOT_EMBEDDED);
            } catch (Exception ignored) {
            }
        }
        throw new RuntimeException("No Windows Chinese font available");
    }

    @Test
    void generatesPdfWithChineseText() throws Exception {
        BaseFont cnFont = loadChineseFont();
        Font bodyFont = new Font(cnFont, 12, Font.NORMAL);

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4, 50, 50, 50, 50);
            PdfWriter.getInstance(document, baos);
            document.open();
            Paragraph p = new Paragraph("\u0041\u0049 PDF \u5bfc\u51fa\u6d4b\u8bd5", bodyFont);
            p.setAlignment(Element.ALIGN_CENTER);
            document.add(p);
            document.close();

            byte[] pdfBytes = baos.toByteArray();
            Path out = Files.createTempFile("pdf-smoke-", ".pdf");
            Files.write(out, pdfBytes);

            String header = new String(pdfBytes, 0, Math.min(4, pdfBytes.length), StandardCharsets.US_ASCII);
            System.out.println("TEMP_FILE=" + out.toAbsolutePath());
            System.out.println("FILE_SIZE_BYTES=" + pdfBytes.length);
            System.out.println("PDF_HEADER=" + header);

            assertTrue(pdfBytes.length > 100, "PDF should not be empty");
            assertEquals("%PDF", header);
        }
    }
}