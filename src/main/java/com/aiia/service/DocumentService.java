package com.aiia.service;

import com.aiia.dto.AnalyzeJdVO;
import com.aiia.dto.AnalyzeResumeVO;
import com.aiia.dto.DocumentProcessMessage;
import com.aiia.dto.DocumentVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.springframework.web.multipart.MultipartFile;

/**
 * 知识库文档服务接口
 */
public interface DocumentService {

    /** 上传文件文档 */
    DocumentVO uploadDocument(MultipartFile file, Long userId, String title);

    /** 粘贴文本文档 */
    DocumentVO createTextDocument(String title, String content, Long userId);

    /** 分页查询 */
    Page<DocumentVO> listDocuments(int page, int size, Long userId);

    /** 删除文档 */
    void deleteDocument(Long id, Long userId);

    /** AI 解析 JD 为结构化数据 */
    AnalyzeJdVO analyzeJd(String jdContent);

    /** AI 解析简历为结构化数据 */
    AnalyzeResumeVO analyzeResume(Long documentId, Long userId);

    /** 异步处理文档内容（由MQ消费者调用） */
    void processDocumentContent(DocumentProcessMessage message);

    /** 重试失败的文档处理 */
    void retryDocument(Long id, Long userId);
}
