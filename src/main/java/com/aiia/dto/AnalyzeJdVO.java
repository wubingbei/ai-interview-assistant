package com.aiia.dto;

import lombok.Builder;
import lombok.Data;

import java.util.List;

/**
 * JD AI 解析结果
 */
@Data
@Builder
public class AnalyzeJdVO {

    /** 岗位名称 */
    private String jobTitle;

    /** 岗位职责 */
    private List<String> responsibilities;

    /** 技术要求 */
    private List<String> techRequirements;

    /** 经验要求 */
    private List<String> experienceRequirements;

    /** 软技能要求 */
    private List<String> softSkills;
}
