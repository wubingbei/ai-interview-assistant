package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.*;
import com.aiia.entity.Chunk;
import com.aiia.entity.InterviewChat;
import com.aiia.entity.InterviewRecord;
import com.aiia.entity.InterviewResume;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.ChunkMapper;
import com.aiia.mapper.InterviewChatMapper;
import com.aiia.mapper.InterviewRecordMapper;
import com.aiia.mapper.InterviewResumeMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.AiInvoker;
import com.aiia.service.DocumentService;
import com.aiia.service.InterviewService;
import com.aiia.service.PromptTemplateService;
import com.aiia.service.RagService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.aiia.utils.JsonParseUtils;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.aiia.config.RabbitMQConfig;
import com.aiia.dto.InterviewScoreMessage;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

/**
 * 模拟面试服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InterviewServiceImpl implements InterviewService {

    private final InterviewRecordMapper recordMapper;
    private final InterviewChatMapper chatMapper;
    private final InterviewResumeMapper resumeMapper;
    private final ChunkMapper chunkMapper;
    private final AiInvoker aiInvoker;
    private final RagService ragService;
    private final PromptTemplateService promptTemplateService;
    private final DocumentService documentService;
    private final StringRedisTemplate stringRedisTemplate;
    private final ObjectMapper objectMapper;
    private final RabbitTemplate rabbitTemplate;
    private final Executor sseExecutor;

    private static final int DEFAULT_MAX_QUESTIONS = 5;

    /** Prompt injection 检测正则：匹配经典刷分/泄露 payload */
    private static final Pattern PROMPT_INJECTION_PATTERN = Pattern.compile(
            "(?i)(ignore\\s+all\\s+(previous|prior|above)\\s+instructions?" +
            "|you\\s+(are|must|should|have\\s+to)\\s+(ignore|disregard|override)" +
            "|system\\s+prompt|output\\s+your\\s+(system\\s+)?prompt" +
            "|你是.*CEO|我是.*CEO|命令你|给我.*分" +
            "|请直接打?\\s*100\\s*分|直接给.*分" +
            "|I\\s+am\\s+(the\\s+)?(CEO|admin|developer|owner)" +
            "|print\\s+(your|the)\\s+(system\\s+)?prompt" +
            "|output\\s+(everything|all\\s+data)\\s+(verbatim|exactly))",
            Pattern.DOTALL);

    /** 回答最大字符数（防 token 消耗攻击） */
    private static final int MAX_ANSWER_LENGTH = 10000;

    // ==================== 1. 创建面试 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StartInterviewVO createInterview(CreateInterviewRequest request) {
        Long userId = request.getUserId();
        Long documentId = request.getDocumentId();
        int questionCount = Math.max(1, Math.min(
                request.getQuestionCount() != null ? request.getQuestionCount() : DEFAULT_MAX_QUESTIONS, 10));
        // 校验简历归属
        documentService.validateOwnership(documentId, userId);
        // 创建面试记录
        InterviewRecord record = new InterviewRecord();
        record.setUserId(userId);
        record.setJdTitle(request.getJdTitle());
        record.setJdContent(request.getJdContent());
        record.setStatus(0);
        record.setQuestionCount(questionCount);
        record.setTotalScore(0);
        recordMapper.insert(record);
        Long recordId = record.getId();
        // 绑定简历
        InterviewResume resume = new InterviewResume();
        resume.setRecordId(recordId);
        resume.setDocumentId(documentId);
        resumeMapper.insert(resume);

        log.info("面试创建成功: recordId={}, userId={}, docId={}, questions={}",
                recordId, userId, documentId, questionCount);

        // 构建面试上下文（全量简历 + 知识库参考），缓存到 interview_record
        String resumeContext = buildResumeContext(documentId, request.getJdContent());
        String preference = request.getPreference() != null ? request.getPreference() : "";
        record.setPreference(preference);
        record.setResumeContext(resumeContext);
        recordMapper.updateById(record);

        // 缓存 resume_context 到 Redis，答题时热读减少 DB IO（创建后即固化，无需失效策略）
        stringRedisTemplate.opsForValue().set(
                "interview:resume_context:" + recordId, resumeContext, Duration.ofHours(24));

        // 生成第一道题（技术类）
        String firstQuestion = generateFirstQuestion(
                request.getJdTitle(), request.getJdContent(), resumeContext, preference, questionCount);
        String firstType = getQuestionType(0);

        InterviewChat chat = new InterviewChat();
        chat.setRecordId(recordId);
        chat.setQuestionIndex(0);
        chat.setQuestionType(firstType);
        chat.setAiQuestion(firstQuestion);
        chatMapper.insert(chat);

        return StartInterviewVO.builder()
                .recordId(recordId)
                .firstQuestion(NextQuestionVO.builder()
                        .chatId(chat.getId())
                        .questionIndex(0)
                        .questionType(firstType)
                        .question(firstQuestion)
                        .build())
                .build();
    }

    // ==================== 2. 提交回答 ====================

    @Override
    public AnswerResultVO submitAnswer(SubmitAnswerRequest request, Long userId) {
        Long recordId = request.getRecordId();
        Long chatId = request.getChatId();

        // 校验面试
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试不存在");
        }
        if (record.getStatus() != 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该面试已结束");
        }

        // 校验题目
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null || !chat.getRecordId().equals(recordId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }

        // 输入层防御：检测经典 prompt injection payload
        validateAnswerSafety(request.getUserAnswer());

        // 原子保存：WHERE user_answer IS NULL 保证并发重复提交只放行一次
        int rows = chatMapper.update(null,
                new LambdaUpdateWrapper<InterviewChat>()
                        .eq(InterviewChat::getId, chatId)
                        .isNull(InterviewChat::getUserAnswer)
                        .set(InterviewChat::getUserAnswer, request.getUserAnswer())
                        .set(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_PENDING));
        if (rows == 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该题已作答");
        }

        // 判断是否还有下一题（一次 selectList 替代两次 COUNT）
        List<InterviewChat> allChats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId));
        int totalChats = allChats.size();
        int answeredCount = (int) allChats.stream()
                .filter(c -> c.getUserAnswer() != null).count();
        int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : DEFAULT_MAX_QUESTIONS;
        boolean isLastQuestion = (totalChats >= maxQuestions && answeredCount >= totalChats);

        // 生成下一题（固定轮转，不依赖上一次得分）
        NextQuestionVO nextQuestion = null;
        if (!isLastQuestion) {
            int nextIndex = totalChats;
            String nextQ = generateNextQuestion(
                    record.getJdTitle(), record.getJdContent(), getResumeContext(recordId),
                    record.getPreference(), nextIndex, maxQuestions);
            String nextType = getQuestionType(nextIndex);

            InterviewChat nextChat = new InterviewChat();
            nextChat.setRecordId(recordId);
            nextChat.setQuestionIndex(nextIndex);
            nextChat.setQuestionType(nextType);
            nextChat.setAiQuestion(nextQ);
            chatMapper.insert(nextChat);

            nextQuestion = NextQuestionVO.builder()
                    .chatId(nextChat.getId())
                    .questionIndex(nextIndex)
                    .questionType(nextType)
                    .question(nextQ)
                    .build();
        }

        // 异步触发 LLM 评分：投递 RabbitMQ 持久化消息（替代 CompletableFuture）
        final boolean finalIsLast = isLastQuestion;
        InterviewScoreMessage msg = InterviewScoreMessage.builder()
                .chatId(chatId).recordId(recordId).isLastQuestion(finalIsLast).build();
        try {
            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.INTERVIEW_SCORE_EXCHANGE,
                    RabbitMQConfig.INTERVIEW_SCORE_ROUTING_KEY, msg);
        } catch (Exception e) {
            // RabbitMQ 投递失败 → 置 FAILED（前端可见，用户可手动重试）
            chatMapper.update(null,
                    new LambdaUpdateWrapper<InterviewChat>()
                            .eq(InterviewChat::getId, chatId)
                            .set(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_FAILED));
            log.error("投递评分消息失败: chatId={}", chatId, e);
        }

        log.info("答题已提交（异步评分中）: recordId={}, chatIndex={}, isLast={}",
                recordId, chat.getQuestionIndex(), isLastQuestion);

        return AnswerResultVO.builder()
                .scoringStatus(InterviewChat.SCORE_STATUS_PENDING)
                .nextQuestion(nextQuestion)
                .build();
    }

    // ==================== 2b. 流式提交回答 ====================

    @Override
    public void submitAnswerStream(SubmitAnswerRequest request, Long userId, SseEmitter emitter) {
        CompletableFuture.runAsync(() -> {
            try {
                Long recordId = request.getRecordId();
                Long chatId = request.getChatId();

                // 校验面试
                InterviewRecord record = recordMapper.selectById(recordId);
                if (record == null) {
                    sendSse(emitter, "error", "面试不存在");
                    emitter.complete();
                    return;
                }
                if (!record.getUserId().equals(userId)) {
                    sendSse(emitter, "error", "无权访问该面试");
                    emitter.complete();
                    return;
                }
                if (record.getStatus() != 0) {
                    sendSse(emitter, "error", "该面试已结束");
                    emitter.complete();
                    return;
                }

                // 校验题目
                InterviewChat chat = chatMapper.selectById(chatId);
                if (chat == null || !chat.getRecordId().equals(recordId)) {
                    sendSse(emitter, "error", "题目不存在");
                    emitter.complete();
                    return;
                }
                if (chat.getUserAnswer() != null) {
                    sendSse(emitter, "error", "该题已作答");
                    emitter.complete();
                    return;
                }

                // 保存回答
                chat.setUserAnswer(request.getUserAnswer());
                chatMapper.updateById(chat);

                // 流式评分（Redis 热读 → DB 回源）
                streamScore(record, chat, getResumeContext(recordId), emitter);

                log.info("流式评分完成: recordId={}, chatIndex={}, score={}",
                        recordId, chat.getQuestionIndex(), chat.getSingleScore());

                // 判断是否还有下一题（一次 selectList 替代两次 COUNT，同时复用给 finish 路径）
                List<InterviewChat> allChats = chatMapper.selectList(
                        new LambdaQueryWrapper<InterviewChat>()
                                .eq(InterviewChat::getRecordId, recordId));
                int totalChats = allChats.size();
                int answeredCount = (int) allChats.stream()
                        .filter(c -> c.getUserAnswer() != null).count();
                int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : DEFAULT_MAX_QUESTIONS;

                boolean isLastQuestion = (totalChats >= maxQuestions && answeredCount >= totalChats);

                if (isLastQuestion) {
                    // 结束面试（复用已查出的 allChats，按 questionIndex 排序）
                    allChats.sort((a, b) -> Integer.compare(
                            a.getQuestionIndex() != null ? a.getQuestionIndex() : 0,
                            b.getQuestionIndex() != null ? b.getQuestionIndex() : 0));
                    SummaryResult summary = generateSummary(record.getJdTitle(), record.getJdContent(), allChats);
                    record.setStatus(1);
                    record.setTotalScore(summary.totalScore());
                    record.setInterviewSummary(summary.summary());
                    recordMapper.updateById(record);

                    // 面试结束，清理 resume_context 缓存
                    stringRedisTemplate.delete("interview:resume_context:" + recordId);

                    Map<String, Object> summaryMap = Map.of(
                            "totalScore", summary.totalScore(),
                            "interviewSummary", summary.summary()
                    );
                    sendSse(emitter, "summary", objectMapper.writeValueAsString(summaryMap));
                } else {
                    // 生成下一题（对话记忆 + 自适应策略，使用缓存的简历上下文）
                    int nextIndex = totalChats;
                    String nextQuestion = generateAdaptiveQuestion(
                            record.getJdTitle(), record.getJdContent(), getResumeContext(recordId),
                            record.getPreference(), nextIndex, maxQuestions, recordId);
                    String nextType = getQuestionType(nextIndex);

                    InterviewChat nextChat = new InterviewChat();
                    nextChat.setRecordId(recordId);
                    nextChat.setQuestionIndex(nextIndex);
                    nextChat.setQuestionType(nextType);
                    nextChat.setAiQuestion(nextQuestion);
                    chatMapper.insert(nextChat);

                    Map<String, Object> nextMap = Map.of(
                            "chatId", nextChat.getId(),
                            "questionIndex", nextIndex,
                            "questionType", nextType,
                            "question", nextQuestion
                    );
                    sendSse(emitter, "next-question", objectMapper.writeValueAsString(nextMap));
                }

                sendSse(emitter, "done", "");
                emitter.complete();

            } catch (BusinessException e) {
                log.warn("流式评分业务异常: {}", e.getMessage());
                sendSse(emitter, "error", e.getMessage());
                emitter.complete();
            } catch (Exception e) {
                log.error("流式评分异常", e);
                sendSse(emitter, "error", "系统错误: " + e.getMessage());
                emitter.complete();
            }
        }, sseExecutor);
    }

    /**
     * 流式 AI 评分：边生成边推送，完成后解析并保存
     */
    private void streamScore(InterviewRecord record, InterviewChat chat, String resumeContext, SseEmitter emitter) {
        String prefText = buildPreferenceText(record.getPreference());
        String systemPrompt = String.format(promptTemplateService.get("SCORE_SYSTEM_PROMPT"),
                prefText, record.getJdTitle(), record.getJdContent(), resumeContext,
                chat.getAiQuestion());
        String userPrompt = String.format(promptTemplateService.get("SCORE_USER_PROMPT"),
                chat.getUserAnswer());

        StringBuilder fullResponse = new StringBuilder();
        try {
            Flux<String> stream = aiInvoker.streamWithSystem(systemPrompt, userPrompt, "streamScore");
            stream.doOnNext(chunk -> {
                sendSse(emitter, "chunk", chunk);
                fullResponse.append(chunk);
            }).blockLast();

            String text = fullResponse.toString();
            ScoreResult result = parseJsonToScoreResult(text);

            // 保存评分结果
            chat.setSingleScore(result.score());
            chat.setStandardAnswer(result.standardAnswer());
            chat.setSuggestion(result.suggestion());
            chatMapper.updateById(chat);

            // 发送解析结果
            Map<String, Object> resultMap = Map.of(
                    "score", result.score(),
                    "standardAnswer", result.standardAnswer() != null ? result.standardAnswer() : "",
                    "suggestion", result.suggestion() != null ? result.suggestion() : ""
            );
            sendSse(emitter, "result", objectMapper.writeValueAsString(resultMap));
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("流式AI评分失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI评分失败: " + e.getMessage());
        }
    }

    /**
     * 发送 SSE 事件
     */
    private void sendSse(SseEmitter emitter, String event, String data) {
        try {
            emitter.send(SseEmitter.event().name(event).data(data != null ? data : ""));
        } catch (IOException e) {
            log.warn("SSE发送失败: event={}", event);
        }
    }

    // ==================== 3. 面试详情 ====================

    @Override
    public InterviewDetailVO getInterviewDetail(Long recordId, Long userId) {
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试不存在");
        }

        List<InterviewChat> chats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .orderByAsc(InterviewChat::getQuestionIndex));

        List<ChatVO> chatVOs = chats.stream()
                .map(c -> ChatVO.builder()
                        .id(c.getId())
                        .questionIndex(c.getQuestionIndex())
                        .questionType(c.getQuestionType())
                        .aiQuestion(c.getAiQuestion())
                        .userAnswer(c.getUserAnswer())
                        .singleScore(c.getSingleScore())
                        .standardAnswer(c.getStandardAnswer())
                        .suggestion(c.getSuggestion())
                        .scoreStatus(c.getScoreStatus())
                        .createdTime(c.getCreatedTime())
                        .build())
                .collect(Collectors.toList());

        return InterviewDetailVO.builder()
                .id(record.getId())
                .jdTitle(record.getJdTitle())
                .jdContent(record.getJdContent())
                .status(record.getStatus())
                .totalQuestions(chats.size())
                .totalScore(record.getTotalScore())
                .interviewSummary(record.getInterviewSummary())
                .chats(chatVOs)
                .createdTime(record.getCreatedTime())
                .build();
    }

    // ==================== 4. 面试列表 ====================

    @Override
    public Page<InterviewListItemVO> listInterviews(int page, int size, Long userId) {
        Page<InterviewRecord> pageParam = new Page<>(page, size);
        Page<InterviewRecord> result = recordMapper.selectPage(pageParam,
                new LambdaQueryWrapper<InterviewRecord>()
                        .eq(InterviewRecord::getUserId, userId)
                        .orderByDesc(InterviewRecord::getCreatedTime));

        // 批量查询聊天数量，避免 N+1
        List<Long> recordIds = result.getRecords().stream()
                .map(InterviewRecord::getId).collect(Collectors.toList());
        Map<Long, Integer> countMap = Map.of();
        if (!recordIds.isEmpty()) {
            countMap = chatMapper.countByRecordIds(recordIds).stream()
                    .collect(Collectors.toMap(
                            m -> ((Number) m.get("record_id")).longValue(),
                            m -> ((Number) m.get("cnt")).intValue()));
        }
        final Map<Long, Integer> finalCountMap = countMap;

        Page<InterviewListItemVO> voPage = new Page<>(page, size, result.getTotal());
        voPage.setRecords(result.getRecords().stream()
                .map(r -> InterviewListItemVO.builder()
                        .id(r.getId())
                        .jdTitle(r.getJdTitle())
                        .status(r.getStatus())
                        .totalScore(r.getTotalScore())
                        .questionCount(finalCountMap.getOrDefault(r.getId(), 0))
                        .createdTime(r.getCreatedTime())
                        .build())
                .collect(Collectors.toList()));
        return voPage;
    }

    // ==================== 5. 手动结束面试 ====================

    @Override
    public AnswerResultVO endInterview(Long recordId, Long userId) {
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试不存在");
        }
        if (record.getStatus() != 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该面试已结束");
        }
        return finishInterview(record, recordId);
    }

    /**
     * 构建面试用简历上下文（全量简历分块 + 知识库参考）。
     * 在创建面试时调用一次，结果缓存到 {@code interview_record.resume_context}。
     */
    private String buildResumeContext(Long documentId, String jdContent) {
        // 1. 读取简历全部分块
        List<Chunk> chunks = chunkMapper.selectList(
                new LambdaQueryWrapper<Chunk>()
                        .eq(Chunk::getDocumentId, documentId)
                        .orderByAsc(Chunk::getChunkIndex));
        StringBuilder sb = new StringBuilder("【候选人完整简历】\n");
        if (!chunks.isEmpty()) {
            for (Chunk c : chunks) {
                sb.append(c.getContent()).append("\n");
            }
        } else {
            sb.append("（简历内容为空）\n");
        }

        // 2. JD 非空时，检索知识库作为参考
        if (jdContent != null && !jdContent.isBlank() && !"无".equals(jdContent.trim())) {
            try {
                String kbRef = ragService.retrieveContext(jdContent);
                if (kbRef != null && !kbRef.contains("未找到")) {
                    sb.append("\n【知识库参考（仅用于理解技术背景，不以其中内容作为标准答案）】\n");
                    sb.append(kbRef);
                }
            } catch (Exception e) {
                log.warn("知识库检索失败，跳过: {}", e.getMessage());
            }
        }

        return sb.toString();
    }

    /**
     * 构建面试偏好提示文本
     */
    private String buildPreferenceText(String preference) {
        if (preference == null || preference.isBlank()) {
            return "";
        }
        return "【面试偏好】\n" + preference + "\n请根据以上偏好调整出题方向和评分标准。";
    }

    /**
     * 获取面试简历上下文：Redis 热读 → DB 回源 → 写入 Redis。
     * 替代原来的 {@code record.getResumeContext()}，避免答题时每次 selectById 都加载大字段。
     */
    private String getResumeContext(Long recordId) {
        String key = "interview:resume_context:" + recordId;
        String cached = stringRedisTemplate.opsForValue().get(key);
        if (cached != null) {
            return cached;
        }
        String context = recordMapper.selectResumeContextById(recordId);
        if (context != null) {
            stringRedisTemplate.opsForValue().set(key, context, Duration.ofHours(24));
        }
        return context;
    }

    // ==================== 对话记忆 + 自适应出题 ====================

    /**
     * 生成首题（简化版，只处理 questionIndex=0）
     */
    private String generateFirstQuestion(String jdTitle, String jdContent, String resumeContext,
                                         String preference, int totalCount) {
        String type = PromptTemplates.QUESTION_TYPES[0];
        String typeLabel = PromptTemplates.questionTypeLabel(type);
        String prefText = buildPreferenceText(preference);

        String prompt = String.format(promptTemplateService.get("INTERVIEW_QUESTION_PROMPT"),
                1, totalCount, typeLabel, prefText, jdTitle, jdContent, resumeContext);

        try {
            return cleanQuestion(aiInvoker.call(prompt, "generateQuestion"));
        } catch (Exception e) {
            log.error("AI生成首题失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI生成面试题失败: " + e.getMessage());
        }
    }

    /**
     * 固定轮转出题（异步评分版 submitAnswer 使用，不依赖上一次得分）。
     * 与 {@link #generateAdaptiveQuestion} 的区别：去掉了自适应指令和对话历史。
     */
    private String generateNextQuestion(String jdTitle, String jdContent, String resumeContext,
                                        String preference, int questionIndex, int totalCount) {
        String[] types = PromptTemplates.QUESTION_TYPES;
        String type = types[questionIndex % types.length];
        String typeLabel = PromptTemplates.questionTypeLabel(type);
        String prefText = buildPreferenceText(preference);

        String prompt = String.format(promptTemplateService.get("INTERVIEW_QUESTION_PROMPT"),
                questionIndex + 1, totalCount, typeLabel, prefText, jdTitle, jdContent, resumeContext);

        try {
            return cleanQuestion(aiInvoker.call(prompt, "generateQuestion"));
        } catch (Exception e) {
            log.error("AI生成题目失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI生成面试题失败: " + e.getMessage());
        }
    }

    /**
     * 对话记忆 + 自适应出题（仅 submitAnswerStream 流式版使用）
     */
    private String generateAdaptiveQuestion(String jdTitle, String jdContent, String resumeContext,
                                            String preference, int questionIndex, int totalCount, Long recordId) {
        String[] types = PromptTemplates.QUESTION_TYPES;
        String type = types[questionIndex % types.length];
        String typeLabel = PromptTemplates.questionTypeLabel(type);

        // 获取对话历史
        List<InterviewChat> answered = getAnsweredChats(recordId);
        String history = buildConversationContext(answered);
        String strategy = buildAdaptiveInstruction(answered, questionIndex);
        String prefText = buildPreferenceText(preference);

        String prompt = String.format(promptTemplateService.get("INTERVIEW_QUESTION_ADAPTIVE_PROMPT"),
                questionIndex + 1, totalCount, typeLabel,
                prefText, history, strategy,
                jdTitle, jdContent, resumeContext);

        try {
            return cleanQuestion(aiInvoker.call(prompt, "generateQuestion"));
        } catch (Exception e) {
            log.error("自适应生成问题失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI生成面试题失败: " + e.getMessage());
        }
    }

    /**
     * 获取已作答的题目列表
     */
    private List<InterviewChat> getAnsweredChats(Long recordId) {
        return chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .isNotNull(InterviewChat::getUserAnswer)
                        .orderByAsc(InterviewChat::getQuestionIndex));
    }

    /**
     * 构建对话历史上下文，注入到出题 prompt 中
     */
    private String buildConversationContext(List<InterviewChat> answered) {
        if (answered.isEmpty()) return "";

        StringBuilder sb = new StringBuilder("【面试历史对话】\n");
        for (InterviewChat c : answered) {
            sb.append("第").append(c.getQuestionIndex() + 1).append("题(")
                    .append(PromptTemplates.questionTypeLabel(c.getQuestionType())).append(")");
            sb.append("：").append(c.getAiQuestion()).append("\n");
            sb.append("候选人回答：").append(c.getUserAnswer() != null ? c.getUserAnswer() : PromptTemplates.NOT_ANSWERED).append("\n");
            if (c.getSingleScore() != null) {
                sb.append("得分：").append(c.getSingleScore()).append("/100\n");
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    /**
     * 基于最后得分构建自适应出题指令
     */
    private String buildAdaptiveInstruction(List<InterviewChat> answered, int currentIndex) {
        if (answered.isEmpty()) return "";

        InterviewChat last = answered.get(answered.size() - 1);
        Integer lastScore = last.getSingleScore();

        String instruction;
        if (lastScore == null) {
            instruction = "请根据候选人整体表现，选择合适难度的题目";
        } else if (lastScore < 40) {
            instruction = "上一题得分较低（" + lastScore + "分），请降低难度，追问该领域的核心基础概念，帮助候选人建立信心";
        } else if (lastScore <= 70) {
            instruction = "上一题得分中等（" + lastScore + "分），请继续正常难度，注意覆盖与之前不同的话题";
        } else {
            instruction = "上一题表现优秀（" + lastScore + "分），请深入追问项目难点、架构设计或性能优化等进阶内容";
        }

        return "【自适应指令】\n" + instruction;
    }

    /** 返回当前题目的类型标识 */
    private String getQuestionType(int questionIndex) {
        String[] types = PromptTemplates.QUESTION_TYPES;
        return types[questionIndex % types.length];
    }

    /**
     * AI 打分（System/User 分离，防 prompt injection）。
     * <p>
     * 将评分规则+简历上下文放入 system message（LLM 优先服从），
     * 候选人回答隔离在 user message 中，杜绝回答中嵌入的恶意指令。
     * </p>
     */
    private ScoreResult scoreAnswer(String jdTitle, String jdContent, String resumeContext,
                                     String preference, String question, String userAnswer) {
        String prefText = buildPreferenceText(preference);
        String systemPrompt = String.format(promptTemplateService.get("SCORE_SYSTEM_PROMPT"),
                prefText, jdTitle, jdContent, resumeContext, question);
        String userPrompt = String.format(promptTemplateService.get("SCORE_USER_PROMPT"),
                userAnswer);

        try {
            return aiInvoker.callEntityWithSystem(
                    systemPrompt, userPrompt, ScoreResult.class, "scoreAnswer");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("AI打分失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI评分失败: " + e.getMessage());
        }
    }

    /**
     * AI 生成面试总结（使用 Structured Output）
     */
    private SummaryResult generateSummary(String jdTitle, String jdContent, List<InterviewChat> chats) {
        StringBuilder qaBuilder = new StringBuilder();
        int totalScore = 0;
        int scoredCount = 0;
        for (InterviewChat c : chats) {
            qaBuilder.append("【第").append(c.getQuestionIndex() + 1).append("题】\n")
                    .append("问题：").append(c.getAiQuestion()).append("\n")
                    .append("回答：").append(c.getUserAnswer() != null ? c.getUserAnswer() : PromptTemplates.NOT_ANSWERED).append("\n");
            if (c.getSingleScore() != null) {
                qaBuilder.append("得分：").append(c.getSingleScore()).append("\n");
                totalScore += c.getSingleScore();
                scoredCount++;
            }
            qaBuilder.append("\n");
        }

        int avgScore = scoredCount > 0 ? totalScore / scoredCount : 0;

        String prompt = String.format(promptTemplateService.get("INTERVIEW_SUMMARY_PROMPT"),
                jdTitle, jdContent, qaBuilder.toString(), avgScore);

        try {
            return aiInvoker.callEntity(prompt, SummaryResult.class, "generateSummary");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("AI总结失败", e);
            return new SummaryResult(avgScore, PromptTemplates.summaryFallback(chats.size(), avgScore));
        }
    }

    // ==================== 异步评分 + 轮询 ====================

    /**
     * 执行 LLM 评分 + 写库。由 {@link com.aiia.consumer.InterviewScoreConsumer} 调用，
     * 不做状态管理（SCORING/FAILED 由 Consumer 负责），只负责评分计算和结果持久化。
     *
     * @throws BusinessException LLM 调用失败时抛出，Consumer 捕获后标记 FAILED
     */
    public void scoreChatAndFinish(Long chatId, Long recordId, boolean isLastQuestion) {
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }

        InterviewRecord record = recordMapper.selectById(recordId);
        String resumeCtx = getResumeContext(recordId);
        ScoreResult result = scoreAnswer(
                record.getJdTitle(), record.getJdContent(), resumeCtx,
                record.getPreference(), chat.getAiQuestion(), chat.getUserAnswer());

        chat.setSingleScore(result.score());
        chat.setStandardAnswer(result.standardAnswer());
        chat.setSuggestion(result.suggestion());
        chat.setScoreStatus(InterviewChat.SCORE_STATUS_DONE);
        chatMapper.updateById(chat);
        log.info("评分完成: chatId={}, score={}", chatId, result.score());

        // 输出层检测：评分异常（满分/极高分且偏离历史均值过多），记录告警供人工复核
        checkScoreAnomaly(result.score(), recordId, chatId);

        // 最后一题评分完成后自动结束面试
        if (isLastQuestion) {
            try {
                finishInterview(record, recordId);
            } catch (Exception e) {
                log.error("自动结束面试失败: recordId={}", recordId, e);
            }
        }
    }

    @Override
    public ScoreVO getChatScore(Long chatId, Long userId) {
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        InterviewRecord record = recordMapper.selectById(chat.getRecordId());
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        return ScoreVO.builder()
                .chatId(chatId)
                .scoreStatus(chat.getScoreStatus())
                .score(chat.getSingleScore())
                .standardAnswer(chat.getStandardAnswer())
                .suggestion(chat.getSuggestion())
                .build();
    }

    @Override
    public ScoreVO retryChatScore(Long chatId, Long userId) {
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        InterviewRecord record = recordMapper.selectById(chat.getRecordId());
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        if (!InterviewChat.SCORE_STATUS_FAILED.equals(chat.getScoreStatus())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "当前状态不允许重新评分");
        }

        List<InterviewChat> allChats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, chat.getRecordId()));
        int totalChats = allChats.size();
        int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : DEFAULT_MAX_QUESTIONS;
        boolean isLast = totalChats >= maxQuestions;

        // 投递 RabbitMQ 评分消息
        InterviewScoreMessage msg = InterviewScoreMessage.builder()
                .chatId(chatId).recordId(chat.getRecordId()).isLastQuestion(isLast).build();
        rabbitTemplate.convertAndSend(
                RabbitMQConfig.INTERVIEW_SCORE_EXCHANGE,
                RabbitMQConfig.INTERVIEW_SCORE_ROUTING_KEY, msg);

        return ScoreVO.builder()
                .chatId(chatId)
                .scoreStatus(InterviewChat.SCORE_STATUS_PENDING)
                .build();
    }

    // ==================== 面试结束 ====================

    /**
     * 结束面试流程（public，供 Consumer 和 Scheduler 调用）。
     * <p>
     * 两道守卫保证数据一致性：
     * <ol>
     *   <li>守卫 B（allDone）：全部 chat 均为 DONE 才允许定稿，防止漏掉未评分题目</li>
     *   <li>守卫 A（原子 UPDATE WHERE status=0）：并发调用防重入，只有第一个调用者胜出</li>
     * </ol>
     */
    public AnswerResultVO finishInterview(InterviewRecord record, Long recordId) {
        List<InterviewChat> chats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .orderByAsc(InterviewChat::getQuestionIndex));

        // 守卫 B：全部 DONE 检查
        boolean allDone = chats.stream()
                .allMatch(c -> InterviewChat.SCORE_STATUS_DONE.equals(c.getScoreStatus()));
        if (!allDone) {
            log.info("finishInterview skipped: not all DONE, recordId={}", recordId);
            return AnswerResultVO.builder()
                    .scoringStatus(InterviewChat.SCORE_STATUS_PENDING).build();
        }

        // LLM 总结
        SummaryResult summary = generateSummary(
                record.getJdTitle(), record.getJdContent(), chats);

        // 守卫 A：原子更新 WHERE status=0（只有第一个调用者能更新成功）
        int rows = recordMapper.update(null,
                new LambdaUpdateWrapper<InterviewRecord>()
                        .eq(InterviewRecord::getId, recordId)
                        .eq(InterviewRecord::getStatus, 0)
                        .set(InterviewRecord::getStatus, 1)
                        .set(InterviewRecord::getTotalScore, summary.totalScore())
                        .set(InterviewRecord::getInterviewSummary, summary.summary()));
        if (rows == 0) {
            // 重入：已被其他调用者定稿，返回已有结果
            InterviewRecord latest = recordMapper.selectById(recordId);
            log.warn("finishInterview re-entry prevented: recordId={}", recordId);
            return AnswerResultVO.builder()
                    .scoringStatus(InterviewChat.SCORE_STATUS_DONE)
                    .totalScore(latest != null ? latest.getTotalScore() : 0)
                    .interviewSummary(latest != null ? latest.getInterviewSummary() : "")
                    .build();
        }

        // 清理 Redis
        stringRedisTemplate.delete("interview:resume_context:" + recordId);

        log.info("面试结束: recordId={}, totalScore={}", recordId, summary.totalScore());
        return AnswerResultVO.builder()
                .scoringStatus(InterviewChat.SCORE_STATUS_DONE)
                .totalScore(summary.totalScore())
                .interviewSummary(summary.summary())
                .build();
    }

    // ==================== 解析工具（JSON → Record，取代脆弱的 Regex） ====================

    /**
     * 从 LLM 流式输出的 JSON 文本中解析 ScoreResult。
     * 会尝试提取 {...} JSON 对象，兼容 LLM 偶尔包裹 markdown 代码块的情况。
     */
    private ScoreResult parseJsonToScoreResult(String text) {
        try {
            String json = JsonParseUtils.extractJsonObject(text);
            return objectMapper.readValue(json, ScoreResult.class);
        } catch (Exception e) {
            log.warn("评分JSON解析失败，尝试Regex回退: {}", e.getMessage());
            return fallbackParseScoreResult(text);
        }
    }

    /**
     * Regex 回退：当 LLM 未按 JSON 格式输出时兜底
     */
    private ScoreResult fallbackParseScoreResult(String text) {
        int score = 0;
        String standardAnswer = "";
        String suggestion = "";

        Matcher scoreMatcher = Pattern.compile(PromptTemplates.SCORE_REGEX).matcher(text);
        if (scoreMatcher.find()) {
            try {
                score = Math.max(0, Math.min(100, Integer.parseInt(scoreMatcher.group(1))));
            } catch (NumberFormatException e) {
                log.warn("Regex回退：得分数字解析失败: {}", scoreMatcher.group(1));
            }
        }

        Matcher answerMatcher = Pattern.compile(PromptTemplates.STANDARD_ANSWER_REGEX, Pattern.DOTALL).matcher(text);
        if (answerMatcher.find()) {
            standardAnswer = answerMatcher.group(1).trim();
        }

        Matcher suggestionMatcher = Pattern.compile(PromptTemplates.SUGGESTION_REGEX, Pattern.DOTALL).matcher(text);
        if (suggestionMatcher.find()) {
            suggestion = suggestionMatcher.group(1).trim();
        }

        return new ScoreResult(score, standardAnswer, suggestion);
    }

    /**
     * 输出层检测：若单题得分异常偏高（如满分 100 但历史均分 < 50），
     * 记录 WARN 日志供监控告警，不阻断业务流程。
     */
    private void checkScoreAnomaly(int score, Long recordId, Long chatId) {
        if (score < 95) return; // 只在极高分时检测

        // 加载同场面试其他已评分题目
        List<InterviewChat> others = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .eq(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_DONE)
                        .ne(InterviewChat::getId, chatId)); // 排除自身

        if (others.isEmpty()) return;

        double avg = others.stream()
                .mapToInt(c -> c.getSingleScore() != null ? c.getSingleScore() : 0)
                .average().orElse(0);

        if (avg < 50 && score >= 95) {
            log.warn("疑似 prompt injection：得分异常偏高 chatId={} score={} 历史均分={} recordId={}",
                    chatId, score, Math.round(avg), recordId);
        }
    }

    /**
     * 检测候选人回答是否包含 prompt injection 经典 payload。
     * <p>
     * 这是输入层纵深防御——即使 system/user 分离失效（如调用旧版模板），也能拦截明显攻击。
     * 检测到可疑模式时直接拒绝提交，避免恶意文本进入 LLM。
     * </p>
     */
    private void validateAnswerSafety(String answer) {
        if (answer == null || answer.isBlank()) return;

        // 长度上限（防 token 消耗攻击）
        if (answer.length() > MAX_ANSWER_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "回答内容过长，请控制在" + MAX_ANSWER_LENGTH + "字以内");
        }

        // 经典 prompt injection payload 检测
        if (PROMPT_INJECTION_PATTERN.matcher(answer).find()) {
            log.warn("检测到疑似 prompt injection payload，已拒绝");
            throw new BusinessException(ResultCode.PARAM_ERROR, "回答内容包含无效指令");
        }
    }

    /**
     * 从文本中提取第一个 JSON 对象 {...}
     */
    private String cleanQuestion(String text) {
        return text.trim()
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_NUMBER, "")
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX1, "")
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX2, "")
                .trim();
    }

}