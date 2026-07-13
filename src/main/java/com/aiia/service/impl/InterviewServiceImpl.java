package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.*;
import com.aiia.entity.InterviewChat;
import com.aiia.entity.InterviewRecord;
import com.aiia.entity.InterviewResume;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.DocumentMapper;
import com.aiia.mapper.InterviewChatMapper;
import com.aiia.mapper.InterviewRecordMapper;
import com.aiia.mapper.InterviewResumeMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.AiInvoker;
import com.aiia.service.InterviewService;
import com.aiia.service.PromptTemplateService;
import com.aiia.service.RagService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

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
    private final DocumentMapper documentMapper;
    private final AiInvoker aiInvoker;
    private final RagService ragService;
    private final PromptTemplateService promptTemplateService;
    private final ObjectMapper objectMapper;

    private static final int DEFAULT_MAX_QUESTIONS = 5;

    // ==================== 1. 创建面试 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public StartInterviewVO createInterview(CreateInterviewRequest request) {
        Long userId = request.getUserId();
        Long documentId = request.getDocumentId();
        int questionCount = Math.max(1, Math.min(
                request.getQuestionCount() != null ? request.getQuestionCount() : DEFAULT_MAX_QUESTIONS, 10));
        // 校验简历归属
        validateDocumentOwnership(documentId, userId);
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

        // 检索简历内容作为出题上下文
        String resumeContext = ragService.retrieveContext(request.getJdContent());

        // 生成第一道题（技术类）
        String firstQuestion = generateQuestion(
                request.getJdTitle(), request.getJdContent(), resumeContext, 0, questionCount);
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
    @Transactional(rollbackFor = Exception.class)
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
        if (chat.getUserAnswer() != null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该题已作答");
        }

        // 保存回答
        chat.setUserAnswer(request.getUserAnswer());
        chatMapper.updateById(chat);

        // AI 打分（含简历上下文）
        String scoreResumeContext = ragService.retrieveContext(record.getJdContent());
        ScoreResult scoreResult = scoreAnswer(
                record.getJdTitle(), record.getJdContent(), scoreResumeContext, chat.getAiQuestion(), request.getUserAnswer());

        chat.setSingleScore(scoreResult.score);
        chat.setStandardAnswer(scoreResult.standardAnswer);
        chat.setSuggestion(scoreResult.suggestion);
        chatMapper.updateById(chat);

        log.info("答题评分完成: recordId={}, chatIndex={}, score={}",
                recordId, chat.getQuestionIndex(), scoreResult.score);

        // 判断是否还有下一题
        int answeredCount = chatMapper.selectCount(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .isNotNull(InterviewChat::getUserAnswer)).intValue();
        int totalChats = chatMapper.selectCount(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)).intValue();
        int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : DEFAULT_MAX_QUESTIONS;

        boolean isLastQuestion = (totalChats >= maxQuestions && answeredCount >= totalChats);

        if (isLastQuestion) {
            return finishInterview(record, recordId);
        }

        // 生成下一题（含对话记忆 + 自适应策略）
        String resumeContext = ragService.retrieveContext(record.getJdContent());
        int nextIndex = totalChats;
        String nextQuestion = generateAdaptiveQuestion(
                record.getJdTitle(), record.getJdContent(), resumeContext, nextIndex, maxQuestions, recordId);
        String nextType = getQuestionType(nextIndex);

        InterviewChat nextChat = new InterviewChat();
        nextChat.setRecordId(recordId);
        nextChat.setQuestionIndex(nextIndex);
        nextChat.setQuestionType(nextType);
        nextChat.setAiQuestion(nextQuestion);
        chatMapper.insert(nextChat);

        return AnswerResultVO.builder()
                .score(scoreResult.score)
                .standardAnswer(scoreResult.standardAnswer)
                .suggestion(scoreResult.suggestion)
                .nextQuestion(NextQuestionVO.builder()
                        .chatId(nextChat.getId())
                        .questionIndex(nextIndex)
                        .questionType(nextType)
                        .question(nextQuestion)
                        .build())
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

                // 流式评分（含简历上下文）
                String streamResumeContext = ragService.retrieveContext(record.getJdContent());
                streamScore(record, chat, streamResumeContext, emitter);

                log.info("流式评分完成: recordId={}, chatIndex={}, score={}",
                        recordId, chat.getQuestionIndex(), chat.getSingleScore());

                // 判断是否还有下一题
                int answeredCount = chatMapper.selectCount(
                        new LambdaQueryWrapper<InterviewChat>()
                                .eq(InterviewChat::getRecordId, recordId)
                                .isNotNull(InterviewChat::getUserAnswer)).intValue();
                int totalChats = chatMapper.selectCount(
                        new LambdaQueryWrapper<InterviewChat>()
                                .eq(InterviewChat::getRecordId, recordId)).intValue();
                int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : DEFAULT_MAX_QUESTIONS;

                boolean isLastQuestion = (totalChats >= maxQuestions && answeredCount >= totalChats);

                if (isLastQuestion) {
                    // 结束面试
                    List<InterviewChat> chats = chatMapper.selectList(
                            new LambdaQueryWrapper<InterviewChat>()
                                    .eq(InterviewChat::getRecordId, recordId)
                                    .orderByAsc(InterviewChat::getQuestionIndex));
                    SummaryResult summary = generateSummary(record.getJdTitle(), record.getJdContent(), chats);
                    record.setStatus(1);
                    record.setTotalScore(summary.totalScore);
                    record.setInterviewSummary(summary.summary);
                    recordMapper.updateById(record);

                    Map<String, Object> summaryMap = Map.of(
                            "totalScore", summary.totalScore,
                            "interviewSummary", summary.summary
                    );
                    sendSse(emitter, "summary", objectMapper.writeValueAsString(summaryMap));
                } else {
                    // 生成下一题（含对话记忆 + 自适应策略）
                    String resumeContext = ragService.retrieveContext(record.getJdContent());
                    int nextIndex = totalChats;
                    String nextQuestion = generateAdaptiveQuestion(
                            record.getJdTitle(), record.getJdContent(), resumeContext, nextIndex, maxQuestions, recordId);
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
        });
    }

    /**
     * 流式 AI 评分：边生成边推送，完成后解析并保存
     */
    private void streamScore(InterviewRecord record, InterviewChat chat, String resumeContext, SseEmitter emitter) {
        String prompt = String.format(promptTemplateService.get("SCORE_ANSWER_PROMPT"),
                record.getJdTitle(), record.getJdContent(), resumeContext, chat.getAiQuestion(), chat.getUserAnswer());

        StringBuilder fullResponse = new StringBuilder();
        try {
            Flux<String> stream = aiInvoker.stream(prompt, "streamScore");
            stream.doOnNext(chunk -> {
                sendSse(emitter, "chunk", chunk);
                fullResponse.append(chunk);
            }).blockLast();

            String text = fullResponse.toString();
            ScoreResult result = parseJsonToScoreResult(text);

            // 保存评分结果
            chat.setSingleScore(result.score);
            chat.setStandardAnswer(result.standardAnswer);
            chat.setSuggestion(result.suggestion);
            chatMapper.updateById(chat);

            // 发送解析结果
            Map<String, Object> resultMap = Map.of(
                    "score", result.score,
                    "standardAnswer", result.standardAnswer != null ? result.standardAnswer : "",
                    "suggestion", result.suggestion != null ? result.suggestion : ""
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

        Page<InterviewListItemVO> voPage = new Page<>(page, size, result.getTotal());
        voPage.setRecords(result.getRecords().stream()
                .map(r -> {
                    int count = chatMapper.selectCount(
                            new LambdaQueryWrapper<InterviewChat>()
                                    .eq(InterviewChat::getRecordId, r.getId())).intValue();
                    return InterviewListItemVO.builder()
                            .id(r.getId())
                            .jdTitle(r.getJdTitle())
                            .status(r.getStatus())
                            .totalScore(r.getTotalScore())
                            .questionCount(count)
                            .createdTime(r.getCreatedTime())
                            .build();
                })
                .collect(Collectors.toList()));
        return voPage;
    }

    // ==================== 5. 手动结束面试 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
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

    // ==================== 私有方法 ====================

    /**
     * 校验文档归属
     */
    private void validateDocumentOwnership(Long documentId, Long userId) {
        com.aiia.entity.Document doc = documentMapper.selectById(documentId);
        if (doc == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "简历文档不存在");
        }
        if (!doc.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "无权使用此简历");
        }
        if (doc.getStatus() != 2) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "简历尚未处理完成，无法使用");
        }
    }

    // ==================== 对话记忆 + 自适应出题 ====================

    /**
     * AI 生成面试题（含对话记忆与自适应策略）
     */
    private String generateQuestion(String jdTitle, String jdContent, String resumeContext,
                                    int questionIndex, int totalCount) {
        String[] types = PromptTemplates.QUESTION_TYPES;
        String type = types[questionIndex % types.length];
        String typeLabel = PromptTemplates.questionTypeLabel(type);

        String prompt;
        if (questionIndex == 0) {
            // 首题：使用基本 prompt
            prompt = String.format(promptTemplateService.get("INTERVIEW_QUESTION_PROMPT"),
                    questionIndex + 1, totalCount, typeLabel, jdTitle, jdContent, resumeContext);
        } else {
            // 后续题目：注入历史对话 + 自适应策略
            // 注: buildConversationContext/getAnsweredChats 需要 recordId，
            // 但 generateQuestion 签名不含 recordId。在 submitAnswer 中注入上下文。
            // 此处保留基本 prompt，自适应由 submitAnswer 中直接构建。
            prompt = String.format(promptTemplateService.get("INTERVIEW_QUESTION_ADAPTIVE_PROMPT"),
                    questionIndex + 1, totalCount, typeLabel,
                    "", "",  // 由调用方在 submitAnswer 中直接注入
                    jdTitle, jdContent, resumeContext);
        }

        try {
            return cleanQuestion(aiInvoker.call(prompt, "generateQuestion"));
        } catch (Exception e) {
            log.error("AI生成问题失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI生成面试题失败: " + e.getMessage());
        }
    }

    /**
     * 对话记忆 + 自适应出题（用于 submitAnswer 中已有 recordId 的场景）
     */
    private String generateAdaptiveQuestion(String jdTitle, String jdContent, String resumeContext,
                                            int questionIndex, int totalCount, Long recordId) {
        String[] types = PromptTemplates.QUESTION_TYPES;
        String type = types[questionIndex % types.length];
        String typeLabel = PromptTemplates.questionTypeLabel(type);

        // 获取对话历史
        List<InterviewChat> answered = getAnsweredChats(recordId);
        String history = buildConversationContext(answered);
        String strategy = buildAdaptiveInstruction(answered, questionIndex);

        String prompt = String.format(promptTemplateService.get("INTERVIEW_QUESTION_ADAPTIVE_PROMPT"),
                questionIndex + 1, totalCount, typeLabel,
                history, strategy,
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
     * AI 打分（使用 Structured Output，LLM 直接输出 JSON 映射到 ScoreResult）
     */
    private ScoreResult scoreAnswer(String jdTitle, String jdContent, String resumeContext, String question, String userAnswer) {
        String prompt = String.format(promptTemplateService.get("SCORE_ANSWER_PROMPT"),
                jdTitle, jdContent, resumeContext, question, userAnswer);

        try {
            return aiInvoker.callEntity(prompt, ScoreResult.class, "scoreAnswer");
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

    /**
     * 结束面试流程
     */
    private AnswerResultVO finishInterview(InterviewRecord record, Long recordId) {
        List<InterviewChat> chats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .orderByAsc(InterviewChat::getQuestionIndex));

        SummaryResult summary = generateSummary(
                record.getJdTitle(), record.getJdContent(), chats);

        record.setStatus(1);
        record.setTotalScore(summary.totalScore);
        record.setInterviewSummary(summary.summary);
        recordMapper.updateById(record);

        log.info("面试结束: recordId={}, totalScore={}", recordId, summary.totalScore);

        return AnswerResultVO.builder()
                .totalScore(summary.totalScore)
                .interviewSummary(summary.summary)
                .build();
    }

    // ==================== 解析工具（JSON → Record，取代脆弱的 Regex） ====================

    /**
     * 从 LLM 流式输出的 JSON 文本中解析 ScoreResult。
     * 会尝试提取 {...} JSON 对象，兼容 LLM 偶尔包裹 markdown 代码块的情况。
     */
    private ScoreResult parseJsonToScoreResult(String text) {
        try {
            String json = extractJsonObject(text);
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
     * 从文本中提取第一个 JSON 对象 {...}
     */
    private String extractJsonObject(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("空文本");
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        throw new IllegalArgumentException("未找到JSON对象");
    }

    private String cleanQuestion(String text) {
        return text.trim()
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_NUMBER, "")
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX1, "")
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX2, "")
                .trim();
    }

    // ==================== 内部记录类（包可见，供 Structured Output 反序列化） ====================

    record ScoreResult(int score, String standardAnswer, String suggestion) {}
    record SummaryResult(int totalScore, String summary) {}
}
