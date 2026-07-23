<template>
  <div class="page-container">
    <h2 class="page-title">智能问答</h2>
    <p style="color: #909399; margin-bottom: 24px">基于你的简历和知识库笔记，AI 会检索相关内容并回答你的问题</p>

    <div class="qa-list" ref="qaListRef">
      <div v-if="messages.length === 0" class="empty-hint">
        <el-icon :size="48" color="#c0c4cc"><ChatDotRound /></el-icon>
        <p>输入问题开始对话</p>
      </div>

      <div v-for="(msg, idx) in messages" :key="idx" class="qa-item">
        <div class="qa-question"><el-avatar :size="32" icon="UserFilled" class="qa-avatar" /><div class="qa-bubble q-bubble">{{ msg.question }}</div></div>
        <div class="qa-answer">
          <el-avatar :size="32" class="qa-avatar ai-avatar">🤖</el-avatar>
          <div class="qa-bubble a-bubble">
            <div v-if="msg.loading"><el-skeleton :rows="3" animated /></div>
            <MarkdownRenderer v-else :text="msg.answer" />
            <div v-if="msg.sources && msg.sources.length > 0" class="sources-box">
              <h5>📚 参考来源</h5>
              <div v-for="(src, si) in msg.sources" :key="si" class="source-item">
                <span class="source-name">{{ src.fileName }}</span>
                <span class="source-score">相关度: {{ (src.score * 100).toFixed(1) }}%</span>
                <p class="source-snippet">{{ src.snippet }}</p>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="qa-input-box">
      <el-input v-model="input" type="textarea" :rows="2" :disabled="asking" placeholder="输入你的问题..."
        @keyup.ctrl.enter="handleAsk" />
      <el-button type="primary" :icon="Promotion" :loading="asking" :disabled="!input.trim()" @click="handleAsk">发送</el-button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, nextTick } from 'vue'
import { ChatDotRound, Promotion } from '@element-plus/icons-vue'
import { ask } from '@/api/qa'
import type { AskSource } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

interface QaMessage { question: string; answer: string; sources: AskSource[]; loading: boolean }

const messages = ref<QaMessage[]>([])
const input = ref('')
const asking = ref(false)
const qaListRef = ref<HTMLElement>()

function scrollToBottom() { nextTick(() => { if (qaListRef.value) qaListRef.value.scrollTop = qaListRef.value.scrollHeight }) }

async function handleAsk() {
  const q = input.value.trim()
  if (!q || asking.value) return
  input.value = ''
  const msg: QaMessage = { question: q, answer: '', sources: [], loading: true }
  messages.value.push(msg); scrollToBottom()
  asking.value = true
  try {
    const res = await ask({ question: q })
    msg.answer = res.answer; msg.sources = res.sources
  } catch { msg.answer = '抱歉，请求失败，请稍后重试' }
  finally { msg.loading = false; asking.value = false; scrollToBottom() }
}
</script>

<style scoped>
.qa-list { min-height: 400px; max-height: calc(100vh - 360px); overflow-y: auto; padding: 0 20px; margin-bottom: 16px; }
.empty-hint { text-align: center; padding: 80px 0; color: #c0c4cc; }
.qa-item { margin-bottom: 24px; }
.qa-question, .qa-answer { display: flex; gap: 10px; margin-bottom: 8px; }
.qa-question { justify-content: flex-end; }
.qa-avatar { flex-shrink: 0; }
.ai-avatar { background: linear-gradient(135deg, #667eea, #764ba2) !important; font-size: 18px; }
.qa-bubble { max-width: 75%; padding: 12px 16px; border-radius: 12px; line-height: 1.7; font-size: 14px; }
.q-bubble { background: #409eff; color: #fff; border-bottom-right-radius: 4px; }
.a-bubble { background: #fff; box-shadow: 0 2px 8px rgba(0,0,0,0.06); border-bottom-left-radius: 4px; }
.answer-text { color: #303133; white-space: pre-wrap; }
.sources-box { margin-top: 12px; padding-top: 10px; border-top: 1px solid #ebeef5; }
.sources-box h5 { font-size: 13px; margin-bottom: 6px; color: #909399; }
.source-item { margin-bottom: 8px; padding: 8px; background: #f5f7fa; border-radius: 6px; }
.source-item:last-child { margin-bottom: 0; }
.source-name { font-size: 13px; font-weight: 600; color: #409eff; }
.source-score { font-size: 12px; color: #67c23a; margin-left: 12px; }
.source-snippet { font-size: 12px; color: #909399; margin-top: 4px; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }
.qa-input-box { display: flex; gap: 12px; align-items: flex-end; background: #fff; padding: 16px; border-radius: 12px; box-shadow: 0 -2px 12px rgba(0,0,0,0.04); }
.qa-input-box .el-textarea { flex: 1; }
.qa-input-box .el-button { height: 40px; }
</style>
