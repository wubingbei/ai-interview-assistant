package com.aiia.service.impl;

import com.aiia.constant.PromptTemplates;
import com.aiia.entity.PromptTemplate;
import com.aiia.mapper.PromptTemplateMapper;
import com.aiia.service.PromptTemplateService;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;

import java.util.Map;

/**
 * 提示词模板服务实现 —— 用的时候直接查库，查不到/异常回退默认常量。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PromptTemplateServiceImpl implements PromptTemplateService, InitializingBean {

    private final PromptTemplateMapper promptTemplateMapper;

    @Override
    public String get(String name) {
        try {
            PromptTemplate pt = promptTemplateMapper.selectOne(
                    new LambdaQueryWrapper<PromptTemplate>().eq(PromptTemplate::getName, name));
            if (pt != null && pt.getContent() != null && !pt.getContent().isBlank()) {
                return pt.getContent();
            }
            log.warn("提示词[{}]库中缺失，回退默认常量", name);
        } catch (Exception e) {
            log.error("提示词[{}]查询失败，回退默认常量", name, e);
        }
        return PromptTemplates.defaultLlmTemplates().get(name);
    }

    /**
     * 应用启动时把默认提示词灌入数据库（一次性、幂等）。
     * <p>
     * 只插入库中不存在的模板，绝不覆盖已存在行 —— 保证线上手动改过的提示词在重启后存活。
     * 若数据库/表尚不可用，仅记录日志、不阻断启动（运行期 {@link #get} 会自动回退常量）。
     * </p>
     */
    @Override
    public void afterPropertiesSet() {
        try {
            seedDefaults();
        } catch (Exception e) {
            log.error("提示词默认值播种失败（不影响启动，运行期将回退默认常量）", e);
        }
    }

    private void seedDefaults() {
        Map<String, String> defaults = PromptTemplates.defaultLlmTemplates();
        Map<String, String> descriptions = PromptTemplates.defaultDescriptions();
        int inserted = 0;
        for (Map.Entry<String, String> entry : defaults.entrySet()) {
            String name = entry.getKey();
            Long count = promptTemplateMapper.selectCount(
                    new LambdaQueryWrapper<PromptTemplate>().eq(PromptTemplate::getName, name));
            if (count != null && count > 0) {
                continue; // 已存在（含用户改过的），跳过，不覆盖
            }
            PromptTemplate pt = new PromptTemplate();
            pt.setName(name);
            pt.setContent(entry.getValue());
            pt.setDescription(descriptions.get(name));
            promptTemplateMapper.insert(pt);
            inserted++;
        }
        log.info("提示词默认值播种完成：新增 {} 条，模板总数 {} 条", inserted, defaults.size());
    }
}
