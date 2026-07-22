package com.aiia.task;

import com.aiia.config.RabbitMQConfig;
import com.aiia.dto.InterviewScoreMessage;
import com.aiia.entity.InterviewChat;
import com.aiia.entity.InterviewRecord;
import com.aiia.mapper.InterviewChatMapper;
import com.aiia.mapper.InterviewRecordMapper;
import com.aiia.service.impl.InterviewServiceImpl;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 面试评分可靠性兜底定时任务。
 * <p>
 * 每分钟扫描一次，覆盖三类恢复场景：
 * <ol>
 *   <li>超时检测：score_status=SCORING 且停留超过 5 分钟 → 标记 FAILED</li>
 *   <li>自动重试：score_status=FAILED 且 retry_count &lt; 3 → 重新投递 MQ</li>
 *   <li>自动定稿：所有 chat 均为 DONE 但 record 未结束 → 触发 finishInterview</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InterviewScoreScheduler {

    private final InterviewChatMapper chatMapper;
    private final InterviewRecordMapper recordMapper;
    private final RabbitTemplate rabbitTemplate;
    private final InterviewServiceImpl interviewService;

    /** SCORING 超时阈值（分钟） */
    private static final int SCORING_TIMEOUT_MINUTES = 5;

    /** 最大自动重试次数 */
    private static final int MAX_RETRY = 3;

    @Scheduled(fixedDelay = 60_000)
    public void scanAndRecover() {
        detectStuckScoring();
        autoRetryFailed();
        autoFinishInterviews();
    }

    /**
     * 扫描 A：将 SCORING 超过阈值的 chat 标记为 FAILED。
     * 覆盖场景：消费者崩溃/卡死导致永久停留在 SCORING。
     */
    private void detectStuckScoring() {
        List<InterviewChat> stuck = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_SCORING)
                        .apply("updated_time < NOW() - INTERVAL " + SCORING_TIMEOUT_MINUTES + " MINUTE"));
        if (stuck.isEmpty()) return;

        log.warn("检测到 {} 个超时评分（SCORING > {} 分钟），标记 FAILED", stuck.size(), SCORING_TIMEOUT_MINUTES);
        for (InterviewChat c : stuck) {
            c.setScoreStatus(InterviewChat.SCORE_STATUS_FAILED);
            chatMapper.updateById(c);
            log.info("超时评分已标记 FAILED: chatId={}", c.getId());
        }
    }

    /**
     * 扫描 B：对 FAILED 且 retry_count < 3 的 chat 重新投递 MQ。
     */
    private void autoRetryFailed() {
        List<InterviewChat> failed = chatMapper.selectList(
                new LambdaQueryWrapper<InterviewChat>()
                        .eq(InterviewChat::getScoreStatus, InterviewChat.SCORE_STATUS_FAILED)
                        .lt(InterviewChat::getRetryCount, MAX_RETRY));
        if (failed.isEmpty()) return;

        log.info("检测到 {} 个失败评分待自动重试", failed.size());
        for (InterviewChat c : failed) {
            try {
                // 递增重试次数
                int newCount = (c.getRetryCount() != null ? c.getRetryCount() : 0) + 1;
                c.setRetryCount(newCount);
                chatMapper.updateById(c);

                // 判断是否为最后一题
                InterviewRecord record = recordMapper.selectById(c.getRecordId());
                if (record == null) continue;
                List<InterviewChat> allChats = chatMapper.selectList(
                        new LambdaQueryWrapper<InterviewChat>()
                                .eq(InterviewChat::getRecordId, c.getRecordId()));
                int total = allChats.size();
                int maxQuestions = record.getQuestionCount() != null ? record.getQuestionCount() : 5;
                boolean isLast = total >= maxQuestions;

                // 重新投递 MQ
                InterviewScoreMessage msg = InterviewScoreMessage.builder()
                        .chatId(c.getId())
                        .recordId(c.getRecordId())
                        .isLastQuestion(isLast)
                        .build();
                rabbitTemplate.convertAndSend(
                        RabbitMQConfig.INTERVIEW_SCORE_EXCHANGE,
                        RabbitMQConfig.INTERVIEW_SCORE_ROUTING_KEY, msg);
                log.info("失败评分已重试: chatId={}, retryCount={}", c.getId(), newCount);
            } catch (Exception e) {
                log.error("评分自动重试失败: chatId={}", c.getId(), e);
            }
        }
    }

    /**
     * 扫描 C：所有 chat 均 DONE 但 record 未结束 → 触发定稿。
     * 覆盖场景：末题消费者在 ACK 后、finishInterview 前崩溃，由调度器兜底。
     */
    private void autoFinishInterviews() {
        List<InterviewRecord> pending = recordMapper.selectList(
                new LambdaQueryWrapper<InterviewRecord>()
                        .eq(InterviewRecord::getStatus, 0));
        if (pending.isEmpty()) return;

        for (InterviewRecord record : pending) {
            try {
                List<InterviewChat> chats = chatMapper.selectList(
                        new LambdaQueryWrapper<InterviewChat>()
                                .eq(InterviewChat::getRecordId, record.getId()));
                if (chats.isEmpty()) continue;

                boolean allDone = chats.stream()
                        .allMatch(c -> InterviewChat.SCORE_STATUS_DONE.equals(c.getScoreStatus()));
                if (allDone) {
                    log.info("调度器自动触发定稿: recordId={}, chatCount={}", record.getId(), chats.size());
                    interviewService.finishInterview(record, record.getId());
                }
            } catch (Exception e) {
                log.error("调度器自动定稿失败: recordId={}", record.getId(), e);
            }
        }
    }
}
