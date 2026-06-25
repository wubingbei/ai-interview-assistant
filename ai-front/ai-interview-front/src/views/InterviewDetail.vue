<template>
  <div class="page-container">
    <div class="page-header"><h2 class="page-title">面试回顾</h2><el-button @click="$router.push('/interview')">返回列表</el-button></div>

    <el-card v-if="detail" class="summary-card">
      <el-descriptions :column="3" border>
        <el-descriptions-item label="岗位">{{ detail.jdTitle }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag :type="detail.status === 0 ? 'warning' : 'success'" size="small">{{ detail.status === 0 ? '进行中' : '已结束' }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="题目数">{{ detail.totalQuestions }} 题</el-descriptions-item>
        <el-descriptions-item label="综合总分">
          <span :style="{ color: detail.totalScore >= 80 ? '#67c23a' : detail.totalScore >= 60 ? '#e6a23c' : '#f56c6c', fontSize: '20px', fontWeight: 700 }">{{ detail.totalScore }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="创建时间" :span="2">{{ formatTime(detail.createdTime) }}</el-descriptions-item>
      </el-descriptions>
      <div v-if="detail.interviewSummary" class="summary-text"><h3>📊 面试总结评价</h3><div class="content-text">{{ detail.interviewSummary }}</div></div>
    </el-card>

    <h3 style="margin: 24px 0 16px">📋 问答记录</h3>
    <div class="chat-list">
      <el-card v-for="(chat, idx) in detail?.chats" :key="chat.id" class="chat-item" :class="{ 'is-unanswered': !chat.userAnswer }">
        <div class="chat-header">
          <el-tag :type="typeMap[chat.questionType] || 'info'" effect="dark" size="large">{{ typeName[chat.questionType] || chat.questionType }}</el-tag>
          <span class="chat-index">第 {{ idx + 1 }} 题</span>
          <span v-if="chat.singleScore != null" class="chat-score" :class="scoreClass(chat.singleScore)">{{ chat.singleScore }} 分</span>
        </div>
        <div class="chat-section"><h4>🔍 AI提问</h4><div class="content-text">{{ chat.aiQuestion }}</div></div>
        <div class="chat-section" v-if="chat.userAnswer"><h4>💬 你的回答</h4><div class="content-text">{{ chat.userAnswer }}</div></div>
        <div class="chat-section" v-else><h4 style="color:#e6a23c">⚠️ 未作答</h4></div>
        <div class="chat-section" v-if="chat.standardAnswer"><h4>📝 标准答案</h4><div class="content-text">{{ chat.standardAnswer }}</div></div>
        <div class="chat-section" v-if="chat.suggestion"><h4>💡 建议</h4><div class="content-text">{{ chat.suggestion }}</div></div>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { getInterviewDetail } from '@/api/interview'
import type { InterviewDetailVO } from '@/api/types'

const route = useRoute()
const recordId = Number(route.params.id)
const detail = ref<InterviewDetailVO | null>(null)

const typeMap: Record<string, string> = { tech: 'primary', project: 'success', behavior: 'warning' }
const typeName: Record<string, string> = { tech: '技术能力', project: '项目经验', behavior: '行为素质' }

function scoreClass(s: number) { if (s >= 80) return 'score-high'; if (s >= 60) return 'score-mid'; return 'score-low' }
function formatTime(t: string) { return t ? t.replace('T', ' ').substring(0, 19) : '' }

onMounted(async () => { detail.value = await getInterviewDetail(recordId) })
</script>

<style scoped>
.summary-card { margin-bottom: 20px; }
.summary-text { margin-top: 16px; padding: 16px; background: #f5f7fa; border-radius: 8px; }
.summary-text h3 { margin-bottom: 8px; }
.chat-list { display: flex; flex-direction: column; gap: 16px; }
.chat-item { border-left: 4px solid #409eff; }
.chat-item.is-unanswered { border-left-color: #e6a23c; }
.chat-header { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; }
.chat-index { color: #909399; font-size: 14px; }
.chat-score { margin-left: auto; font-size: 18px; font-weight: 700; }
.score-high { color: #67c23a; } .score-mid { color: #e6a23c; } .score-low { color: #f56c6c; }
.chat-section { margin-bottom: 12px; }
.chat-section:last-child { margin-bottom: 0; }
.chat-section h4 { margin-bottom: 6px; font-size: 14px; color: #303133; }
.content-text { color: #606266; line-height: 1.8; white-space: pre-wrap; }
</style>
