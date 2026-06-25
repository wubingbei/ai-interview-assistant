package com.aiia.mapper;

import com.aiia.entity.ResumeAnalysis;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;

/**
 * 简历解析缓存 Mapper
 */
@Mapper
public interface ResumeAnalysisMapper extends BaseMapper<ResumeAnalysis> {
}
