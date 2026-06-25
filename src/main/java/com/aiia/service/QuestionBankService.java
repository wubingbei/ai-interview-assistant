package com.aiia.service;

import com.aiia.dto.GenerateQuestionRequest;
import com.aiia.dto.QuestionVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

import java.util.List;

/**
 * AI题库服务接口
 */
public interface QuestionBankService {

    /**
     * 根据JD和简历 AI批量生成面试题
     */
    List<QuestionVO> generateQuestions(GenerateQuestionRequest request, Long userId);

    /**
     * 分页查询题库，可按类型过滤
     */
    Page<QuestionVO> listQuestions(int page, int size, String type, Long userId);

    /**
     * 单题详情
     */
    QuestionVO getQuestion(Long id, Long userId);

    /**
     * 删除题目（逻辑删除）
     */
    void deleteQuestion(Long id, Long userId);

    /**
     * 重新生成标准答案
     */
    QuestionVO regenerateAnswer(Long id, Long userId);

    /**
     * 将面试中的一道题保存到题库
     */
    QuestionVO saveFromInterview(Long chatId, Long userId);

    /**
     * 将一场面试的所有已答题保存到题库（跳过已存在的），返回保存数量
     */
    int saveAllFromInterview(Long recordId, Long userId);
}
