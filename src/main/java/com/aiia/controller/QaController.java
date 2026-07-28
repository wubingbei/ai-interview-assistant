package com.aiia.controller;

import com.aiia.dto.AskRequest;
import com.aiia.dto.AskResponse;
import com.aiia.vo.QaSessionVO;
import com.aiia.response.Result;
import com.aiia.service.QaService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * 智能问答接口
 */
@Slf4j
@RestController
@RequestMapping("/api/qa")
@RequiredArgsConstructor
public class QaController {

    private final QaService qaService;
    private final HttpServletRequest request;

    /**
     * RAG 智能问答（纯文本，多轮对话历史由服务端从 DB 加载）
     */
    @PostMapping("/ask")
    public Result<AskResponse> ask(@Valid @RequestBody AskRequest req) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("QA 问答: question={}, sessionId={}, userId={}", req.getQuestion(), req.getSessionId(), userId);
        AskResponse response = qaService.ask(req.getQuestion(), req.getSessionId(), userId);
        return Result.ok(response);
    }

    /**
     * 多模态问答（文本 + 图片/文件上传）
     */
    @PostMapping("/ask-files")
    public Result<AskResponse> askWithFiles(
            @RequestParam("question") String question,
            @RequestParam(value = "files", required = false) List<MultipartFile> files) {
        log.info("多模态问答: question={}, files={}",
                question, files != null ? files.size() : 0);
        AskResponse response = qaService.askWithFiles(question, files);
        return Result.ok(response);
    }

    /**
     * 当前用户的 Q&A 会话列表
     */
    @GetMapping("/sessions")
    public Result<List<QaSessionVO>> listSessions() {
        Long userId = (Long) request.getAttribute("userId");
        List<QaSessionVO> sessions = qaService.listSessions(userId);
        return Result.ok(sessions);
    }

    /**
     * 获取某个会话的全部消息
     */
    @GetMapping("/sessions/{sessionId}/messages")
    public Result<List<AskResponse.MessageVO>> getMessages(@PathVariable Long sessionId) {
        Long userId = (Long) request.getAttribute("userId");
        List<AskResponse.MessageVO> messages = qaService.getMessages(sessionId, userId);
        return Result.ok(messages);
    }

    /**
     * 删除会话（级联软删除消息）
     */
    @DeleteMapping("/sessions/{sessionId}")
    public Result<Void> deleteSession(@PathVariable Long sessionId) {
        Long userId = (Long) request.getAttribute("userId");
        log.info("删除 QA 会话: sessionId={}, userId={}", sessionId, userId);
        qaService.deleteSession(sessionId, userId);
        return Result.ok();
    }
}
