package com.aiia.controller;

import com.aiia.dto.GenerateQuestionRequest;
import com.aiia.vo.QuestionVO;
import com.aiia.response.Result;
import com.aiia.service.QuestionBankService;
import com.aiia.vo.QuestionGenerateTaskVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * AI题库接口
 */
@Slf4j
@RestController
@RequestMapping("/api/question-bank")
@RequiredArgsConstructor
public class QuestionBankController {

    private final QuestionBankService questionBankService;
    private final HttpServletRequest request;

    /**
     * AI批量生成面试题（异步：立即返回 taskId，MQ 后台生成）
     */
    @PostMapping("/generate")
    public Result<Map<String, String>> generate(@Valid @RequestBody GenerateQuestionRequest req) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("提交题库生成任务: userId={}, jdTitle={}, count={}, types={}",
                userId, req.getJdTitle(), req.getQuestionCount(), req.getTypes());
        String taskId = questionBankService.submitGenerateTask(req, userId);
        return Result.ok(Map.of("taskId", taskId));
    }

    /**
     * 查询生成任务状态（供前端轮询）
     */
    @GetMapping("/generate/{taskId}/status")
    public Result<QuestionGenerateTaskVO> getTaskStatus(@PathVariable String taskId) {
        Long userId = (Long) request.getAttribute("userId");
        QuestionGenerateTaskVO vo = questionBankService.getTaskStatus(taskId, userId);
        return Result.ok(vo);
    }

    /**
     * 题库列表（分页，可按类型过滤）
     */
    @GetMapping
    public Result<Page<QuestionVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) String type) {
        Long userId = (Long) request.getAttribute("userId");
        Page<QuestionVO> result = questionBankService.listQuestions(page, size, type, userId);
        return Result.ok(result);
    }

    /**
     * 单题详情
     */
    @GetMapping("/{id}")
    public Result<QuestionVO> detail(@PathVariable Long id) {
        Long userId = (Long) request.getAttribute("userId");
        QuestionVO vo = questionBankService.getQuestion(id, userId);
        return Result.ok(vo);
    }

    /**
     * 删除题目
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("删除题库题目: id={}, userId={}", id, userId);
        questionBankService.deleteQuestion(id, userId);
        return Result.ok();
    }

    /**
     * 重新生成标准答案
     */
    @PostMapping("/{id}/regenerate-answer")
    public Result<QuestionVO> regenerateAnswer(@PathVariable Long id) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("重新生成答案: id={}, userId={}", id, userId);
        QuestionVO vo = questionBankService.regenerateAnswer(id, userId);
        return Result.ok(vo);
    }

    /**
     * 将面试中的一道题保存到题库
     */
    @PostMapping("/save-from-interview/{chatId}")
    public Result<QuestionVO> saveFromInterview(@PathVariable Long chatId) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("面试题保存到题库: chatId={}, userId={}", chatId, userId);
        QuestionVO vo = questionBankService.saveFromInterview(chatId, userId);
        return Result.ok(vo);
    }

    /**
     * 将一场面试的所有题目保存到题库（已存在的跳过）
     */
    @PostMapping("/save-all-from-interview/{recordId}")
    public Result<Integer> saveAllFromInterview(@PathVariable Long recordId) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("批量保存面试题到题库: recordId={}, userId={}", recordId, userId);
        int saved = questionBankService.saveAllFromInterview(recordId, userId);
        return Result.ok(saved);
    }
}
