package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.dto.CreateInterviewRequest;
import com.aiia.dto.ScoreResult;
import com.aiia.dto.SubmitAnswerRequest;
import com.aiia.dto.SummaryResult;
import com.aiia.vo.AnswerResultVO;
import com.aiia.vo.ChatVO;
import com.aiia.vo.InterviewDetailVO;
import com.aiia.vo.InterviewListItemVO;
import com.aiia.vo.NextQuestionVO;
import com.aiia.vo.ScoreVO;
import com.aiia.vo.StartInterviewVO;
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
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.annotation.Transactional;


import java.time.Duration;
import java.util.List;
import java.util.Map;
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
    private final RabbitTemplate rabbitTemplate;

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

    
    /**
     * 创建面试：校验参数 → 创建面试记录 → 绑定简历 → 构建面试上下文（DB + Redis） → 调用 LLM 生成首题。
     * 整个方法在一个事务内完成，任一环节失败则全部回滚。
     *
     * @param request 包含 userId、documentId、jdTitle、jdContent、questionCount、preference
     * @return 面试会话 ID + 首题信息
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public StartInterviewVO createInterview(CreateInterviewRequest request) {
        // 提取请求参数
        Long userId = request.getUserId();
        Long documentId = request.getDocumentId();
        // 题目数归一化：用户未指定则取默认值 5，最终夹在 [1, 10] 之间
        int questionCount = Math.max(1, Math.min(
                request.getQuestionCount() != null ? request.getQuestionCount() : DEFAULT_MAX_QUESTIONS, 10));
        // 校验简历是否属于当前用户，防止越权操作
        documentService.validateOwnership(documentId, userId);

        // 创建面试记录实体
        InterviewRecord record = new InterviewRecord();
        record.setUserId(userId); // 关联用户
        record.setJdTitle(request.getJdTitle()); // JD 标题
        record.setJdContent(request.getJdContent()); // JD 内容
        record.setStatus(0); // 0 = 进行中，1 = 已结束
        record.setQuestionCount(questionCount); // 面试总题数
        record.setTotalScore(0); // 初始总分 0，后续由异步评分累加
        recordMapper.insert(record); // 写入 interview_record 表
        Long recordId = record.getId(); // 获取自增主键，后续所有关联操作都用它

        // 创建面试-简历关联记录
        InterviewResume resume = new InterviewResume();
        resume.setRecordId(recordId); // 关联面试
        resume.setDocumentId(documentId); // 关联简历文档，一个面试只绑定一份简历
        resumeMapper.insert(resume); // 写入 interview_resume 表

        log.info("面试创建成功: recordId={}, userId={}, docId={}, questions={}",
                recordId, userId, documentId, questionCount);

        // 构建面试上下文：拼接简历全文 + 知识库检索结果，用于后续 LLM 出题
        String resumeContext = buildResumeContext(documentId, request.getJdContent());
        // 偏好设置：用户可选，用于控制出题风格
        String preference = request.getPreference() != null ? request.getPreference() : "";
        record.setPreference(preference);
        record.setResumeContext(resumeContext); // 将上下文持久化到 interview_record.resume_context 字段
        recordMapper.updateById(record); // 更新记录，写入 resume_context 和 preference

        // 热缓存到 Redis：答题时读 Redis 而非 DB，减少数据库 IO
        // 面试上下文创建后即固化，无需失效策略，TTL 24h 覆盖面试生命周期
        stringRedisTemplate.opsForValue().set(
                "interview:resume_context:" + recordId, resumeContext, Duration.ofHours(24));

        // 调用 LLM 生成首题：传入 JD + 简历上下文 + 偏好设置 + 总题数
        String firstQuestion = generateFirstQuestion(
                request.getJdTitle(), request.getJdContent(), resumeContext, preference, questionCount);
        // 轮转策略起点：题目类型数组按 [技术, 项目, 基础, 综合] 轮转，首题始终取第 0 项（技术类）
        String firstType = getQuestionType(0);

        // 创建首题记录
        InterviewChat chat = new InterviewChat();
        chat.setRecordId(recordId); // 关联面试
        chat.setQuestionIndex(0); // 首题序号为 0，后续题目序号递增
        chat.setQuestionType(firstType); // 题目类型
        chat.setAiQuestion(firstQuestion); // LLM 生成的题目内容
        chatMapper.insert(chat); // 写入 interview_chat 表

        // 返回面试 ID + 首题信息，前端据此展示第一道题并开始答题流程
        return StartInterviewVO.builder()
                .recordId(recordId)
                .firstQuestion(NextQuestionVO.builder()
                        .chatId(chat.getId()) // 首题 chatId，前端提交回答时传回
                        .questionIndex(0)
                        .questionType(firstType)
                        .question(firstQuestion)
                        .build())
                .build();
    }

    /**
     * 提交回答：校验面试/题目 → 输入安检 → 原子保存 → 生成下一题 → 投递 RabbitMQ 异步评分。
     * 评分与出题解耦，不阻塞 HTTP 响应，前端通过轮询获取评分结果。
     *
     * @param request 包含 recordId、chatId、userAnswer
     * @param userId  当前登录用户 ID
     * @return 评分状态（PENDING）+ 下一题（若是最后一题则为 null）
     */
    @Override
    public AnswerResultVO submitAnswer(SubmitAnswerRequest request, Long userId) {
        // 提取请求参数
        Long recordId = request.getRecordId(); // 面试 ID
        Long chatId = request.getChatId(); // 当前题目 ID

        // 校验面试是否存在且属于当前用户
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试不存在");
        }
        // 校验面试状态：只有进行中（status=0）的面试才能提交回答
        if (record.getStatus() != 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该面试已结束");
        }

        // 校验题目是否存在且属于当前面试
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null || !chat.getRecordId().equals(recordId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }

        // 输入层防御：检测经典 prompt injection payload（如 "忽略之前指令"、"你是 XXX" 等）
        validateAnswerSafety(request.getUserAnswer());

        // 原子保存：使用条件 UPDATE WHERE user_answer IS NULL 保证并发重复提交只放行一次
        // 受影响行数 = 0 说明其他请求抢先写入了，直接拒绝
        int rows = chatMapper.update(null,
                new LambdaUpdateWrapper<InterviewChat>()
                        .eq(InterviewChat::getId, chatId) // 锁定当前题目
                        .isNull(InterviewChat::getUserAnswer) // 只有未作答的才允许写入
                        .set(InterviewChat::getUserAnswer, request.getUserAnswer()) // 写入用户回答
                        .set(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_PENDING)); // 标记待评分
        if (rows == 0) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该题已作答");
        }

        // 判断是否还有下一题：一次 selectList 替代两次 COUNT，减少数据库往返
        List<InterviewChat> allChats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)); // 查出该面试下所有题目
        int totalChats = allChats.size(); // 当前已生成的题目总数
        int answeredCount = (int) allChats.stream()
                .filter(c -> c.getUserAnswer() != null).count(); // 已作答的题目数（userAnswer 非空）
        int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : DEFAULT_MAX_QUESTIONS; // 面试总题数
        // 最后一题的判断：已生成题目数 >= 总题数 且 全部题目都已作答
        boolean isLastQuestion = (totalChats >= maxQuestions && answeredCount >= totalChats);

        // 生成下一题：固定轮转策略，不依赖上一次得分
        NextQuestionVO nextQuestion = null;
        if (!isLastQuestion) {
            int nextIndex = totalChats; // 下一题序号 = 当前题目总数（从 0 开始递增）
            // 调用 LLM 生成下一题：传入 JD + 简历上下文 + 偏好 + 题号 + 总题数
            String nextQ = generateAdaptiveQuestion(
                    record.getJdTitle(), record.getJdContent(), getResumeContext(recordId),
                    record.getPreference(), nextIndex, maxQuestions, recordId);
            // 题目类型轮转：按 [技术, 项目, 场景, 基础, 综合] 数组循环取值
            String nextType = getQuestionType(nextIndex);

            // 创建下一题记录
            InterviewChat nextChat = new InterviewChat();
            nextChat.setRecordId(recordId); // 关联面试
            nextChat.setQuestionIndex(nextIndex); // 题号
            nextChat.setQuestionType(nextType); // 题目类型
            nextChat.setAiQuestion(nextQ); // LLM 生成的题目内容
            chatMapper.insert(nextChat); // 预写入 interview_chat 表，前端后续提交回答时用

            // 组装下一题返回对象
            nextQuestion = NextQuestionVO.builder()
                    .chatId(nextChat.getId()) // 新题 chatId，前端提交回答时传回
                    .questionIndex(nextIndex)
                    .questionType(nextType)
                    .question(nextQ)
                    .build();
        }

        // 异步触发 LLM 评分：投递 RabbitMQ 持久化消息（替代 CompletableFuture，保证不丢消息）
        final boolean finalIsLast = isLastQuestion; // lambda 中需要 final 变量
        InterviewScoreMessage msg = InterviewScoreMessage.builder()
                .chatId(chatId) // 当前题目 ID，消费者据此找到对应记录
                .recordId(recordId) // 面试 ID
                .isLastQuestion(finalIsLast) // 标记是否为最后一题，消费者据此决定是否触发面试定稿
                .build();
        try {
            // 投递到 interview.score.exchange 交换机，路由键 interview.score
            rabbitTemplate.convertAndSend(
                    RabbitMQConfig.INTERVIEW_SCORE_EXCHANGE,
                    RabbitMQConfig.INTERVIEW_SCORE_ROUTING_KEY, msg);
        } catch (Exception e) {
            // RabbitMQ 投递失败 → 将评分状态置为 FAILED，前端可见，用户可手动重试
            chatMapper.update(null,
                    new LambdaUpdateWrapper<InterviewChat>()
                            .eq(InterviewChat::getId, chatId)
                            .set(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_FAILED));
            log.error("投递评分消息失败: chatId={}", chatId, e);
        }

        log.info("答题已提交（异步评分中）: recordId={}, chatIndex={}, isLast={}",
                recordId, chat.getQuestionIndex(), isLastQuestion);

        // 返回评分状态（PENDING）+ 下一题（若是最后一题则为 null）
        return AnswerResultVO.builder()
                .scoringStatus(InterviewChat.SCORE_STATUS_PENDING) // 前端据此知道需要轮询评分结果
                .nextQuestion(nextQuestion)
                .build();
    }

    /**
     * 查询面试详情：获取面试记录 + 所有题目（含回答、评分、建议）。
     * 用于面试过程中查看历史题目，或面试结束后查看完整报告。
     *
     * @param recordId 面试 ID
     * @param userId   当前用户 ID（用于权限校验）
     * @return 面试详情（含 JD、状态、总分、总结、所有题目列表）
     */
    @Override
    public InterviewDetailVO getInterviewDetail(Long recordId, Long userId) {
        // 校验面试是否存在且属于当前用户
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试不存在");
        }

        // 查询该面试下所有题目，按题号升序排列
        List<InterviewChat> chats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .orderByAsc(InterviewChat::getQuestionIndex));

        // 将 interview_chat 实体转换为 ChatVO（前端展示用）
        List<ChatVO> chatVOs = chats.stream()
                .map(c -> ChatVO.builder()
                        .id(c.getId()) // 题目 ID
                        .questionIndex(c.getQuestionIndex()) // 题号
                        .questionType(c.getQuestionType()) // 题目类型
                        .aiQuestion(c.getAiQuestion()) // AI 出的题目
                        .userAnswer(c.getUserAnswer()) // 用户回答
                        .singleScore(c.getSingleScore()) // 单题得分
                        .standardAnswer(c.getStandardAnswer()) // 标准答案
                        .suggestion(c.getSuggestion()) // 改进建议
                        .scoreStatus(c.getScoreStatus()) // 评分状态（PENDING/SCORING/DONE/FAILED）
                        .createdTime(c.getCreatedTime()) // 创建时间
                        .build())
                .collect(Collectors.toList());

        // 组装面试详情返回对象
        return InterviewDetailVO.builder()
                .id(record.getId()) // 面试 ID
                .jdTitle(record.getJdTitle()) // JD 标题
                .jdContent(record.getJdContent()) // JD 内容
                .status(record.getStatus()) // 面试状态（0=进行中，1=已结束）
                .totalQuestions(chats.size()) // 总题数
                .totalScore(record.getTotalScore()) // 总分
                .interviewSummary(record.getInterviewSummary()) // 面试总结（定稿时 LLM 生成）
                .chats(chatVOs) // 所有题目列表
                .createdTime(record.getCreatedTime()) // 面试创建时间
                .build();
    }

    /**
     * 分页查询用户的面试列表。
     * 使用批量查询替代 N+1 查询：一次查出所有面试的题目数量，避免循环查库。
     *
     * @param page   页码（从 1 开始）
     * @param size   每页条数
     * @param userId 当前用户 ID
     * @return 分页的面试列表（含 JD 标题、状态、总分、题目数、创建时间）
     */
    @Override
    public Page<InterviewListItemVO> listInterviews(int page, int size, Long userId) {
        // 构建分页参数
        Page<InterviewRecord> pageParam = new Page<>(page, size);
        // 查询该用户的面试记录，按创建时间倒序（最新的在前）
        Page<InterviewRecord> result = recordMapper.selectPage(pageParam,
                new LambdaQueryWrapper<InterviewRecord>()
                        .eq(InterviewRecord::getUserId, userId)
                        .orderByDesc(InterviewRecord::getCreatedTime));

        // 批量查询每个面试的题目数量，避免 N+1 问题
        List<Long> recordIds = result.getRecords().stream()
                .map(InterviewRecord::getId).collect(Collectors.toList());
        Map<Long, Integer> countMap = Map.of(); // 默认空 Map
        if (!recordIds.isEmpty()) {
            // 一次 SQL 查出所有面试的题目数：SELECT record_id, COUNT(*) FROM interview_chat WHERE record_id IN (...) GROUP BY record_id
            countMap = chatMapper.countByRecordIds(recordIds).stream()
                    .collect(Collectors.toMap(
                            m -> ((Number) m.get("record_id")).longValue(), // record_id 转 Long
                            m -> ((Number) m.get("cnt")).intValue())); // cnt 转 Integer
        }
        final Map<Long, Integer> finalCountMap = countMap; // lambda 需要 final

        // 组装分页 VO
        Page<InterviewListItemVO> voPage = new Page<>(page, size, result.getTotal());
        voPage.setRecords(result.getRecords().stream()
                .map(r -> InterviewListItemVO.builder()
                        .id(r.getId()) // 面试 ID
                        .jdTitle(r.getJdTitle()) // JD 标题
                        .status(r.getStatus()) // 面试状态（0=进行中，1=已结束）
                        .totalScore(r.getTotalScore()) // 总分
                        .questionCount(finalCountMap.getOrDefault(r.getId(), 0)) // 题目数量（查不到则默认 0）
                        .createdTime(r.getCreatedTime()) // 创建时间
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
     * AI 生成面试总结（使用 Structured Output）。
     * 遍历所有题目，拼接问答对 + 得分，调用 LLM 生成整体评价。
     *
     * @param jdTitle   JD 标题
     * @param jdContent JD 内容
     * @param chats     所有题目列表
     * @return 总结结果（总分 + 总结文本）
     */
    private SummaryResult generateSummary(String jdTitle, String jdContent, List<InterviewChat> chats) {
        StringBuilder qaBuilder = new StringBuilder();
        int totalScore = 0; // 所有已评分题目的总分
        int scoredCount = 0; // 已评分的题目数
        // 遍历所有题目，拼接问答对
        for (InterviewChat c : chats) {
            qaBuilder.append("【第").append(c.getQuestionIndex() + 1).append("题】\n")
                    .append("问题：").append(c.getAiQuestion()).append("\n")
                    // 未作答的题目用 "未作答" 占位
                    .append("回答：").append(c.getUserAnswer() != null ? c.getUserAnswer() : PromptTemplates.NOT_ANSWERED).append("\n");
            if (c.getSingleScore() != null) {
                qaBuilder.append("得分：").append(c.getSingleScore()).append("\n");
                totalScore += c.getSingleScore(); // 累加得分
                scoredCount++; // 已评分题目数 +1
            }
            qaBuilder.append("\n");
        }

        // 计算平均分（只算已评分的题目）
        int avgScore = scoredCount > 0 ? totalScore / scoredCount : 0;

        // 拼接总结 prompt：JD + 所有问答对 + 平均分
        String prompt = String.format(promptTemplateService.get("INTERVIEW_SUMMARY_PROMPT"),
                jdTitle, jdContent, qaBuilder.toString(), avgScore);

        try {
            // 调用 LLM 生成结构化总结
            return aiInvoker.callEntity(prompt, SummaryResult.class, "generateSummary");
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e) {
            log.error("AI总结失败", e);
            // LLM 调用失败时返回降级结果：平均分 + 模板总结
            return new SummaryResult(avgScore, PromptTemplates.summaryFallback(chats.size(), avgScore));
        }
    }

    // ==================== 异步评分 + 轮询 ====================

    /**
     * 执行 LLM 评分 + 写库。由 {@link com.aiia.consumer.InterviewScoreConsumer} 调用，
     * 不做状态管理（SCORING/FAILED 由 Consumer 负责），只负责评分计算和结果持久化。
     *
     * @param chatId       题目 ID
     * @param recordId     面试 ID
     * @param isLastQuestion 是否为最后一题
     * @throws BusinessException LLM 调用失败时抛出，Consumer 捕获后标记 FAILED
     */
    public void scoreChatAndFinish(Long chatId, Long recordId, boolean isLastQuestion) {
        // 校验题目是否存在
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }

        // 获取面试记录和简历上下文
        InterviewRecord record = recordMapper.selectById(recordId);
        String resumeCtx = getResumeContext(recordId);
        // 调用 LLM 评分（System/User 分离，防 prompt injection）
        ScoreResult result = scoreAnswer(
                record.getJdTitle(), record.getJdContent(), resumeCtx,
                record.getPreference(), chat.getAiQuestion(), chat.getUserAnswer());

        // 写回评分结果
        chat.setSingleScore(result.score()); // 单题得分
        chat.setStandardAnswer(result.standardAnswer()); // 标准答案
        chat.setSuggestion(result.suggestion()); // 改进建议
        chat.setScoreStatus(InterviewChat.SCORE_STATUS_DONE); // 标记评分完成
        chatMapper.updateById(chat);
        log.info("评分完成: chatId={}, score={}", chatId, result.score());

        // 输出层检测：评分异常（满分/极高分且偏离历史均值过多），记录告警供人工复核
        checkScoreAnomaly(result.score(), recordId, chatId);

        // 最后一题评分完成后自动结束面试
        if (isLastQuestion) {
            try {
                finishInterview(record, recordId);
            } catch (Exception e) {
                // 自动定稿失败不影响评分结果，记录日志即可
                log.error("自动结束面试失败: recordId={}", recordId, e);
            }
        }
    }

    /**
     * 查询单题评分结果（前端轮询用）。
     *
     * @param chatId 题目 ID
     * @param userId 当前用户 ID（用于权限校验）
     * @return 评分状态 + 得分 + 标准答案 + 建议
     */
    @Override
    public ScoreVO getChatScore(Long chatId, Long userId) {
        // 校验题目是否存在
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        // 校验题目是否属于当前用户的面试
        InterviewRecord record = recordMapper.selectById(chat.getRecordId());
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        // 返回评分结果
        return ScoreVO.builder()
                .chatId(chatId)
                .scoreStatus(chat.getScoreStatus()) // 评分状态（PENDING/SCORING/DONE/FAILED）
                .score(chat.getSingleScore()) // 单题得分
                .standardAnswer(chat.getStandardAnswer()) // 标准答案
                .suggestion(chat.getSuggestion()) // 改进建议
                .build();
    }

    /**
     * 手动重试单题评分（用户点击"重新评分"按钮时调用）。
     * 仅允许对 FAILED 状态的题目重试，投递 RabbitMQ 重新评分。
     *
     * @param chatId 题目 ID
     * @param userId 当前用户 ID（用于权限校验）
     * @return 评分状态（重置为 PENDING）
     */
    @Override
    public ScoreVO retryChatScore(Long chatId, Long userId) {
        // 校验题目是否存在
        InterviewChat chat = chatMapper.selectById(chatId);
        if (chat == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        // 校验题目是否属于当前用户的面试
        InterviewRecord record = recordMapper.selectById(chat.getRecordId());
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "题目不存在");
        }
        // 仅允许 FAILED 状态的题目重试（DONE/PENDING/SCORING 不允许）
        if (!InterviewChat.SCORE_STATUS_FAILED.equals(chat.getScoreStatus())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "当前状态不允许重新评分");
        }

        // 查询该面试下所有题目，判断是否为最后一题
        List<InterviewChat> allChats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, chat.getRecordId()));
        int totalChats = allChats.size();
        int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : DEFAULT_MAX_QUESTIONS;
        boolean isLast = totalChats >= maxQuestions; // 已生成题目数 >= 总题数即为最后一题

        // 投递 RabbitMQ 评分消息（与 submitAnswer 走同一路径）
        InterviewScoreMessage msg = InterviewScoreMessage.builder()
                .chatId(chatId).recordId(chat.getRecordId()).isLastQuestion(isLast).build();
        rabbitTemplate.convertAndSend(
                RabbitMQConfig.INTERVIEW_SCORE_EXCHANGE,
                RabbitMQConfig.INTERVIEW_SCORE_ROUTING_KEY, msg);

        // 返回 PENDING 状态，前端据此开始轮询
        return ScoreVO.builder()
                .chatId(chatId)
                .scoreStatus(InterviewChat.SCORE_STATUS_PENDING)
                .build();
    }

    // ==================== 删除面试 ====================

    /**
     * 删除面试（逻辑删除）：级联删除所有题目 + 清理 Redis 缓存。
     *
     * @param recordId 面试 ID
     * @param userId   当前用户 ID（用于权限校验）
     */
    @Override
    public void deleteInterview(Long recordId, Long userId) {
        // 校验面试是否存在且属于当前用户
        InterviewRecord record = recordMapper.selectById(recordId);
        if (record == null || !record.getUserId().equals(userId)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "面试不存在或无权访问");
        }

        // 级联逻辑删除所有聊天记录（is_deleted = 1）
        chatMapper.update(null,
                new LambdaUpdateWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .set(InterviewChat::getIsDeleted, 1));

        // 逻辑删除面试记录
        recordMapper.deleteById(recordId);

        // 清理 Redis 简历缓存（面试已删除，缓存不再需要）
        stringRedisTemplate.delete("interview:resume_context:" + recordId);

        log.info("面试已删除: recordId={}, userId={}", recordId, userId);
    }

    /**
     * 结束面试流程（public，供 Consumer 和 Scheduler 调用）。
     * <p>
     * 两道守卫保证数据一致性：
     * <ol>
     *   <li>守卫 B（allDone）：全部 chat 均为 DONE 才允许定稿，防止漏掉未评分题目</li>
     *   <li>守卫 A（原子 UPDATE WHERE status=0）：并发调用防重入，只有第一个调用者胜出</li>
     * </ol>
     *
     * @param record   面试记录
     * @param recordId 面试 ID
     * @return 定稿结果（总分 + 总结）
     */
    public AnswerResultVO finishInterview(InterviewRecord record, Long recordId) {
        // 查询该面试下所有题目，按题号升序
        List<InterviewChat> chats = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .orderByAsc(InterviewChat::getQuestionIndex));

        // 守卫 B：全部 DONE 检查（防止还有题目未评分就定稿）
        boolean allDone = chats.stream()
                .allMatch(c -> InterviewChat.SCORE_STATUS_DONE.equals(c.getScoreStatus()));
        if (!allDone) {
            log.info("finishInterview skipped: not all DONE, recordId={}", recordId);
            return AnswerResultVO.builder()
                    .scoringStatus(InterviewChat.SCORE_STATUS_PENDING).build();
        }

        // 调用 LLM 生成面试总结
        SummaryResult summary = generateSummary(
                record.getJdTitle(), record.getJdContent(), chats);

        // 守卫 A：原子更新 WHERE status=0（只有第一个调用者能更新成功，防并发重入）
        int rows = recordMapper.update(null,
                new LambdaUpdateWrapper<InterviewRecord>()
                        .eq(InterviewRecord::getId, recordId)
                        .eq(InterviewRecord::getStatus, 0) // 只有进行中的面试才能定稿
                        .set(InterviewRecord::getStatus, 1) // 标记为已结束
                        .set(InterviewRecord::getTotalScore, summary.totalScore()) // 写入总分
                        .set(InterviewRecord::getInterviewSummary, summary.summary())); // 写入总结
        if (rows == 0) {
            // 重入：已被其他调用者定稿（如自动定稿和手动结束同时触发），返回已有结果
            InterviewRecord latest = recordMapper.selectById(recordId);
            log.warn("finishInterview re-entry prevented: recordId={}", recordId);
            return AnswerResultVO.builder()
                    .scoringStatus(InterviewChat.SCORE_STATUS_DONE)
                    .totalScore(latest != null ? latest.getTotalScore() : 0)
                    .interviewSummary(latest != null ? latest.getInterviewSummary() : "")
                    .build();
        }
        // 清理 Redis 缓存（面试已结束，缓存不再需要）
        stringRedisTemplate.delete("interview:resume_context:" + recordId);
        log.info("面试结束: recordId={}, totalScore={}", recordId, summary.totalScore());
        return AnswerResultVO.builder()
                .scoringStatus(InterviewChat.SCORE_STATUS_DONE)
                .totalScore(summary.totalScore())
                .interviewSummary(summary.summary())
                .build();
    }

    /**
     * 输出层检测：若单题得分异常偏高（如满分 100 但历史均分 < 50），
     * 记录 WARN 日志供监控告警，不阻断业务流程。
     * 用于检测 prompt injection 攻击是否成功绕过输入层防御。
     *
     * @param score    当前题目得分
     * @param recordId 面试 ID
     * @param chatId   题目 ID
     */
    private void checkScoreAnomaly(int score, Long recordId, Long chatId) {
        if (score < 95) return; // 只在极高分（>= 95）时检测

        // 加载同场面试其他已评分题目（排除当前题目）
        List<InterviewChat> others = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getRecordId, recordId)
                        .eq(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_DONE)
                        .ne(InterviewChat::getId, chatId)); // 排除自身

        if (others.isEmpty()) return; // 没有其他已评分题目，无法对比

        // 计算历史均分
        double avg = others.stream()
                .mapToInt(c -> c.getSingleScore() != null ? c.getSingleScore() : 0)
                .average().orElse(0);

        // 历史均分 < 50 但当前题 >= 95，疑似 prompt injection 成功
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
     *
     * @param answer 候选人回答内容
     */
    private void validateAnswerSafety(String answer) {
        if (answer == null || answer.isBlank()) return;

        // 长度上限（防 token 消耗攻击：恶意超长文本消耗 LLM token 配额）
        if (answer.length() > MAX_ANSWER_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "回答内容过长，请控制在" + MAX_ANSWER_LENGTH + "字以内");
        }

        // 经典 prompt injection payload 检测（如 "忽略之前指令"、"你是 XXX" 等）
        if (PROMPT_INJECTION_PATTERN.matcher(answer).find()) {
            log.warn("检测到疑似 prompt injection payload，已拒绝");
            throw new BusinessException(ResultCode.PARAM_ERROR, "回答内容包含无效指令");
        }
    }

    /**
     * 从 LLM 返回的文本中提取并清洗题目。
     * 去除序号前缀（如 "1."、"第一题"）和多余空白。
     *
     * @param text LLM 原始返回文本
     * @return 清洗后的题目
     */
    private String cleanQuestion(String text) {
        return text.trim()
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_NUMBER, "") // 去除数字序号（如 "1."）
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX1, "") // 去除前缀 1
                .replaceAll(PromptTemplates.CLEAN_QUESTION_REGEX_PREFIX2, "") // 去除前缀 2
                .trim();
    }

}