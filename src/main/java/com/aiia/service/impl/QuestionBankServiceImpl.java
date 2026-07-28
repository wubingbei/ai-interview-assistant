package com.aiia.service.impl;

import com.aiia.config.RabbitMQConfig;
import com.aiia.constant.PromptTemplates;
import com.aiia.dto.GenerateQuestionRequest;
import com.aiia.dto.ParsedQuestion;
import com.aiia.dto.QuestionGenerateMessage;
import com.aiia.vo.QuestionGenerateTaskVO;
import com.aiia.vo.QuestionVO;
import com.aiia.entity.Chunk;
import com.aiia.entity.QuestionBank;
import com.aiia.entity.QuestionGenerateTask;
import com.aiia.entity.InterviewChat;
import com.aiia.entity.InterviewRecord;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.ChunkMapper;
import com.aiia.mapper.InterviewChatMapper;
import com.aiia.mapper.InterviewRecordMapper;
import com.aiia.mapper.QuestionBankMapper;
import com.aiia.mapper.QuestionGenerateTaskMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.AiInvoker;
import com.aiia.service.DocumentService;
import com.aiia.service.PromptTemplateService;
import com.aiia.service.QuestionBankService;
import com.aiia.service.RagService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.aiia.utils.JsonParseUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * AI题库服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionBankServiceImpl implements QuestionBankService {

    private final QuestionBankMapper questionBankMapper;
    private final QuestionGenerateTaskMapper taskMapper;
    private final ChunkMapper chunkMapper;
    private final InterviewRecordMapper recordMapper;
    private final InterviewChatMapper chatMapper;
    private final AiInvoker aiInvoker;
    private final RagService ragService;
    private final DocumentService documentService;
    private final PromptTemplateService promptTemplateService;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private static final String[] DEFAULT_TYPES = PromptTemplates.QUESTION_TYPES;
    private static final int DOCUMENT_CHUNK_SAMPLE_SIZE = 8;

    // ==================== 1. 提交生成任务（异步） ====================

    @Override
    public String submitGenerateTask(GenerateQuestionRequest request, Long userId) {
        int count = Math.max(1, Math.min(
                request.getQuestionCount() != null ? request.getQuestionCount() : 5, 10));

        // 校验简历归属
        documentService.validateOwnership(request.getDocumentId(), userId);

        // 确定题目类型
        List<String> types = (request.getTypes() != null && !request.getTypes().isEmpty())
                ? request.getTypes().stream()
                    .filter(t -> PromptTemplates.TYPE_TECH.equals(t) || PromptTemplates.TYPE_PROJECT.equals(t)
                            || PromptTemplates.TYPE_TEXTBOOK.equals(t))
                    .toList()
                : List.of(DEFAULT_TYPES);
        if (types.isEmpty()) {
            types = List.of(DEFAULT_TYPES);
        }

        // 创建任务记录
        String taskId = UUID.randomUUID().toString();
        QuestionGenerateTask task = new QuestionGenerateTask();
        task.setTaskId(taskId);
        task.setUserId(userId);
        task.setStatus("PROCESSING");
        task.setProgress(0);
        task.setProgressText("任务已提交");
        task.setTotalCount(count);
        task.setCompletedCount(0);

        // 快照请求参数
        try {
            // 精简请求快照（不含大文本）
            var snapshot = new GenerateQuestionRequest();
            snapshot.setDocumentId(request.getDocumentId());
            snapshot.setJdTitle(request.getJdTitle());
            snapshot.setJdContent(request.getJdContent());
            snapshot.setQuestionCount(count);
            snapshot.setTypes(types);
            task.setRequestJson(objectMapper.writeValueAsString(snapshot));
        } catch (JsonProcessingException e) {
            task.setRequestJson("{}");
        }
        taskMapper.insert(task);

        // 投递 MQ 消息
        QuestionGenerateMessage message = QuestionGenerateMessage.builder()
                .taskId(taskId)
                .build();
        rabbitTemplate.convertAndSend(
                RabbitMQConfig.QUESTION_GENERATE_EXCHANGE,
                RabbitMQConfig.QUESTION_GENERATE_ROUTING_KEY,
                message);

        log.info("题库生成任务已提交: taskId={}, count={}, types={}", taskId, count, types);
        return taskId;
    }

    // ==================== 2. MQ 消费者入口：真正执行生成 ====================

    /**
     * 由 {@link com.aiia.consumer.QuestionGenerateConsumer} 调用。
     * 幂等：任务已 DONE 则直接返回。
     */
    @Transactional(rollbackFor = Exception.class)
    public void processGenerateTask(String taskId) {
        // 幂等检查
        QuestionGenerateTask task = taskMapper.selectOne(
                new LambdaQueryWrapper<QuestionGenerateTask>()
                        .eq(QuestionGenerateTask::getTaskId, taskId));
        if (task == null) {
            log.error("任务不存在: taskId={}", taskId);
            return;
        }
        if ("DONE".equals(task.getStatus())) {
            log.info("任务已完成，跳过: taskId={}", taskId);
            return;
        }

        // 解析请求快照
        GenerateQuestionRequest request;
        try {
            request = objectMapper.readValue(task.getRequestJson(), GenerateQuestionRequest.class);
        } catch (JsonProcessingException e) {
            markFailed(task, "请求快照解析失败");
            return;
        }

        Long userId = task.getUserId();
        int count = task.getTotalCount();
        List<String> types = request.getTypes() != null ? request.getTypes() : List.of(DEFAULT_TYPES);

        // ① RAG 检索
        updateProgress(task, 10, "正在检索知识库…");
        String resumeContext = buildResumeContext(request);

        // ② 构建 prompt
        updateProgress(task, 20, "正在准备生成…");
        String prompt = buildGeneratePrompt(
                request.getJdTitle(), request.getJdContent(), resumeContext, count, types.toArray(new String[0]));

        // ③ 调用 LLM
        updateProgress(task, 30, "正在调用 AI 生成题目（可能需要 30-90 秒）…");
        String response;
        try {
            response = aiInvoker.call(prompt, "generateQuestions");
            log.info("题库生成 LLM 响应长度: {}", response != null ? response.length() : 0);
        } catch (Exception e) {
            log.error("LLM题库生成失败: taskId={}", taskId, e);
            markFailed(task, "大模型调用失败: " + e.getMessage());
            return;
        }

        // ④ 解析 JSON
        updateProgress(task, 70, "正在解析题目…");
        List<ParsedQuestion> parsed;
        try {
            parsed = parseQuestionsJson(response, count);
        } catch (BusinessException e) {
            markFailed(task, e.getMessage());
            return;
        }

        // ⑤ 入库
        updateProgress(task, 85, "正在保存题目…");
        List<QuestionVO> result = new ArrayList<>();
        for (ParsedQuestion pq : parsed) {
            QuestionBank qb = new QuestionBank();
            qb.setUserId(userId);
            qb.setQuestionType(pq.type());
            qb.setQuestion(pq.question());
            qb.setStandardAnswer(pq.standardAnswer());
            qb.setDifficulty(pq.difficulty());
            qb.setJdTitle(request.getJdTitle());
            qb.setJdContent(request.getJdContent());
            questionBankMapper.insert(qb);
            result.add(toVO(qb));
        }

        // ⑥ 标记完成
        task.setStatus("DONE");
        task.setProgress(100);
        task.setProgressText("完成");
        task.setCompletedCount(result.size());
        try {
            task.setResultJson(objectMapper.writeValueAsString(result));
        } catch (JsonProcessingException e) {
            task.setResultJson("[]");
        }
        task.setUpdatedTime(LocalDateTime.now());
        taskMapper.updateById(task);

        log.info("题库生成完成: taskId={}, count={}", taskId, result.size());
    }

    // ==================== 3. 查询任务状态 ====================

    @Override
    public QuestionGenerateTaskVO getTaskStatus(String taskId, Long userId) {
        QuestionGenerateTask task = taskMapper.selectOne(
                new LambdaQueryWrapper<QuestionGenerateTask>()
                        .eq(QuestionGenerateTask::getTaskId, taskId));
        if (task == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "任务不存在");
        }
        if (!task.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "任务不存在");
        }

        List<QuestionVO> questions = null;
        if ("DONE".equals(task.getStatus()) && task.getResultJson() != null) {
            try {
                questions = objectMapper.readValue(task.getResultJson(),
                        objectMapper.getTypeFactory().constructCollectionType(List.class, QuestionVO.class));
            } catch (JsonProcessingException e) {
                log.warn("任务结果 JSON 解析失败: taskId={}", taskId);
            }
        }

        return QuestionGenerateTaskVO.builder()
                .taskId(task.getTaskId())
                .status(task.getStatus())
                .progress(task.getProgress())
                .progressText(task.getProgressText())
                .totalCount(task.getTotalCount())
                .completedCount(task.getCompletedCount())
                .questions(questions)
                .errorMsg(task.getErrorMsg())
                .build();
    }

    // ==================== 4. 题目列表 ====================

    @Override
    public Page<QuestionVO> listQuestions(int page, int size, String type, Long userId) {
        LambdaQueryWrapper<QuestionBank> wrapper = new LambdaQueryWrapper<QuestionBank>()
                .eq(QuestionBank::getUserId, userId);
        if (type != null && !type.isBlank()) {
            wrapper.eq(QuestionBank::getQuestionType, type);
        }
        wrapper.orderByDesc(QuestionBank::getCreatedTime);

        Page<QuestionBank> pageParam = new Page<>(page, size);
        Page<QuestionBank> result = questionBankMapper.selectPage(pageParam, wrapper);

        Page<QuestionVO> voPage = new Page<>(page, size, result.getTotal());
        voPage.setRecords(result.getRecords().stream()
                .map(this::toVO)
                .toList());
        return voPage;
    }

    // ==================== 5. 题目详情 ====================

    @Override
    public QuestionVO getQuestion(Long id, Long userId) {
        QuestionBank qb = questionBankMapper.selectById(id);
        if (qb == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        if (!qb.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        return toVO(qb);
    }

    // ==================== 6. 删除题目 ====================

    @Override
    public void deleteQuestion(Long id, Long userId) {
        QuestionBank qb = questionBankMapper.selectById(id);
        if (qb == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        if (!qb.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "无权删除该题目");
        }
        questionBankMapper.deleteById(id); // @TableLogic 逻辑删除
        log.info("题库题目已删除: id={}, userId={}", id, userId);
    }

    // ==================== 7. 重新生成标准答案 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public QuestionVO regenerateAnswer(Long id, Long userId) {
        QuestionBank qb = questionBankMapper.selectById(id);
        if (qb == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        if (!qb.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }

        String prompt = String.format(promptTemplateService.get("REGENERATE_ANSWER_PROMPT"),
                qb.getJdTitle(), qb.getQuestion());

        try {
            String newAnswer = aiInvoker.call(prompt, "regenerateAnswer");
            newAnswer = newAnswer != null ? newAnswer.trim() : "";
            newAnswer = newAnswer.replaceAll(PromptTemplates.CLEAN_ANSWER_REGEX_PREFIX, "");
            newAnswer = newAnswer.replaceAll(PromptTemplates.CLEAN_ANSWER_REGEX_MARKDOWN, "").trim();

            qb.setStandardAnswer(newAnswer);
            questionBankMapper.updateById(qb);
            log.info("标准答案已更新: id={}", id);
        } catch (Exception e) {
            log.error("LLM重新生成答案失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "大模型调用失败: " + e.getMessage());
        }

        return toVO(qb);
    }

    // ==================== 8. 面试题保存到题库 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public QuestionVO saveFromInterview(Long chatId, Long userId) {
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试题目不存在");
        }
        InterviewRecord record = recordMapper.selectById(chat.getRecordId());
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试记录不存在");
        }

        Long exists = questionBankMapper.selectCount(new LambdaQueryWrapper<QuestionBank>()
                .eq(QuestionBank::getUserId, userId)
                .eq(QuestionBank::getQuestion, chat.getAiQuestion()));
        if (exists != null && exists > 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该题已在题库中");
        }

        QuestionBank qb = new QuestionBank();
        qb.setUserId(userId);
        qb.setQuestionType(chat.getQuestionType());
        qb.setQuestion(chat.getAiQuestion());
        qb.setStandardAnswer(chat.getStandardAnswer() != null ? chat.getStandardAnswer() : "");
        qb.setDifficulty(2);
        qb.setJdTitle(record.getJdTitle());
        qb.setJdContent(record.getJdContent());
        questionBankMapper.insert(qb);

        log.info("面试题已保存到题库: chatId={}, userId={}", chatId, userId);
        return toVO(qb);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int saveAllFromInterview(Long recordId, Long userId) {
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试记录不存在");
        }

        List<InterviewChat> chats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .isNotNull(InterviewChat::getAiQuestion)
                        .orderByAsc(InterviewChat::getQuestionIndex));

        int saved = 0;
        for (InterviewChat chat : chats) {
            Long exists = questionBankMapper.selectCount(new LambdaQueryWrapper<QuestionBank>()
                    .eq(QuestionBank::getUserId, userId)
                    .eq(QuestionBank::getQuestion, chat.getAiQuestion()));
            if (exists != null && exists > 0) {
                continue;
            }

            QuestionBank qb = new QuestionBank();
            qb.setUserId(userId);
            qb.setQuestionType(chat.getQuestionType());
            qb.setQuestion(chat.getAiQuestion());
            qb.setStandardAnswer(chat.getStandardAnswer() != null ? chat.getStandardAnswer() : "");
            qb.setDifficulty(2);
            qb.setJdTitle(record.getJdTitle());
            qb.setJdContent(record.getJdContent());
            questionBankMapper.insert(qb);
            saved++;
        }

        log.info("面试题批量保存到题库: recordId={}, total={}, saved={}", recordId, chats.size(), saved);
        return saved;
    }

    // ==================== 私有工具方法 ====================

    private void updateProgress(QuestionGenerateTask task, int progress, String text) {
        task.setProgress(progress);
        task.setProgressText(text);
        task.setUpdatedTime(LocalDateTime.now());
        taskMapper.updateById(task);
    }

    private void markFailed(QuestionGenerateTask task, String errorMsg) {
        task.setStatus("FAILED");
        task.setProgress(0);
        task.setProgressText("生成失败");
        task.setErrorMsg(errorMsg);
        task.setUpdatedTime(LocalDateTime.now());
        taskMapper.updateById(task);
    }

    /**
     * 构建简历上下文：JD 有意义时走 RAG 混合检索，JD 为空时直接从文档分片采样。
     */
    private String buildResumeContext(GenerateQuestionRequest request) {
        String jdContent = request.getJdContent();

        if (jdContent != null && !jdContent.isBlank() && !"无".equals(jdContent)) {
            return ragService.retrieveContext(jdContent);
        }

        log.info("JD为空，回退到文档分片采样: documentId={}", request.getDocumentId());
        List<Chunk> chunks = chunkMapper.selectList(
                new LambdaQueryWrapper<Chunk>()
                        .eq(Chunk::getDocumentId, request.getDocumentId())
                        .orderByAsc(Chunk::getChunkIndex)
                        .last("LIMIT " + DOCUMENT_CHUNK_SAMPLE_SIZE));

        if (chunks.isEmpty()) {
            return PromptTemplates.RAG_NO_RESULT;
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < chunks.size(); i++) {
            sb.append("【简历片段").append(i + 1).append("】\n")
                    .append(chunks.get(i).getContent()).append("\n\n");
        }
        log.info("文档分片采样: documentId={}, 采样{}片/共{}片",
                request.getDocumentId(), chunks.size(),
                chunkMapper.selectCount(new LambdaQueryWrapper<Chunk>()
                        .eq(Chunk::getDocumentId, request.getDocumentId())));
        return sb.toString();
    }

    private String buildGeneratePrompt(String jdTitle, String jdContent, String resumeContext,
                                       int count, String[] types) {
        String typeInstruction = buildTypeInstruction(types, count);

        return String.format(promptTemplateService.get("QUESTION_BANK_GENERATE_PROMPT"),
                count, count, typeInstruction, jdTitle, jdContent, resumeContext);
    }

    private String buildTypeInstruction(String[] types, int count) {
        return PromptTemplates.buildTypeInstruction(types, count);
    }

    private List<ParsedQuestion> parseQuestionsJson(String response, int expectedCount) {
        List<ParsedQuestion> result = new ArrayList<>();

        JsonNode root = parseJsonArray(response);

        if (root == null) {
            String extracted = JsonParseUtils.extractJsonArray(response);
            if (extracted != null) {
                root = parseJsonArray(extracted);
            }
        }

        if (root == null) {
            throw new BusinessException(ResultCode.LLM_ERROR, "AI生成的题目格式解析失败，请重试");
        }

        for (JsonNode node : root) {
            String type = node.has("type") ? node.get("type").asText().trim() : "tech";
            if (!"tech".equals(type) && !"project".equals(type) && !"behavior".equals(type) && !"textbook".equals(type)) {
                type = "tech";
            }

            String question = node.has("question") ? node.get("question").asText().trim() : "";
            String standardAnswer = node.has("standardAnswer") ? node.get("standardAnswer").asText().trim() : "";

            if (question.isEmpty() || standardAnswer.isEmpty()) {
                log.warn("跳过无效题目元素: type={}, hasQuestion={}, hasAnswer={}",
                        type, !question.isEmpty(), !standardAnswer.isEmpty());
                continue;
            }

            int difficulty = 1;
            if (node.has("difficulty")) {
                difficulty = Math.max(1, Math.min(3, node.get("difficulty").asInt(1)));
            }

            result.add(new ParsedQuestion(type, question, standardAnswer, difficulty));

            if (result.size() >= expectedCount) {
                break;
            }
        }

        if (result.isEmpty()) {
            throw new BusinessException(ResultCode.LLM_ERROR, "AI生成的题目数量为0，请重试");
        }

        log.info("JSON解析成功: 期望{}题，实际解析{}题", expectedCount, result.size());
        return result;
    }

    private JsonNode parseJsonArray(String text) {
        return JsonParseUtils.parseJsonArray(text, objectMapper);
    }

    private QuestionVO toVO(QuestionBank qb) {
        return QuestionVO.builder()
                .id(qb.getId())
                .questionType(qb.getQuestionType())
                .question(qb.getQuestion())
                .standardAnswer(qb.getStandardAnswer())
                .difficulty(qb.getDifficulty())
                .jdTitle(qb.getJdTitle())
                .createdTime(qb.getCreatedTime())
                .build();
    }

}
