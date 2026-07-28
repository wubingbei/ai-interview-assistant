package com.aiia.service;

import com.aiia.dto.CreateInterviewRequest;
import com.aiia.dto.SubmitAnswerRequest;
import com.aiia.vo.AnswerResultVO;
import com.aiia.vo.InterviewDetailVO;
import com.aiia.vo.InterviewListItemVO;
import com.aiia.vo.ScoreVO;
import com.aiia.vo.StartInterviewVO;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;

/**
 * 模拟面试服务接口
 */
public interface InterviewService {

    /**
     * 创建面试，绑定简历，生成第一道题
     */
    StartInterviewVO createInterview(CreateInterviewRequest request);

    /**
     * 提交回答：打分 + 生成下一题（或结束面试）
     */
    AnswerResultVO submitAnswer(SubmitAnswerRequest request, Long userId);

    /**
     * 面试详情（含全部问答记录）
     */
    InterviewDetailVO getInterviewDetail(Long recordId, Long userId);

    /**
     * 面试列表
     */
    Page<InterviewListItemVO> listInterviews(int page, int size, Long userId);

    /**
     * 手动结束面试，生成总结
     */
    AnswerResultVO endInterview(Long recordId, Long userId);

    /**
     * 轮询单题评分结果
     */
    ScoreVO getChatScore(Long chatId, Long userId);

    /**
     * 重新触发评分（仅 FAILED 状态可调用）
     */
    ScoreVO retryChatScore(Long chatId, Long userId);

    /**
     * 删除面试（逻辑删除 interview_record + 级联 interview_chat）
     */
    void deleteInterview(Long recordId, Long userId);
}
