package com.aiia.mapper;

import com.aiia.entity.InterviewChat;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * interview_chat 表 Mapper
 */
@Mapper
public interface InterviewChatMapper extends BaseMapper<InterviewChat> {

    /**
     * 按 recordId 批量统计聊天条数，用于面试列表页避免 N+1 COUNT
     *
     * @param recordIds 面试记录ID列表
     * @return [{record_id=1, cnt=5}, ...]
     */
    @Select("<script>" +
            "SELECT record_id, COUNT(*) AS cnt " +
            "FROM interview_chat " +
            "WHERE record_id IN " +
            "<foreach collection='ids' item='id' open='(' separator=',' close=')'>#{id}</foreach>" +
            " AND is_deleted = 0 " +
            "GROUP BY record_id" +
            "</script>")
    List<Map<String, Object>> countByRecordIds(@Param("ids") List<Long> recordIds);
}
