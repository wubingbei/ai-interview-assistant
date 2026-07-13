package com.aiia.controller;

import com.aiia.dto.*;
import com.aiia.response.Result;
import com.aiia.service.DocumentService;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@Slf4j
@RestController
@RequestMapping("/api/knowledge-base")
@RequiredArgsConstructor
public class   DocumentController {

    private final DocumentService documentService;
    private final HttpServletRequest request;

    private Long getUserId() {
        return (Long) request.getAttribute("userId");
    }

    /** 上传 PDF/文件简历 */
    @PostMapping("/documents")
    public Result<DocumentVO> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String title) {
        DocumentVO vo = documentService.uploadDocument(file, getUserId(), title);
        return Result.ok(vo);
    }

    /** 粘贴文本简历 */
    @PostMapping("/documents/text")
    public Result<DocumentVO> createFromText(@Valid @RequestBody PasteTextRequest req) {
        DocumentVO vo = documentService.createTextDocument(req.getTitle(), req.getContent(), getUserId());
        return Result.ok(vo);
    }

    /** 文档列表 */
    @GetMapping("/documents")
    public Result<Page<DocumentVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        return Result.ok(documentService.listDocuments(page, size, getUserId()));
    }

    /** 删除文档 */
    @DeleteMapping("/documents/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        documentService.deleteDocument(id, getUserId());
        return Result.ok();
    }

    /** AI 解析 JD */
    @PostMapping("/jd/analyze")
    public Result<AnalyzeJdVO> analyzeJd(@Valid @RequestBody AnalyzeJdRequest req) {
        return Result.ok(documentService.analyzeJd(req.getContent()));
    }

    /** AI 解析简历 */
    @PostMapping("/documents/{id}/analyze")
    public Result<AnalyzeResumeVO> analyzeResume(@PathVariable Long id) {
        return Result.ok(documentService.analyzeResume(id, getUserId()));
    }

    /** 重试失败的文档处理 */
    @PutMapping("/documents/{id}/retry")
    public Result<Void> retry(@PathVariable Long id) {
        documentService.retryDocument(id, getUserId());
        return Result.ok();
    }
}
