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
import com.aiia.service.InterviewService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.document.Document;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;

import java.io.IOException;
import java.time.LocalDateTime;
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
    private final ChatClient chatClient;
    private final VectorStore vectorStore;
    private final ObjectMapper objectMapper;

    private static final int RAG_TOP_K = 4;
    private static final double RAG_THRESHOLD = 0.5;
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
        String resumeContext = retrieveResumeContext(request.getJdContent());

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

        // AI 打分
        ScoreResult scoreResult = scoreAnswer(
                record.getJdTitle(), record.getJdContent(), chat.getAiQuestion(), request.getUserAnswer());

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

        // 生成下一题
        String resumeContext = retrieveResumeContext(record.getJdContent());
        int nextIndex = totalChats;
        String nextQuestion = generateQuestion(
                record.getJdTitle(), record.getJdContent(), resumeContext, nextIndex, maxQuestions);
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

                // 流式评分
                streamScore(record, chat, emitter);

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
                    // 生成下一题
                    String resumeContext = retrieveResumeContext(record.getJdContent());
                    int nextIndex = totalChats;
                    String nextQuestion = generateQuestion(
                            record.getJdTitle(), record.getJdContent(), resumeContext, nextIndex, maxQuestions);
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
    private void streamScore(InterviewRecord record, InterviewChat chat, SseEmitter emitter) {
        String prompt = String.format(PromptTemplates.SCORE_ANSWER_PROMPT,
                record.getJdTitle(), record.getJdContent(), chat.getAiQuestion(), chat.getUserAnswer());

        StringBuilder fullResponse = new StringBuilder();
        try {
            Flux<String> stream = chatClient.prompt().user(prompt).stream().content();
            stream.doOnNext(chunk -> {
                sendSse(emitter, "chunk", chunk);
                fullResponse.append(chunk);
            }).blockLast();

            String text = fullResponse.toString();
            ScoreResult result = parseScoreResult(text);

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

    /**
     * RAG 检索简历中与 JD 相关的上下文
     */
    private String retrieveResumeContext(String jdContent) {
        try {
            List<Document> docs = vectorStore.similaritySearch(
                    SearchRequest.builder()
                            .query(jdContent)
                            .topK(RAG_TOP_K)
                            .similarityThreshold(RAG_THRESHOLD)
                            .build());
            if (docs.isEmpty()) {
                return PromptTemplates.RAG_NO_RESULT;
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < docs.size(); i++) {
                sb.append("【简历片段").append(i + 1).append("】\n")
                        .append(docs.get(i).getText()).append("\n\n");
            }
            return sb.toString();
        } catch (Exception e) {
            log.warn("RAG检索失败", e);
            return PromptTemplates.RAG_ERROR;
        }
    }

    /**
     * AI 生成面试题（四类轮换：技术→项目→行为→理论）
     */
    private String generateQuestion(String jdTitle, String jdContent, String resumeContext,
                                    int questionIndex, int totalCount) {
        String[] types = PromptTemplates.QUESTION_TYPES;
        String type = types[questionIndex % types.length];
        String typeLabel = PromptTemplates.questionTypeLabel(type);

        String prompt = String.format(PromptTemplates.INTERVIEW_QUESTION_PROMPT,
                questionIndex + 1, totalCount, typeLabel, jdTitle, jdContent, resumeContext);

        try {
            return cleanQuestion(chatClient.prompt().user(prompt).call().content());
        } catch (Exception e) {
            log.error("AI生成问题失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI生成面试题失败: " + e.getMessage());
        }
    }

    /** 返回当前题目的类型标识 */
    private String getQuestionType(int questionIndex) {
        String[] types = PromptTemplates.QUESTION_TYPES;
        return types[questionIndex % types.length];
    }

    /**
     * AI 打分（标准答案按STAR格式）
     */
    private ScoreResult scoreAnswer(String jdTitle, String jdContent, String question, String userAnswer) {
        String prompt = String.format(PromptTemplates.SCORE_ANSWER_PROMPT,
                jdTitle, jdContent, question, userAnswer);

        try {
            String response = chatClient.prompt().user(prompt).call().content();
            return parseScoreResult(response);
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("AI打分失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "AI评分失败: " + e.getMessage());
        }
    }

    /**
     * AI 生成面试总结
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

        String prompt = String.format(PromptTemplates.INTERVIEW_SUMMARY_PROMPT,
                jdTitle, jdContent, qaBuilder.toString(), avgScore);

        try {
            String response = chatClient.prompt().user(prompt).call().content();
            return parseSummaryResult(response);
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

    // ==================== 解析工具 ====================

    private ScoreResult parseScoreResult(String text) {
        int score = 0;
        String standardAnswer = "";
        String suggestion = "";

        Matcher scoreMatcher = Pattern.compile(PromptTemplates.SCORE_REGEX).matcher(text);
        if (scoreMatcher.find()) {
            score = Math.max(0, Math.min(100, Integer.parseInt(scoreMatcher.group(1))));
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

    private SummaryResult parseSummaryResult(String text) {
        int totalScore = 0;
        String summary = "";

        Matcher scoreMatcher = Pattern.compile(PromptTemplates.TOTAL_SCORE_REGEX).matcher(text);
        if (scoreMatcher.find()) {
            totalScore = Math.max(0, Math.min(100, Integer.parseInt(scoreMatcher.group(1))));
        }

        Matcher summaryMatcher = Pattern.compile(PromptTemplates.SUMMARY_REGEX, Pattern.DOTALL).matcher(text);
        if (summaryMatcher.find()) {
            summary = summaryMatcher.group(1).trim();
        }

        return new SummaryResult(totalScore, summary);
    }

    private String cleanQuestion(String text) {
        return text.trim()
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_NUMBER, "")
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX1, "")
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX2, "")
                .trim();
    }

    // ==================== 内部记录类 ====================

    private record ScoreResult(int score, String standardAnswer, String suggestion) {}
    private record SummaryResult(int totalScore, String summary) {}
}
