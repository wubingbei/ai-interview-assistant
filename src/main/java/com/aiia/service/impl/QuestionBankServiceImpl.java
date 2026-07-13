package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.GenerateQuestionRequest;
import com.aiia.dto.QuestionVO;
import com.aiia.entity.Chunk;
import com.aiia.entity.QuestionBank;
import com.aiia.entity.InterviewChat;
import com.aiia.entity.InterviewRecord;
import com.aiia.exception.BusinessException;
import com.aiia.mapper.ChunkMapper;
import com.aiia.mapper.DocumentMapper;
import com.aiia.mapper.InterviewChatMapper;
import com.aiia.mapper.InterviewRecordMapper;
import com.aiia.mapper.QuestionBankMapper;
import com.aiia.response.ResultCode;
import com.aiia.service.AiInvoker;
import com.aiia.service.PromptTemplateService;
import com.aiia.service.QuestionBankService;
import com.aiia.service.RagService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;

/**
 * AI题库服务实现
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class QuestionBankServiceImpl implements QuestionBankService {

    private final QuestionBankMapper questionBankMapper;
    private final DocumentMapper documentMapper;
    private final ChunkMapper chunkMapper;
    private final InterviewRecordMapper recordMapper;
    private final InterviewChatMapper chatMapper;
    private final AiInvoker aiInvoker;
    private final RagService ragService;
    private final PromptTemplateService promptTemplateService;
    private final ObjectMapper objectMapper;
    private static final String[] DEFAULT_TYPES = PromptTemplates.QUESTION_TYPES;
    private static final int DOCUMENT_CHUNK_SAMPLE_SIZE = 8;

    // ==================== 1. 生成题目 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public List<QuestionVO> generateQuestions(GenerateQuestionRequest request, Long userId) {
        int count = Math.max(1, Math.min(
                request.getQuestionCount() != null ? request.getQuestionCount() : 5, 10));

        // 校验简历归属
        validateDocumentOwnership(request.getDocumentId(), userId);

        // 确定题目类型
        List<String> types = (request.getTypes() != null && !request.getTypes().isEmpty())
                ? request.getTypes().stream()
                    .filter(t -> PromptTemplates.TYPE_TECH.equals(t) || PromptTemplates.TYPE_PROJECT.equals(t)
                            || PromptTemplates.TYPE_BEHAVIOR.equals(t) || PromptTemplates.TYPE_TEXTBOOK.equals(t))
                    .toList()
                : List.of(DEFAULT_TYPES);
        if (types.isEmpty()) {
            types = List.of(DEFAULT_TYPES);
        }

        // RAG 检索简历上下文（JD 为空时直接从文档分片构建）
        String resumeContext = buildResumeContext(request);

        // 构建 prompt 并调用 LLM
        String prompt = buildGeneratePrompt(
                request.getJdTitle(), request.getJdContent(), resumeContext, count, types.toArray(new String[0]));
        String response;
        try {
            response = aiInvoker.call(prompt, "generateQuestions");
            log.info("题库生成 LLM 响应长度: {}", response != null ? response.length() : 0);
        } catch (Exception e) {
            log.error("LLM题库生成失败", e);
            throw new BusinessException(ResultCode.LLM_ERROR, "大模型调用失败: " + e.getMessage());
        }

        // 解析 JSON 数组
        List<ParsedQuestion> parsed = parseQuestionsJson(response, count);

        // 逐条入库
        List<QuestionVO> result = new ArrayList<>();
        for (ParsedQuestion pq : parsed) {
            QuestionBank qb = new QuestionBank();
            qb.setUserId(userId);
            qb.setQuestionType(pq.type);
            qb.setQuestion(pq.question);
            qb.setStandardAnswer(pq.standardAnswer);
            qb.setDifficulty(pq.difficulty);
            qb.setJdTitle(request.getJdTitle());
            qb.setJdContent(request.getJdContent());
            questionBankMapper.insert(qb);
            result.add(toVO(qb));
            log.info("题库题目入库: id={}, type={}, difficulty={}", qb.getId(), qb.getQuestionType(), qb.getDifficulty());
        }

        log.info("题库生成完成: userId={}, count={}, types={}", userId, result.size(), types);
        return result;
    }

    // ==================== 2. 题目列表 ====================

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

    // ==================== 3. 题目详情 ====================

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

    // ==================== 4. 删除题目 ====================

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

    // ==================== 5. 重新生成标准答案 ====================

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
            // 清理可能的 markdown 前缀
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

    // ==================== 6. 面试题保存到题库 ====================

    @Override
    @Transactional(rollbackFor = Exception.class)
    public QuestionVO saveFromInterview(Long chatId, Long userId) {
        // 校验题目归属
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试题目不存在");
        }
        InterviewRecord record = recordMapper.selectById(chat.getRecordId());
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试记录不存在");
        }

        // 检查是否已存在于题库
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
        qb.setDifficulty(2); // 默认中等难度
        qb.setJdTitle(record.getJdTitle());
        qb.setJdContent(record.getJdContent());
        questionBankMapper.insert(qb);

        log.info("面试题已保存到题库: chatId={}, userId={}", chatId, userId);
        return toVO(qb);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public int saveAllFromInterview(Long recordId, Long userId) {
        // 校验面试归属
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试记录不存在");
        }

        // 查询所有已作答的题目
        List<InterviewChat> chats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .isNotNull(InterviewChat::getAiQuestion)
                        .orderByAsc(InterviewChat::getQuestionIndex));

        int saved = 0;
        for (InterviewChat chat : chats) {
            // 跳过已在题库中的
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

    /**
     * 校验文档归属（复用自 InterviewServiceImpl）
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
     * 构建简历上下文：JD 有意义时走 RAG 混合检索，JD 为空时直接从文档分片采样。
     * 避免 JD 为空导致向量检索无结果 → LLM 无米下锅返回空数组。
     */
    private String buildResumeContext(GenerateQuestionRequest request) {
        String jdContent = request.getJdContent();

        // JD 有意义：走正常的 RAG 混合检索
        if (jdContent != null && !jdContent.isBlank() && !"无".equals(jdContent)) {
            return ragService.retrieveContext(jdContent);
        }

        // JD 为空：直接从文档分片采样，至少让 LLM 能看到简历内容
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

    /**
     * 构建生成题目的 prompt
     */
    private String buildGeneratePrompt(String jdTitle, String jdContent, String resumeContext,
                                       int count, String[] types) {
        String typeInstruction = buildTypeInstruction(types, count);

        return String.format(promptTemplateService.get("QUESTION_BANK_GENERATE_PROMPT"),
                count, count, typeInstruction, jdTitle, jdContent, resumeContext);
    }

    /**
     * 构建类型分配指令
     */
    private String buildTypeInstruction(String[] types, int count) {
        return PromptTemplates.buildTypeInstruction(types, count);
    }

    /**
     * 解析 LLM 返回的 JSON 数组
     */
    private List<ParsedQuestion> parseQuestionsJson(String response, int expectedCount) {
        List<ParsedQuestion> result = new ArrayList<>();

        // 第1层：直接解析
        JsonNode root = parseJsonArray(response);

        // 第2层：提取 [...] 后重试
        if (root == null) {
            String extracted = extractJsonArray(response);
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

            // 跳过必填字段为空的元素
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

            // 达到预期数量则停止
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

    /**
     * 尝试将字符串解析为 JSON 数组节点
     */
    private JsonNode parseJsonArray(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(text.trim());
            if (node.isArray()) {
                return node;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 从文本中提取 JSON 数组（第一个 [ 到最后一个 ]）
     */
    private String extractJsonArray(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        int start = text.indexOf('[');
        int end = text.lastIndexOf(']');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return null;
    }

    /**
     * Entity → VO 转换
     */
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

    // ==================== 内部记录类 ====================

    private record ParsedQuestion(String type, String question, String standardAnswer, int difficulty) {}
}
