package com.aiia.mapper;

import com.aiia.entity.InterviewRecord;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * interview_record 表 Mapper
 */
@Mapper
public interface InterviewRecordMapper extends BaseMapper<InterviewRecord> {

    /** 只查 resume_context 单列，用于 Redis 未命中时的 DB 回源 */
    @Select("SELECT resume_context FROM interview_record WHERE id = #{id}")
    String selectResumeContextById(@Param("id") Long id);
}
