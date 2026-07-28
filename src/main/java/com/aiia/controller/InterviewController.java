package com.aiia.controller;

import com.aiia.dto.CreateInterviewRequest;
import com.aiia.dto.SubmitAnswerRequest;
import com.aiia.vo.AnswerResultVO;
import com.aiia.vo.InterviewDetailVO;
import com.aiia.vo.InterviewListItemVO;
import com.aiia.vo.ScoreVO;
import com.aiia.vo.StartInterviewVO;
import com.aiia.response.Result;
import com.aiia.service.InterviewService;
import com.aiia.service.PdfExportService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * 模拟面试接口
 */
@Slf4j
@RestController
@RequestMapping("/api/interview")
@RequiredArgsConstructor
public class InterviewController {

    private final InterviewService interviewService;
    private final PdfExportService pdfExportService;
    private final HttpServletRequest request;

    /**
     * 创建面试（粘贴JD + 选择简历 → 生成第一题）
     */
    @PostMapping("/create")
    public Result<StartInterviewVO> create(@Valid @RequestBody CreateInterviewRequest req) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("创建面试: userId={}, jdTitle={}", userId, req.getJdTitle());
        req.setUserId(userId);
        StartInterviewVO vo = interviewService.createInterview(req);
        return Result.ok(vo);
    }

    /**
     * 提交回答（同步，完整响应）
     */
    @PostMapping("/answer")
    public Result<AnswerResultVO> answer(@Valid @RequestBody SubmitAnswerRequest req) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("提交回答: recordId={}, chatId={}", req.getRecordId(), req.getChatId());
        AnswerResultVO vo = interviewService.submitAnswer(req, userId);
        return Result.ok(vo);
    }

    /**
     * 面试详情（含全部问答记录）
     */
    @GetMapping("/{recordId}")
    public Result<InterviewDetailVO> detail(@PathVariable Long recordId) {
        Long userId = (Long) request.getAttribute("userId");
        InterviewDetailVO vo = interviewService.getInterviewDetail(recordId, userId);
        return Result.ok(vo);
    }

    /**
     * 面试列表
     */
    @GetMapping("/list")
    public Result<Page<InterviewListItemVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        Long userId = (Long) request.getAttribute("userId");
        Page<InterviewListItemVO> result = interviewService.listInterviews(page, size, userId);
        return Result.ok(result);
    }

    /**
     * 导出面试评估 PDF 报告
     */
    @GetMapping("/{recordId}/export-pdf")
    public ResponseEntity<byte[]> exportPdf(@PathVariable Long recordId) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("导出面试PDF: recordId={}, userId={}", recordId, userId);
        byte[] pdfBytes = pdfExportService.exportInterviewReport(recordId, userId);
        return ResponseEntity.ok()
                .header("Content-Disposition", "attachment; filename=\"interview-report-" + recordId + ".pdf\"")
                .header("Cache-Control", "no-cache, no-store, must-revalidate")
                .contentType(MediaType.APPLICATION_PDF)
                .contentLength(pdfBytes.length)
                .body(pdfBytes);
    }

    /**
     * 手动结束面试，生成总结
     */
    @PostMapping("/{recordId}/end")
    public Result<AnswerResultVO> end(@PathVariable Long recordId) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("手动结束面试: recordId={}, userId={}", recordId, userId);
        AnswerResultVO vo = interviewService.endInterview(recordId, userId);
        return Result.ok(vo);
    }

    /**
     * 轮询单题评分结果
     */
    @GetMapping("/chats/{chatId}/score")
    public Result<ScoreVO> getChatScore(@PathVariable Long chatId) {
        Long userId = (Long) request.getAttribute("userId");
        ScoreVO vo = interviewService.getChatScore(chatId, userId);
        return Result.ok(vo);
    }

    /**
     * 重新评分（FAILED 状态时调用）
     */
    @PostMapping("/chats/{chatId}/retry-score")
    public Result<ScoreVO> retryChatScore(@PathVariable Long chatId) {
        Long userId = (Long) request.getAttribute("userId");
        ScoreVO vo = interviewService.retryChatScore(chatId, userId);
        return Result.ok(vo);
    }

    /**
     * 删除面试（逻辑删除，级联删除所有题目）
     */
    @DeleteMapping("/{recordId}")
    public Result<Void> delete(@PathVariable Long recordId) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("删除面试: recordId={}, userId={}", recordId, userId);
        interviewService.deleteInterview(recordId, userId);
        return Result.ok();
    }
}
