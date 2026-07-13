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

      <!-- 流式评分过程（实时显示 AI 评分文字） -->
      <el-card v-if="submitting && streamingText" class="stream-card">
        <h4>🤖 AI 正在评分...</h4>
        <div class="content-text stream-text">{{ streamingText }}</div>
      </el-card>

      <el-card v-if="scoreResult" class="result-card">
        <div class="score-display"><div class="score-ring" :class="scoreClass">{{ scoreResult.score }}<small>分</small></div></div>
        <el-divider />
        <div class="result-section" v-if="scoreResult.standardAnswer"><h4>📝 标准答案（STAR格式）</h4><MarkdownRenderer :text="scoreResult.standardAnswer" /></div>
        <div class="result-section" v-if="scoreResult.suggestion"><h4>💡 改进建议</h4><MarkdownRenderer :text="scoreResult.suggestion" /></div>
        <div style="display:flex;gap:12px;align-items:center">
          <el-button type="primary" :loading="nextLoading" @click="handleNextQuestion">{{ nextQuestion ? '下一题 →' : '查看总结' }}</el-button>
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
import { getInterviewDetail, submitAnswerStream, endInterview } from '@/api/interview'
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
const streamingText = ref('') // SSE 实时评分文字

const scoreResult = ref<AnswerResultVO | null>(null)
const nextQuestion = ref<NextQuestionVO | null>(null)
const summary = ref<AnswerResultVO | null>(null)

const typeTagMap: Record<string, string> = { tech: 'primary', project: 'success', behavior: 'warning', textbook: 'info' }
const typeNameMap: Record<string, string> = { tech: '技术能力', project: '项目经验', behavior: '行为素质', textbook: '基础理论' }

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

// ========== SSE 流式提交 ==========

const SSE_TIMEOUT = 120_000 // 120 秒超时

/** 解析 SSE 文本，按 \n\n 分割事件块 */
function parseSSE(raw: string): Array<{ event: string; data: string }> {
  return raw.split('\n\n').filter(Boolean).map(block => {
    let event = ''
    let data = ''
    for (const line of block.split('\n')) {
      if (line.startsWith('event:')) event = line.slice(6).trim()
      else if (line.startsWith('data:')) data = line.slice(5).trim()
    }
    return { event, data }
  })
}

async function handleSubmit() {
  if (!answer.value.trim() || !currentQuestion.value) return
  const chatId = currentQuestion.value.chatId

  submitting.value = true
  streamingText.value = ''
  scoreResult.value = null
  nextQuestion.value = null

  // 超时控制器
  const controller = new AbortController()
  const timer = setTimeout(() => controller.abort(), SSE_TIMEOUT)

  try {
    const response = await submitAnswerStream(
      { recordId, chatId, userAnswer: answer.value },
      controller.signal
    )
    answer.value = ''

    if (!response.ok) {
      const err = await response.text()
      throw new Error(err || `HTTP ${response.status}`)
    }

    const reader = response.body?.getReader()
    if (!reader) throw new Error('浏览器不支持流式读取')

    const decoder = new TextDecoder()
    let buffer = ''

    while (true) {
      const { done, value } = await reader.read()
      if (done) break

      buffer += decoder.decode(value, { stream: true })
      const events = parseSSE(buffer)

      // 保留最后一个不完整的事件块
      const lastDoubleNewline = buffer.lastIndexOf('\n\n')
      if (lastDoubleNewline >= 0) {
        buffer = buffer.slice(lastDoubleNewline + 2)
      }

      for (const { event, data } of events) {
        try {
          switch (event) {
            case 'chunk':
              streamingText.value += data
              break
            case 'result': {
              const parsed = JSON.parse(data)
              scoreResult.value = {
                score: parsed.score,
                standardAnswer: parsed.standardAnswer,
                suggestion: parsed.suggestion
              }
              streamingText.value = ''
              break
            }
            case 'next-question': {
              const parsed = JSON.parse(data)
              nextQuestion.value = {
                chatId: parsed.chatId,
                questionIndex: parsed.questionIndex,
                questionType: parsed.questionType,
                question: parsed.question
              }
              break
            }
            case 'summary': {
              const parsed = JSON.parse(data)
              finished.value = true
              summary.value = {
                totalScore: parsed.totalScore,
                interviewSummary: parsed.interviewSummary
              }
              break
            }
            case 'error':
              ElMessage.error(data || '评分失败')
              break
            case 'done':
              break
          }
        } catch (parseErr) {
          // 单个事件的 JSON 解析失败不应中断整个流
          console.warn('SSE 事件解析失败:', event, parseErr)
        }
      }
    }
  } catch (e: any) {
    if (e.name === 'AbortError') {
      ElMessage.warning('AI 响应超时，正在从服务器同步最新状态...')
    } else if (!e.message?.includes('done')) {
      ElMessage.warning('流式响应中断，正在恢复...')
    }
    // 后端可能已保存回答并生成下一题，重新加载获取最新状态
    await recoverState(chatId)
  } finally {
    clearTimeout(timer)
    submitting.value = false
    streamingText.value = ''
  }
}

/** 流式失败后恢复状态：从后端重新拉取面试详情 */
async function recoverState(expectedChatId: number) {
  try {
    const res = await getInterviewDetail(recordId)
    detail.value = res

    // 面试已结束 → 直接显示总结
    if (res.status === 1) {
      finished.value = true
      summary.value = { totalScore: res.totalScore, interviewSummary: res.interviewSummary }
      ElMessage.success('面试已完成')
      return
    }

    const chats = res.chats || []

    // 找到第一个未作答的题 → 切换过去
    const pending = chats.find(c => c.userAnswer == null)
    if (pending) {
      currentQuestion.value = {
        chatId: pending.id,
        questionIndex: pending.questionIndex,
        questionType: pending.questionType,
        question: pending.aiQuestion
      }
      // 如果刚提交的那题已有评分，直接展示
      const answered = chats.find(c => c.id === expectedChatId)
      if (answered && answered.userAnswer != null && answered.singleScore > 0) {
        scoreResult.value = {
          score: answered.singleScore,
          standardAnswer: answered.standardAnswer,
          suggestion: answered.suggestion
        }
      } else {
        scoreResult.value = null
      }
      nextQuestion.value = null
      ElMessage.success('状态已恢复，可以继续答题')
      return
    }

    // 没有待答题目，也没有结束 → 显示最后一道已回答的题，让用户手动结束
    const lastAnswered = [...chats].reverse().find(c => c.userAnswer != null)
    if (lastAnswered) {
      currentQuestion.value = {
        chatId: lastAnswered.id,
        questionIndex: lastAnswered.questionIndex,
        questionType: lastAnswered.questionType,
        question: lastAnswered.aiQuestion
      }
      if (lastAnswered.singleScore > 0) {
        scoreResult.value = {
          score: lastAnswered.singleScore,
          standardAnswer: lastAnswered.standardAnswer,
          suggestion: lastAnswered.suggestion
        }
      }
      ElMessage.warning('题目已答完，请手动结束面试查看总结')
      return
    }

    // 什么都没找到 — 保持当前状态，不改变任何东西
    ElMessage.warning('未能恢复状态，请刷新页面')
  } catch {
    ElMessage.error('状态恢复失败，请刷新页面重试')
  }
}

async function handleNextQuestion() {
  if (finished.value) return
  if (nextQuestion.value) { currentQuestion.value = nextQuestion.value; scoreResult.value = null; nextQuestion.value = null }
  else loadDetail()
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
.session-page { max-width: 800px; }
.session-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 24px; }
.session-header h2 { display: inline; margin-right: 12px; font-size: 22px; }
.session-body { display: flex; flex-direction: column; gap: 20px; }
.question-card { border-left: 4px solid #409eff; }
.question-header { display: flex; align-items: center; gap: 12px; margin-bottom: 16px; }
.question-num { color: #909399; font-size: 14px; }
.question-text { font-size: 17px; line-height: 1.8; color: #303133; white-space: pre-wrap; }
.answer-card h4 { margin-bottom: 12px; color: #303133; }
.result-card { background: #fafbfc; }
.score-display { text-align: center; padding: 16px 0; }
.score-ring { display: inline-flex; align-items: center; justify-content: center; width: 100px; height: 100px; border-radius: 50%; font-size: 32px; font-weight: 700; color: #fff; }
.score-ring.high { background: linear-gradient(135deg, #67c23a, #85ce61); }
.score-ring.mid { background: linear-gradient(135deg, #e6a23c, #ebb563); }
.score-ring.low { background: linear-gradient(135deg, #f56c6c, #f78989); }
.score-ring small { font-size: 14px; margin-left: 2px; }
.result-section { margin-bottom: 16px; }
.result-section h4 { margin-bottom: 8px; color: #303133; }
.content-text { color: #606266; line-height: 1.8; white-space: pre-wrap; }
.stream-card { background: #f0f7ff; border-left: 4px solid #409eff; }
.stream-card h4 { margin-bottom: 8px; color: #409eff; }
.stream-text { max-height: 300px; overflow-y: auto; }
.loading-card { text-align: center; padding: 40px; }
.finish-box { max-width: 700px; margin: 0 auto; }
.finish-header { text-align: center; padding: 20px; }
.finish-header h2 { margin-top: 8px; color: #67c23a; }
.summary-score { text-align: center; font-size: 18px; color: #606266; }
.big-score { font-size: 36px; font-weight: 700; color: #409eff; }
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
