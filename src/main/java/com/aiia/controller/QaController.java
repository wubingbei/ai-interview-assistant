package com.aiia.controller;

import com.aiia.dto.AskRequest;
import com.aiia.dto.AskResponse;
import com.aiia.response.Result;
import com.aiia.service.QaService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
     * RAG 智能问答（单轮）
     */
    @PostMapping("/ask")
    public Result<AskResponse> ask(@Valid @RequestBody AskRequest request) {
        log.info("收到问答请求: question={}", request.getQuestion());
        AskResponse response = qaService.ask(request.getQuestion());
        return Result.ok(response);
    }
}
