<template>
  <div class="page-container session-page">
    <div class="session-header" v-if="detail">
      <div><h2>{{ detail.jdTitle }}</h2><el-tag :type="detail.status === 0 ? 'warning' : 'success'">{{ detail.status === 0 ? '进行中' : '已结束' }}</el-tag></div>
      <el-button v-if="detail.status === 0" type="danger" plain :loading="ending" @click="handleEnd">结束面试</el-button>
    </div>

    <div class="session-body" v-if="detail && !finished">
      <el-card v-if="currentQuestion" class="question-card">
        <div class="question-header">
          <el-tag :type="typeTagMap[currentQuestion.questionType] || 'info'" effect="dark" size="large">
            {{ typeNameMap[currentQuestion.questionType] || currentQuestion.questionType }}
          </el-tag>
          <span class="question-num">第 {{ currentQuestion.questionIndex + 1 }} 题</span>
        </div>
        <MarkdownRenderer class="question-text" :text="currentQuestion.question" />
      </el-card>

      <el-card v-if="currentQuestion && !scoreResult" class="answer-card">
        <h4>你的回答</h4>
        <el-input v-model="answer" type="textarea" :rows="6" :disabled="submitting"
          placeholder="请输入你的回答...（按 Ctrl+Enter 提交）" @keyup.ctrl.enter="handleSubmit" />
        <el-button type="primary" :loading="submitting" :disabled="!answer.trim()" style="margin-top: 16px" @click="handleSubmit">提交回答</el-button>
      </el-card>

      <!-- 异步评分等待中 -->
      <el-card v-if="submitting && !scoreResult" class="stream-card">
        <h4>⏳ AI 正在评分...</h4>
        <el-progress :percentage="100" :indeterminate="true" :show-text="false" />
        <p style="text-align:center;color:#909399;margin-top:12px">评分通过消息队列异步处理，请稍候</p>
      </el-card>

      <el-card v-if="scoreResult" class="result-card">
        <div class="score-display"><div class="score-ring" :class="scoreClass">{{ scoreResult.score }}<small>分</small></div></div>
        <el-divider />
        <div class="result-section" v-if="scoreResult.standardAnswer"><h4>标准答案</h4><MarkdownRenderer :text="scoreResult.standardAnswer" /></div>
        <div class="result-section" v-if="scoreResult.suggestion"><h4>改进建议</h4><MarkdownRenderer :text="scoreResult.suggestion" /></div>
        <div style="display:flex;gap:12px;align-items:center">
          <el-button type="primary" :loading="nextLoading" @click="nextQuestion ? handleNextQuestion() : handleShowSummary()">
            {{ nextQuestion ? '下一题 →' : '查看面试总结' }}
          </el-button>
          <el-button v-if="currentQuestion && savedChatIds.includes(currentQuestion.chatId)" type="info" plain disabled>已保存</el-button>
          <el-button v-else :loading="savingChatId === currentQuestion?.chatId" @click="handleSaveCurrent">保存到题库</el-button>
        </div>
      </el-card>

      <el-card v-if="loading" class="loading-card"><el-skeleton :rows="6" animated /></el-card>
    </div>

    <!-- 面试结束有总结 -->
    <div v-if="finished && summary" class="finish-box">
      <el-card>
        <div class="finish-header"><el-icon :size="48" color="#67c23a"><CircleCheckFilled /></el-icon><h2>面试结束</h2></div>
        <div class="summary-score">综合总分：<span class="big-score">{{ summary.totalScore }}</span> 分</div>
        <el-divider />
        <div class="summary-text" v-if="summary.interviewSummary"><h4>📊 整体评价</h4><MarkdownRenderer :text="summary.interviewSummary" /></div>
        <div style="margin-top: 20px; display: flex; gap: 12px">
          <el-button type="primary" @click="$router.push(`/interview/${recordId}/review`)">查看详细回顾</el-button>
          <el-button :loading="savingAll" :disabled="savingAll" @click="handleSaveAll">全部保存到题库</el-button>
          <el-button @click="$router.push('/interview')">返回列表</el-button>
        </div>
      </el-card>
    </div>

    <!-- 异常兜底：finished 但 summary 为空 → 不白屏，给操作入口 -->
    <div v-if="finished && !summary" class="finish-box">
      <el-card>
        <div class="finish-header"><el-icon :size="48" color="#e6a23c"><WarningFilled /></el-icon><h2>面试状态异常</h2></div>
        <p style="text-align:center;color:#909399;margin:16px 0">流式响应中断导致未能获取总结，您可以手动结束面试或返回查看。</p>
        <div style="display:flex;gap:12px;justify-content:center">
          <el-button type="primary" :loading="ending" @click="handleEnd">手动结束面试</el-button>
          <el-button @click="loadDetail">重新加载</el-button>
          <el-button @click="$router.push('/interview')">返回列表</el-button>
        </div>
      </el-card>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, computed } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { CircleCheckFilled, WarningFilled } from '@element-plus/icons-vue'
import { getInterviewDetail, submitAnswer, endInterview, getChatScore, retryChatScore } from '@/api/interview'
import { saveFromInterview, saveAllFromInterview } from '@/api/questionBank'
import type { InterviewDetailVO, AnswerResultVO, NextQuestionVO } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

const route = useRoute()
const recordId = Number(route.params.id)

const detail = ref<InterviewDetailVO | null>(null)
const loading = ref(false)
const finished = ref(false)

const currentQuestion = ref<NextQuestionVO | null>(null)
const answer = ref('')
const submitting = ref(false)
const nextLoading = ref(false)

const scoreResult = ref<AnswerResultVO | null>(null)
const nextQuestion = ref<NextQuestionVO | null>(null)
const summary = ref<AnswerResultVO | null>(null)

const typeTagMap: Record<string, string> = { tech: 'primary', project: 'success', textbook: 'info' }
const typeNameMap: Record<string, string> = { tech: '技术能力', project: '项目经验', textbook: '基础理论' }

const scoreClass = computed(() => {
  const s = scoreResult.value?.score || 0
  if (s >= 80) return 'high'; if (s >= 60) return 'mid'; return 'low'
})

async function loadDetail() {
  loading.value = true
  try {
    const res = await getInterviewDetail(recordId)
    detail.value = res
    if (res.status === 0) {
      const chats = res.chats
      const lastChat = chats[chats.length - 1]
      if (lastChat && lastChat.userAnswer == null) {
        currentQuestion.value = { chatId: lastChat.id, questionIndex: lastChat.questionIndex, questionType: lastChat.questionType, question: lastChat.aiQuestion }
      }
    } else {
      finished.value = true
      summary.value = { totalScore: res.totalScore, interviewSummary: res.interviewSummary }
    }
  } finally { loading.value = false }
}

// ========== 提交回答：MQ 异步评分 + 前端轮询 ==========

const POLL_INTERVAL = 1000   // 轮询间隔 1 秒
const POLL_TIMEOUT = 120_000 // 轮询超时 120 秒

function sleep(ms: number) {
  return new Promise(resolve => setTimeout(resolve, ms))
}

async function handleSubmit() {
  if (!answer.value.trim() || !currentQuestion.value) return
  const chatId = currentQuestion.value.chatId

  submitting.value = true
  scoreResult.value = null
  nextQuestion.value = null

  try {
    // 1. 提交回答（后端立即返回下一题 + 投递 MQ 异步评分）
    const res = await submitAnswer({ recordId, chatId, userAnswer: answer.value })
    answer.value = ''

    // 2. 下一题立即可用
    nextQuestion.value = res.nextQuestion ?? null

    // 3. 轮询评分结果
    const start = Date.now()
    while (Date.now() - start < POLL_TIMEOUT) {
      await sleep(POLL_INTERVAL)

      try {
        const scoreRes = await getChatScore(chatId)

        if (scoreRes.scoreStatus === 'DONE') {
          scoreResult.value = {
            score: scoreRes.score!,
            standardAnswer: scoreRes.standardAnswer || '',
            suggestion: scoreRes.suggestion || ''
          }
          // 最后一题 → 轮询检查面试是否已由 Consumer 自动结束
          if (!nextQuestion.value) {
            await waitForInterviewFinish()
          }
          return
        }

        if (scoreRes.scoreStatus === 'FAILED') {
          // 自动重试一次（重新投递 MQ 消息）
          try {
            await retryChatScore(chatId)
            ElMessage.info('评分失败，已自动重试，请等待...')
            continue
          } catch {
            ElMessage.error('评分失败，请稍后手动重试')
            return
          }
        }
        // PENDING / SCORING → 继续轮询
      } catch {
        // 单次查询失败不中断，继续重试
      }
    }

    // 超时 — 不中断流程，用户可稍后刷新
    ElMessage.warning('评分时间较长，可稍后刷新页面查看结果')
  } catch (e: any) {
    ElMessage.error(e.message || '提交失败')
  } finally {
    submitting.value = false
  }
}

/** 最后一题评分完成后，等待 Consumer 自动结束面试（最多等 30 秒） */
async function waitForInterviewFinish() {
  for (let i = 0; i < 30; i++) {
    await sleep(1000)
    try {
      const detail = await getInterviewDetail(recordId)
      if (detail.status === 1) {
        finished.value = true
        summary.value = {
          totalScore: detail.totalScore!,
          interviewSummary: detail.interviewSummary || ''
        }
        return
      }
    } catch { /* 重试 */ }
  }
  // 30 秒还没结束，等用户手动点"结束面试"
}

async function handleNextQuestion() {
  if (finished.value) return
  if (nextQuestion.value) {
    currentQuestion.value = nextQuestion.value
    scoreResult.value = null
    nextQuestion.value = null
  } else {
    loadDetail()
  }
}

/** 用户手动点击查看面试总结 */
function handleShowSummary() {
  handleEnd()
}

const savedChatIds = ref<number[]>([])
const savingChatId = ref<number | null>(null)
const savingAll = ref(false)

async function handleSaveCurrent() {
  if (!currentQuestion.value) return
  savingChatId.value = currentQuestion.value.chatId
  try {
    await saveFromInterview(currentQuestion.value.chatId)
    savedChatIds.value.push(currentQuestion.value.chatId)
    ElMessage.success('已保存到题库')
  } catch { /* 错误已在拦截器处理 */ }
  finally { savingChatId.value = null }
}

async function handleSaveAll() {
  savingAll.value = true
  try {
    const saved = await saveAllFromInterview(recordId)
    // 全部标记为已保存
    detail.value?.chats.forEach(c => { if (c.userAnswer) savedChatIds.value.push(c.id) })
    ElMessage.success(`已保存 ${saved} 道题到题库`)
  } catch { /* 错误已在拦截器处理 */ }
  finally { savingAll.value = false }
}

const ending = ref(false)
async function handleEnd() {
  await ElMessageBox.confirm('确定要结束本场面试？AI将生成综合评价。', '提示', { type: 'warning' })
  ending.value = true
  try {
    const res = await endInterview(recordId)
    finished.value = true; summary.value = res
    if (detail.value) detail.value.status = 1
    ElMessage.success('面试已结束')
  } finally { ending.value = false }
}

onMounted(loadDetail)
</script>

<style scoped>
.session-page { max-width: 900px; }
.session-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24px; }
.session-header h2 { display: inline; margin-right: 12px; font-size: 24px; }
.session-body { display: flex; flex-direction: column; gap: 20px; }
.question-card { border-left: 4px solid #1e80ff; }
.question-header { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; }
.question-num { color: #909399; font-size: 14px; }
.question-text { font-size: 17px; line-height: 1.8; color: #303133; white-space: pre-wrap; }
.answer-card h4 { margin-bottom: 12px; color: #303133; }
.result-card { background: #fafbfc; }
.score-display { text-align: center; padding: 16px 0; }
.score-ring { display: inline-flex; align-items: center; justify-content: center; width: 100px; height: 100px; border-radius: 50%; font-size: 32px; font-weight: 700; color: #fff; }
.score-ring.high { background: linear-gradient(135deg, #52c41a, #73d13d); }
.score-ring.mid { background: linear-gradient(135deg, #faad14, #ffc53d); }
.score-ring.low { background: linear-gradient(135deg, #ff4d4f, #ff7875); }
.score-ring small { font-size: 14px; margin-left: 2px; }
.result-section { margin-bottom: 16px; }
.result-section h4 { margin-bottom: 8px; color: #303133; }
.content-text { color: #606266; line-height: 1.8; white-space: pre-wrap; }
.stream-card { background: #e8f3ff; border-left: 4px solid #1e80ff; }
.stream-card h4 { margin-bottom: 8px; color: #1e80ff; }
.stream-text { max-height: 300px; overflow-y: auto; }
.loading-card { text-align: center; padding: 40px; }
.finish-box { max-width: 750px; margin: 0 auto; }
.finish-header { text-align: center; padding: 20px; }
.finish-header h2 { margin-top: 8px; color: #52c41a; }
.summary-score { text-align: center; font-size: 18px; color: #606266; }
.big-score { font-size: 36px; font-weight: 700; color: #1e80ff; }
.summary-text { padding: 0 12px; }

/* 移动端适配 */
@media (max-width: 768px) {
  .session-header { flex-direction: column; align-items: flex-start; gap: 10px; }
  .session-header h2 { font-size: 18px; }
  .question-header { flex-wrap: wrap; gap: 8px; }
  .question-text { font-size: 15px; }
  .score-ring { width: 80px; height: 80px; font-size: 26px; }
  .finish-box { max-width: 100%; }
  .big-score { font-size: 28px; }
  .result-card .el-button { width: 100%; }
  /* 按钮在移动端纵向排列 */
  .result-card > div:last-child { flex-wrap: wrap; }
  .finish-box .el-button { flex: 1; min-width: 0; }
}
</style>
