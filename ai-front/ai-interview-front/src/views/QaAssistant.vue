<template>
  <div class="page-container">
    <h2 class="page-title">智能问答</h2>
    <p class="page-subtitle">基于知识库内容检索回答，支持多轮对话</p>

    <div class="qa-layout">
      <!-- 左侧：会话列表 -->
      <aside class="qa-sidebar">
        <el-button type="primary" :icon="Plus" block @click="handleNewSession">新建对话</el-button>
        <div class="session-list" v-loading="sessionsLoading">
          <div v-if="sessions.length === 0 && !sessionsLoading" class="empty-sessions">暂无对话</div>
          <div
            v-for="s in sessions" :key="s.id"
            class="session-item"
            :class="{ active: s.id === currentSessionId }"
            @click="handleSelectSession(s)"
          >
            <div class="session-info">
              <span class="session-title">{{ s.title }}</span>
              <span class="session-meta">{{ s.messageCount }} 条 · {{ formatDate(s.updatedTime) }}</span>
            </div>
            <el-popconfirm title="删除该对话？" confirm-button-text="删除" cancel-button-text="取消"
              @confirm="handleDeleteSession($event, s)" @click.stop>
              <template #reference>
                <el-button :icon="Delete" size="small" text type="danger" @click.stop />
              </template>
            </el-popconfirm>
          </div>
        </div>
      </aside>

      <!-- 右侧：对话区 -->
      <main class="qa-main">
        <div class="qa-chat" ref="chatRef">
          <div v-if="messages.length === 0" class="empty-chat">
            <el-icon :size="48" color="#c0c4cc"><ChatDotRound /></el-icon>
            <p>{{ currentSessionId ? '加载中…' : '输入问题开始新对话' }}</p>
          </div>

          <div v-for="(msg, idx) in messages" :key="msg.id || idx" class="qa-item">
            <div class="qa-question">
              <el-avatar :size="32" icon="UserFilled" class="qa-avatar" />
              <div class="qa-bubble q-bubble">{{ msg.question }}</div>
            </div>
            <div class="qa-answer">
              <el-avatar :size="32" class="qa-avatar ai-avatar">🤖</el-avatar>
              <div class="qa-bubble a-bubble">
                <MarkdownRenderer :text="msg.answer" />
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

          <!-- 加载动画 -->
          <div v-if="asking" class="qa-item">
            <div class="qa-question">
              <el-avatar :size="32" icon="UserFilled" class="qa-avatar" />
              <div class="qa-bubble q-bubble">{{ pendingQuestion }}</div>
            </div>
            <div class="qa-answer">
              <el-avatar :size="32" class="qa-avatar ai-avatar">🤖</el-avatar>
              <div class="qa-bubble a-bubble">
                <el-skeleton :rows="3" animated />
              </div>
            </div>
          </div>
        </div>

        <div class="qa-input-box">
          <el-input v-model="input" type="textarea" :rows="2" :disabled="asking"
            placeholder="输入你的问题… Ctrl+Enter 发送"
            @keyup.ctrl.enter="handleAsk" />
          <el-button type="primary" :icon="Promotion" :loading="asking"
            :disabled="!input.trim()" @click="handleAsk">发送</el-button>
        </div>
      </main>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, nextTick, onMounted } from 'vue'
import { ChatDotRound, Promotion, Plus, Delete } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { ask, listSessions, getSessionMessages, deleteSession } from '@/api/qa'
import type { QaSessionVO, QaMessageVO } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

const sessions = ref<QaSessionVO[]>([])
const currentSessionId = ref<number | null>(null)
const messages = ref<QaMessageVO[]>([])
const input = ref('')
const asking = ref(false)
const pendingQuestion = ref('')
const sessionsLoading = ref(false)
const chatRef = ref<HTMLElement>()

function scrollToBottom() {
  nextTick(() => {
    if (chatRef.value) chatRef.value.scrollTop = chatRef.value.scrollHeight
  })
}

function formatDate(t: string) {
  if (!t) return ''
  return t.replace('T', ' ').substring(0, 16)
}

// ==================== 会话列表 ====================

async function loadSessions() {
  sessionsLoading.value = true
  try {
    sessions.value = await listSessions()
  } catch { /* 拦截器已处理 */ }
  finally { sessionsLoading.value = false }
}

async function handleSelectSession(s: QaSessionVO) {
  currentSessionId.value = s.id
  try {
    messages.value = await getSessionMessages(s.id)
    scrollToBottom()
  } catch { /* 拦截器已处理 */ }
}

function handleNewSession() {
  currentSessionId.value = null
  messages.value = []
  input.value = ''
}

async function handleDeleteSession(_e: any, s: QaSessionVO) {
  try {
    await deleteSession(s.id)
    sessions.value = sessions.value.filter(x => x.id !== s.id)
    if (currentSessionId.value === s.id) {
      handleNewSession()
    }
    ElMessage.success('已删除')
  } catch { /* 拦截器已处理 */ }
}

// ==================== 问答 ====================

async function handleAsk() {
  const q = input.value.trim()
  if (!q || asking.value) return
  input.value = ''
  pendingQuestion.value = q
  asking.value = true
  scrollToBottom()

  try {
    const res = await ask({ question: q, sessionId: currentSessionId.value ?? undefined })
    currentSessionId.value = res.sessionId
    messages.value = res.messages
    // 刷新会话列表（标题可能更新）
    await loadSessions()
  } catch {
    // 错误已在拦截器处理，回显问题到输入框
    input.value = q
  } finally {
    asking.value = false
    pendingQuestion.value = ''
    scrollToBottom()
  }
}

onMounted(async () => {
  await loadSessions()
  // 有历史会话则自动选第一个
  if (sessions.value.length > 0) {
    await handleSelectSession(sessions.value[0])
  }
})
</script>

<style scoped>
.page-subtitle { color: #909399; margin-bottom: 24px; margin-top: -12px; }

/* ======== 左右布局 ======== */
.qa-layout {
  display: flex;
  gap: 16px;
  height: calc(100vh - 220px);
  min-height: 500px;
}

/* ======== 左侧：会话列表 ======== */
.qa-sidebar {
  width: 280px;
  flex-shrink: 0;
  display: flex;
  flex-direction: column;
  gap: 12px;
  background: #fff;
  border-radius: 12px;
  padding: 16px;
  box-shadow: 0 2px 8px rgba(0,0,0,0.04);
}

.session-list {
  flex: 1;
  overflow-y: auto;
}

.empty-sessions {
  text-align: center;
  color: #c0c4cc;
  padding: 40px 0;
  font-size: 14px;
}

.session-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px;
  border-radius: 8px;
  cursor: pointer;
  transition: background 0.15s;
  margin-bottom: 4px;
}

.session-item:hover { background: #f5f7fa; }
.session-item.active { background: #ecf5ff; }

.session-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.session-title {
  font-size: 14px;
  font-weight: 500;
  color: #303133;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-meta {
  font-size: 12px;
  color: #c0c4cc;
}

/* ======== 右侧：对话区 ======== */
.qa-main {
  flex: 1;
  display: flex;
  flex-direction: column;
  background: #fff;
  border-radius: 12px;
  padding: 16px;
  box-shadow: 0 2px 8px rgba(0,0,0,0.04);
  min-width: 0;
}

.qa-chat {
  flex: 1;
  overflow-y: auto;
  padding: 0 8px;
  margin-bottom: 12px;
}

.empty-chat {
  text-align: center;
  padding: 80px 0;
  color: #c0c4cc;
}

/* ======== 消息气泡（复用旧样式） ======== */
.qa-item { margin-bottom: 24px; }
.qa-question, .qa-answer { display: flex; gap: 10px; margin-bottom: 8px; }
.qa-question { justify-content: flex-end; }
.qa-avatar { flex-shrink: 0; }
.ai-avatar { background: linear-gradient(135deg, #1e80ff, #4a9eff) !important; font-size: 18px; }
.qa-bubble { max-width: 75%; padding: 12px 16px; border-radius: 12px; line-height: 1.7; font-size: 14px; }
.q-bubble { background: #1e80ff; color: #fff; border-bottom-right-radius: 4px; }
.a-bubble { background: #fff; box-shadow: 0 2px 8px rgba(0,0,0,0.06); border-bottom-left-radius: 4px; }
.sources-box { margin-top: 12px; padding-top: 10px; border-top: 1px solid #ebeef5; }
.sources-box h5 { font-size: 13px; margin-bottom: 6px; color: #909399; }
.source-item { margin-bottom: 8px; padding: 8px; background: #f5f7fa; border-radius: 6px; }
.source-item:last-child { margin-bottom: 0; }
.source-name { font-size: 13px; font-weight: 600; color: #1e80ff; }
.source-score { font-size: 12px; color: #67c23a; margin-left: 12px; }
.source-snippet { font-size: 12px; color: #909399; margin-top: 4px; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; }

/* ======== 输入区 ======== */
.qa-input-box {
  display: flex;
  gap: 12px;
  align-items: flex-end;
}

.qa-input-box .el-textarea { flex: 1; }
.qa-input-box .el-button { height: 40px; }

/* ======== 移动端适配 ======== */
@media (max-width: 768px) {
  .qa-layout { flex-direction: column; height: auto; }
  .qa-sidebar { width: 100%; flex-direction: row; overflow-x: auto; padding: 12px; gap: 8px; }
  .qa-sidebar .el-button { flex-shrink: 0; width: auto; }
  .session-list { display: flex; gap: 8px; overflow-x: auto; }
  .session-item { min-width: 140px; margin-bottom: 0; }
  .qa-main { min-height: 400px; }
}
</style>
