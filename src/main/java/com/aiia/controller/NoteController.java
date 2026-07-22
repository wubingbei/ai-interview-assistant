package com.aiia.controller;

import com.aiia.dto.NoteVO;
import com.aiia.entity.NoteCategory;
import com.aiia.mapper.NoteCategoryMapper;
import com.aiia.response.Result;
import com.aiia.service.NoteService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/api/notes")
@RequiredArgsConstructor
public class NoteController {

    private final NoteService noteService;
    private final NoteCategoryMapper categoryMapper;
    private final HttpServletRequest request;

    private Long getUserId() {
        return (Long) request.getAttribute("userId");
    }

    // ==================== 笔记 CRUD ====================

    @PostMapping
    public Result<NoteVO> create(@Valid @RequestBody CreateNoteRequest req) {
        return Result.ok(noteService.createNote(
                req.getTitle(), req.getContent(), req.getTags(), req.getCategoryId(), getUserId()));
    }

    @PutMapping("/{id}")
    public Result<NoteVO> update(@PathVariable Long id, @Valid @RequestBody UpdateNoteRequest req) {
        return Result.ok(noteService.updateNote(
                id, req.getTitle(), req.getContent(), req.getTags(), req.getCategoryId(), getUserId()));
    }

    @GetMapping("/{id}")
    public Result<NoteVO> get(@PathVariable Long id) {
        return Result.ok(noteService.getNote(id, getUserId()));
    }

    @GetMapping
    public Result<Page<NoteVO>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "12") int size,
            @RequestParam(required = false) Long categoryId,
            @RequestParam(required = false) String keyword) {
        return Result.ok(noteService.listNotes(page, size, categoryId, keyword, getUserId()));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        noteService.deleteNote(id, getUserId());
        return Result.ok();
    }

    @PutMapping("/{id}/pin")
    public Result<Void> togglePin(@PathVariable Long id) {
        noteService.togglePin(id, getUserId());
        return Result.ok();
    }

    // ==================== 分类管理 ====================

    @GetMapping("/categories")
    public Result<List<NoteCategory>> listCategories() {
        List<NoteCategory> list = categoryMapper.selectList(
                new LambdaQueryWrapper<NoteCategory>()
                        .eq(NoteCategory::getUserId, getUserId())
                        .orderByAsc(NoteCategory::getSortOrder));
        return Result.ok(list);
    }

    @PostMapping("/categories")
    public Result<NoteCategory> createCategory(@RequestBody Map<String, String> body) {
        String name = body.get("name");
        if (name == null || name.isBlank()) {
            return Result.error(400, "分类名不能为空");
        }
        NoteCategory cat = new NoteCategory();
        cat.setUserId(getUserId());
        cat.setName(name.trim());
        cat.setSortOrder(0);
        categoryMapper.insert(cat);
        return Result.ok(cat);
    }

    @PutMapping("/categories/{id}")
    public Result<Void> updateCategory(@PathVariable Long id, @RequestBody Map<String, String> body) {
        NoteCategory cat = categoryMapper.selectById(id);
        if (cat == null || !cat.getUserId().equals(getUserId())) {
            return Result.error(400, "分类不存在");
        }
        String name = body.get("name");
        if (name != null && !name.isBlank()) {
            cat.setName(name.trim());
            categoryMapper.updateById(cat);
        }
        return Result.ok();
    }

    @DeleteMapping("/categories/{id}")
    public Result<Void> deleteCategory(@PathVariable Long id) {
        NoteCategory cat = categoryMapper.selectById(id);
        if (cat == null || !cat.getUserId().equals(getUserId())) {
            return Result.error(400, "分类不存在");
        }
        categoryMapper.deleteById(id);
        return Result.ok();
    }

    // ==================== 请求体 ====================

    @Data
    public static class CreateNoteRequest {
        @NotBlank(message = "标题不能为空")
        private String title;
        @NotBlank(message = "内容不能为空")
        private String content;
        private String tags;
        private Long categoryId;
    }

    @Data
    public static class UpdateNoteRequest {
        private String title;
        private String content;
        private String tags;
        private Long categoryId;
    }
}
