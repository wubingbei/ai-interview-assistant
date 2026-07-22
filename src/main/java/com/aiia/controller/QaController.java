package com.aiia.controller;

import com.aiia.dto.AskRequest;
import com.aiia.dto.AskResponse;
import com.aiia.response.Result;
import com.aiia.service.QaService;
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

    /**
     * RAG 智能问答（纯文本）
     */
    @PostMapping("/ask")
    public Result<AskResponse> ask(@Valid @RequestBody AskRequest request) {
        log.info("收到问答请求: question={}, hasHistory={}", request.getQuestion(),
                request.getHistory() != null && !request.getHistory().isEmpty());
        AskResponse response = qaService.ask(request.getQuestion(), request.getHistory());
        return Result.ok(response);
    }

    /**
     * 多模态问答（文本 + 图片/文件上传）
     */
    @PostMapping("/ask-files")
    public Result<AskResponse> askWithFiles(
            @RequestParam("question") String question,
            @RequestParam(value = "files", required = false) List<MultipartFile> files) {
        log.info("收到多模态问答请求: question={}, files={}",
                question, files != null ? files.size() : 0);
        AskResponse response = qaService.askWithFiles(question, files);
        return Result.ok(response);
    }
}
