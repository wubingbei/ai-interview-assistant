package com.aiia.service;

/**
 * 面试评估报告 PDF 导出服务。
 */
public interface PdfExportService {

    /**
     * 生成面试评估 PDF 报告。
     *
     * @param recordId 面试记录 ID
     * @param userId   当前用户 ID（权限校验）
     * @return PDF 字节数组，可直接写入 HTTP 响应
     */
    byte[] exportInterviewReport(Long recordId, Long userId);
}
