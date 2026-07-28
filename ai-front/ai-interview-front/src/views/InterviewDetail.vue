<template>
  <div class="page-container">
    <div class="page-header"><h2 class="page-title">面试回顾</h2><div style="display:flex;gap:8px"><el-button type="success" :icon="Printer" :loading="exporting" @click="handleExportPdf">导出PDF</el-button><el-button @click="$router.push('/interview')">返回列表</el-button></div></div>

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
      <div v-if="detail.interviewSummary" class="summary-text"><h3>📊 面试总结评价</h3><MarkdownRenderer :text="detail.interviewSummary" /></div>
    </el-card>

    <div style="display:flex;align-items:center;justify-content:space-between;margin:24px 0 16px">
      <h3 style="margin:0">📋 问答记录</h3>
      <el-button type="primary" :loading="savingAll" @click="handleSaveAll">全部保存到题库</el-button>
    </div>
    <div class="chat-list">
      <el-card v-for="(chat, idx) in detail?.chats" :key="chat.id" class="chat-item" :class="{ 'is-unanswered': !chat.userAnswer }">
        <div class="chat-header">
          <el-tag :type="typeMap[chat.questionType] || 'info'" effect="dark" size="large">{{ typeName[chat.questionType] || chat.questionType }}</el-tag>
          <span class="chat-index">第 {{ idx + 1 }} 题</span>
          <span v-if="chat.singleScore != null" class="chat-score" :class="scoreClass(chat.singleScore)">{{ chat.singleScore }} 分</span>
          <el-button v-if="chat.userAnswer && savedChatIds.includes(chat.id)" type="info" size="small" plain disabled style="margin-left: auto">
            已保存
          </el-button>
          <el-button v-else-if="chat.userAnswer" type="primary" size="small" plain :loading="savingChatId === chat.id" @click.stop="handleSaveToBank(chat.id)" style="margin-left: auto">
            保存到题库
          </el-button>
        </div>
        <div class="chat-section"><h4>🔍 AI提问</h4><MarkdownRenderer :text="chat.aiQuestion" /></div>
        <div class="chat-section" v-if="chat.userAnswer"><h4>💬 你的回答</h4><MarkdownRenderer :text="chat.userAnswer" /></div>
        <div class="chat-section" v-else><h4 style="color:#e6a23c">⚠️ 未作答</h4></div>
        <div class="chat-section" v-if="chat.standardAnswer"><h4>📝 标准答案</h4><MarkdownRenderer :text="chat.standardAnswer" /></div>
        <div class="chat-section" v-if="chat.suggestion"><h4>💡 建议</h4><MarkdownRenderer :text="chat.suggestion" /></div>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Printer } from '@element-plus/icons-vue'
import { getInterviewDetail, exportPdf } from '@/api/interview'
import { saveFromInterview, saveAllFromInterview } from '@/api/questionBank'
import type { InterviewDetailVO } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

const route = useRoute()
const recordId = Number(route.params.id)
const detail = ref<InterviewDetailVO | null>(null)

const typeMap: Record<string, string> = { tech: 'primary', project: 'success', textbook: 'info' }
const typeName: Record<string, string> = { tech: '技术能力', project: '项目经验', textbook: '基础理论' }

function scoreClass(s: number) { if (s >= 80) return 'score-high'; if (s >= 60) return 'score-mid'; return 'score-low' }
function formatTime(t: string) { return t ? t.replace('T', ' ').substring(0, 19) : '' }

// 单题保存到题库（状态持久化到 localStorage，切换页面不丢失）
const SAVED_KEY = `saved_chats_${recordId}`
const savedChatIds = ref<number[]>(JSON.parse(localStorage.getItem(SAVED_KEY) || '[]'))
const savingChatId = ref<number | null>(null)

function persistSaved() {
  localStorage.setItem(SAVED_KEY, JSON.stringify(savedChatIds.value))
}

async function handleSaveToBank(chatId: number) {
  savingChatId.value = chatId
  try {
    await saveFromInterview(chatId)
    if (!savedChatIds.value.includes(chatId)) {
      savedChatIds.value.push(chatId)
      persistSaved()
    }
    ElMessage.success('已保存到题库')
  } catch { /* 错误已在拦截器处理 */ }
  finally { savingChatId.value = null }
}

// 全部保存到题库
const savingAll = ref(false)
async function handleSaveAll() {
  savingAll.value = true
  try {
    const saved = await saveAllFromInterview(recordId)
    // 全部标记为已保存
    detail.value?.chats.forEach(c => {
      if (c.userAnswer && !savedChatIds.value.includes(c.id)) {
        savedChatIds.value.push(c.id)
      }
    })
    persistSaved()
    ElMessage.success(`已保存 ${saved} 道题到题库`)
  } catch { /* 错误已在拦截器处理 */ }
  finally { savingAll.value = false }
}

// PDF 导出
const exporting = ref(false)
async function handleExportPdf() {
  exporting.value = true
  try {
    await exportPdf(recordId)
    ElMessage.success('PDF 报告导出成功')
  } catch (e: unknown) {
    ElMessage.error(e instanceof Error ? e.message : 'PDF 导出失败')
  } finally { exporting.value = false }
}

onMounted(async () => { detail.value = await getInterviewDetail(recordId) })
</script>

<style scoped>
.summary-card { margin-bottom: 20px; }
.summary-text { margin-top: 16px; padding: 16px; background: #f5f7fa; border-radius: 8px; }
.summary-text h3 { margin-bottom: 8px; }
.chat-list { display: flex; flex-direction: column; gap: 16px; }
.chat-item { border-left: 4px solid #1e80ff; }
.chat-item.is-unanswered { border-left-color: #e6a23c; }
.chat-header { display: flex; align-items: center; gap: 12px; margin-bottom: 12px; flex-wrap: wrap; }
.chat-index { color: #909399; font-size: 14px; }
.chat-score { margin-left: auto; font-size: 18px; font-weight: 700; }
.score-high { color: #67c23a; } .score-mid { color: #e6a23c; } .score-low { color: #f56c6c; }
.chat-section { margin-bottom: 12px; }
.chat-section:last-child { margin-bottom: 0; }
.chat-section h4 { margin-bottom: 6px; font-size: 14px; color: #303133; }
.content-text { color: #606266; line-height: 1.8; white-space: pre-wrap; }

/* 移动端适配 */
@media (max-width: 768px) {
  .summary-card { margin-bottom: 14px; }
  .summary-text { padding: 12px; }
  .chat-header { gap: 8px; }
  .chat-header .el-tag { font-size: 12px; }
  .chat-index { font-size: 12px; }
  .chat-score { font-size: 16px; }
  .chat-header .el-button { margin-left: 0 !important; width: 100%; margin-top: 8px; }
  .detail-descriptions :deep(.el-descriptions__body) { display: block; }
  .detail-descriptions :deep(.el-descriptions__table) { display: block; }
}
</style>
