package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.ChatVO;
import com.aiia.dto.InterviewDetailVO;
import com.aiia.service.InterviewService;
import com.aiia.service.PdfExportService;
import com.lowagie.text.*;
import com.lowagie.text.pdf.BaseFont;
import java.awt.Color;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.ColumnText;
import com.lowagie.text.pdf.PdfPageEventHelper;
import com.lowagie.text.pdf.PdfWriter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * PDF 导出服务实现 —— 基于 OpenPDF 生成面试评估报告。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PdfExportServiceImpl implements PdfExportService {

    private final InterviewService interviewService;

    private static final float MARGIN = 50f;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    @Override
    public byte[] exportInterviewReport(Long recordId, Long userId) {
        InterviewDetailVO detail = interviewService.getInterviewDetail(recordId, userId);

        try (ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            Document document = new Document(PageSize.A4, MARGIN, MARGIN, MARGIN + 20, MARGIN);
            PdfWriter writer = PdfWriter.getInstance(document, baos);
            writer.setPageEvent(new PageFooterHelper(loadChineseFont()));

            document.open();

            BaseFont cnFont = loadChineseFont();
            Font titleFont = new Font(cnFont, 22, Font.BOLD);
            Font headingFont = new Font(cnFont, 14, Font.BOLD);
            Font bodyFont = new Font(cnFont, 12, Font.NORMAL);
            Font bodyBold = new Font(cnFont, 12, Font.BOLD);
            Font scoreFont = new Font(cnFont, 36, Font.BOLD, new Color(79, 70, 229));
            Font smallFont = new Font(cnFont, 9, Font.NORMAL, Color.GRAY);

            Paragraph title = new Paragraph("AI 面试评估报告", titleFont);
            title.setAlignment(Element.ALIGN_CENTER);
            title.setSpacingAfter(6);
            document.add(title);

            Paragraph subtitle = new Paragraph(nvl(detail.getJdTitle()), new Font(cnFont, 13, Font.NORMAL, Color.DARK_GRAY));
            subtitle.setAlignment(Element.ALIGN_CENTER);
            subtitle.setSpacingAfter(4);
            document.add(subtitle);

            LocalDateTime created = detail.getCreatedTime();
            Paragraph dateLine = new Paragraph(
                    "面试时间：" + (created != null ? created.format(DATE_FMT) : ""),
                    smallFont);
            dateLine.setAlignment(Element.ALIGN_CENTER);
            dateLine.setSpacingAfter(20);
            document.add(dateLine);

            Paragraph scoreLabel = new Paragraph("综合得分", new Font(cnFont, 12, Font.NORMAL, Color.GRAY));
            scoreLabel.setAlignment(Element.ALIGN_CENTER);
            scoreLabel.setSpacingAfter(2);
            document.add(scoreLabel);

            Paragraph scoreVal = new Paragraph(String.valueOf(detail.getTotalScore()), scoreFont);
            scoreVal.setAlignment(Element.ALIGN_CENTER);
            scoreVal.setSpacingAfter(12);
            document.add(scoreVal);

            if (detail.getInterviewSummary() != null && !detail.getInterviewSummary().isBlank()) {
                Paragraph summaryHeading = new Paragraph("面试总结", headingFont);
                summaryHeading.setSpacingBefore(12);
                summaryHeading.setSpacingAfter(6);
                document.add(summaryHeading);
                Paragraph summaryText = new Paragraph(detail.getInterviewSummary(), bodyFont);
                summaryText.setSpacingAfter(8);
                document.add(summaryText);
            }

            if (detail.getChats() != null && !detail.getChats().isEmpty()) {
                Paragraph qaHeading = new Paragraph("问答详情（共 " + detail.getChats().size() + " 题）", headingFont);
                qaHeading.setSpacingBefore(16);
                qaHeading.setSpacingAfter(10);
                document.add(qaHeading);
                for (ChatVO chat : detail.getChats()) {
                    document.add(buildQuestionBlock(chat, cnFont, bodyFont, bodyBold, smallFont));
                }
            }

            document.close();
            byte[] pdfBytes = baos.toByteArray();
            log.info("PDF 生成完成: recordId={}, 大小={} 字节", recordId, pdfBytes.length);
            return pdfBytes;

        } catch (Exception e) {
            log.error("PDF 导出失败: recordId={}", recordId, e);
            throw new RuntimeException("PDF 生成失败: " + e.getMessage(), e);
        }
    }

    /**
     * 构建单个题目块：问题、回答、标准答案、得分、点评。
     */
    private PdfPTable buildQuestionBlock(ChatVO chat, BaseFont cnFont, Font bodyFont, Font bodyBold, Font smallFont) throws DocumentException {
        PdfPTable table = new PdfPTable(1);
        table.setWidthPercentage(100);
        table.setSpacingAfter(18);
        // 不设 KeepTogether，避免长题目在大片空白后跳到下一页

        String typeLabel = PromptTemplates.questionTypeLabel(chat.getQuestionType());
        String header = "第 " + (chat.getQuestionIndex() + 1) + " 题  [" + typeLabel + "]";
        if (chat.getSingleScore() != null) {
            header += "   得分：" + chat.getSingleScore() + " / 100";
        }
        table.addCell(cell(header, new Font(cnFont, 12, Font.BOLD, new Color(79, 70, 229)), Element.ALIGN_LEFT, new Color(245, 243, 255)));

        // 问题
        table.addCell(sectionCell("【问题】", bodyBold));
        table.addCell(cell(nvl(chat.getAiQuestion()), bodyFont, Element.ALIGN_LEFT, null));

        // 回答
        String answer = nvl(chat.getUserAnswer());
        if (!PromptTemplates.NOT_ANSWERED.equals(answer)) {
            table.addCell(sectionCell("【候选人回答】", bodyBold));
            table.addCell(cell(answer, bodyFont, Element.ALIGN_LEFT, null));
        }

        // 标准答案
        if (chat.getStandardAnswer() != null && !chat.getStandardAnswer().isBlank()) {
            table.addCell(sectionCell("【参考答案】", bodyBold));
            table.addCell(cell(chat.getStandardAnswer(), new Font(cnFont, 11, Font.NORMAL, Color.DARK_GRAY), Element.ALIGN_LEFT, null));
        }

        // 点评
        if (chat.getSuggestion() != null && !chat.getSuggestion().isBlank()) {
            table.addCell(sectionCell("【点评】", bodyBold));
            table.addCell(cell(chat.getSuggestion(), new Font(cnFont, 11, Font.ITALIC, Color.DARK_GRAY), Element.ALIGN_LEFT, null));
        }

        return table;
    }

    /** 小节标题 cell，带段前间距和下方窄距 */
    private static PdfPCell sectionCell(String text, Font font) {
        PdfPCell cell = cell(text, font, Element.ALIGN_LEFT, null);
        cell.setPaddingTop(10);
        cell.setPaddingBottom(2);
        cell.setPaddingLeft(6);
        cell.setPaddingRight(6);
        return cell;
    }

    private static PdfPCell cell(String text, Font font, int align, Color bgColor) {
        Paragraph p = new Paragraph(text, font);
        p.setMultipliedLeading(2.5f);  // 行距倍数，比 setLeading 更可靠
        PdfPCell cell = new PdfPCell(p);
        cell.setBorder(Rectangle.NO_BORDER);
        cell.setHorizontalAlignment(align);
        if (bgColor != null) {
            cell.setBackgroundColor(bgColor);
        }
        cell.setPaddingLeft(6);
        cell.setPaddingRight(6);
        cell.setPaddingTop(4);
        cell.setPaddingBottom(4);
        return cell;
    }

    private static String nvl(String s) {
        return s != null ? s : "";
    }

    // ==================== 中文字体加载 ====================

    /**
     * 仅使用 classpath 下的 TTF 字体（系统 TTC 字体嵌入 OpenPDF 有兼容问题）。
     */
    private BaseFont loadChineseFont() {
        for (String cp : new String[]{
                "/fonts/simhei.ttf",
                "/fonts/simsun.ttf",
                "/fonts/msyh.ttf",
                "/fonts/NotoSansSC-Regular.ttf"
        }) {
            try (InputStream is = getClass().getResourceAsStream(cp)) {
                if (is != null) {
                    byte[] fontBytes = is.readAllBytes();
                    String name = cp.substring(cp.lastIndexOf('/') + 1);
                    log.info("PDF 使用嵌入字体: {}", name);
                    return BaseFont.createFont(name, BaseFont.IDENTITY_H, BaseFont.EMBEDDED, true, fontBytes, null);
                }
            } catch (Exception e) {
                log.info("字体加载失败: {} — {}", cp, e.getMessage());
            }
        }
        throw new RuntimeException("未找到可用的中文字体。请将 .ttf 字体文件放入 src/main/resources/fonts/ 目录。");
    }

    // ==================== 页脚事件 ====================

    private static class PageFooterHelper extends PdfPageEventHelper {
        private final BaseFont cnFont;

        PageFooterHelper(BaseFont cnFont) {
            this.cnFont = cnFont;
        }

        @Override
        public void onEndPage(PdfWriter writer, Document document) {
            Font footerFont = new Font(cnFont, 8, Font.NORMAL, Color.GRAY);
            Phrase footer = new Phrase("由 AI 面试助手生成 | 第 " + writer.getPageNumber() + " 页", footerFont);
            ColumnText.showTextAligned(
                    writer.getDirectContent(),
                    Element.ALIGN_CENTER,
                    footer,
                    (document.left() + document.right()) / 2,
                    document.bottom() - 10, 0);
        }
    }
}
