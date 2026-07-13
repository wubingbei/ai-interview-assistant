package com.aiia.task;

import com.aiia.entity.Document;
import com.aiia.mapper.DocumentMapper;
import com.aiia.service.impl.DocumentServiceImpl;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 文档处理可靠性兜底定时任务。
 * <p>
 * 每分钟扫描一次，覆盖两类场景：
 * <ol>
 *   <li>超时检测：status=1（处理中）且停留超过 30 分钟的文档，标记为失败并纳入自动重试</li>
 *   <li>自动重试：status=3（失败）且 retry_count &lt; 3 的文档，清理旧数据后重新投递 MQ</li>
 * </ol>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentProcessScheduler {

    private final DocumentMapper documentMapper;
    private final DocumentServiceImpl documentService;

    /** 超时阈值（分钟） */
    private static final int TIMEOUT_MINUTES = 30;
    /** 最大自动重试次数 */
    private static final int MAX_RETRY = 3;
    /** 每秒毫秒 = 60，方便读 */
    private static final long MS_PER_MINUTE = 60_000L;

    @Scheduled(fixedDelay = 60_000)
    public void scanStuckAndRetry() {
        // 扫描 A：超时检测
        detectTimeoutDocs();
        // 扫描 B：自动重试
        autoRetryFailedDocs();
    }

    /**
     * 将 status=1 且 updated_time 超过阈值（30分钟）的文档标记为失败。
     * 这些文档的 MQ 消息可能已丢失（消费者宕机/卡死），需要重新投递。
     */
    private void detectTimeoutDocs() {
        List<Document> stuckDocs = documentMapper.selectList(
                new LambdaQueryWrapper<Document>()
                        .eq(Document::getStatus, 1)
                        .apply("updated_time < NOW() - INTERVAL " + TIMEOUT_MINUTES + " MINUTE"));
        if (stuckDocs.isEmpty()) return;

        log.warn("检测到 {} 个超时文档（status=1 超过 {} 分钟），将标记为失败", stuckDocs.size(), TIMEOUT_MINUTES);
        for (Document doc : stuckDocs) {
            doc.setStatus(3);
            doc.setErrorMsg("处理超时（超过 " + TIMEOUT_MINUTES + " 分钟未完成）");
            documentMapper.updateById(doc);
            log.info("超时文档已标记失败: id={}, name={}", doc.getId(), doc.getFileName());
        }
    }

    /**
     * 对 status=3 且 retry_count < MAX_RETRY 的失败文档自动重试。
     * 重试由 {@link DocumentServiceImpl#autoRetry} 完成（清理+重投+递增计数）。
     */
    private void autoRetryFailedDocs() {
        List<Document> failedDocs = documentMapper.selectList(
                new LambdaQueryWrapper<Document>()
                        .eq(Document::getStatus, 3)
                        .lt(Document::getRetryCount, MAX_RETRY));
        if (failedDocs.isEmpty()) return;

        log.info("检测到 {} 个失败文档待自动重试", failedDocs.size());
        for (Document doc : failedDocs) {
            try {
                documentService.autoRetry(doc);
            } catch (Exception e) {
                log.error("文档自动重试失败: id={}", doc.getId(), e);
            }
        }
    }
}
