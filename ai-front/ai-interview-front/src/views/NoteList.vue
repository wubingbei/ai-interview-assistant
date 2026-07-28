<template>
  <div class="notes-page">
    <div class="page-header">
      <h2 class="page-title">知识库</h2>
      <div class="page-header-right">
        <el-button :icon="ChatDotRound" @click="showQa = !showQa">
          {{ showQa ? '收起问答' : '智能问答' }}
        </el-button>
        <el-button type="primary" :icon="Plus" @click="startCreate">新建笔记</el-button>
      </div>
    </div>

    <div class="kb-workspace">
      <!-- ==================== 左侧目录栏 ==================== -->
      <aside class="kb-sidebar">
        <!-- 搜索 -->
        <div class="sidebar-search">
          <el-input
            v-model="keyword"
            placeholder="搜索笔记..."
            :prefix-icon="Search"
            clearable
            @keyup.enter="handleSearch"
            @clear="handleSearch"
          />
        </div>

        <!-- 分类 -->
        <div class="sidebar-section">
          <div class="section-label">
            <span>分类</span>
            <el-icon class="label-action" title="管理分类" @click="showCategoryDialog = true"><Setting /></el-icon>
          </div>
          <ul class="category-list">
            <li :class="['category-item', { active: !categoryId }]" @click="selectCategory(undefined)">
              <el-icon class="cat-icon"><Files /></el-icon>
              <span class="cat-name">全部笔记</span>
              <span class="cat-count">{{ total }}</span>
            </li>
            <li
              v-for="cat in categories"
              :key="cat.id"
              :class="['category-item', { active: categoryId === cat.id }]"
              @click="selectCategory(cat.id)"
            >
              <el-icon class="cat-icon"><Folder /></el-icon>
              <span class="cat-name">{{ cat.name }}</span>
            </li>
          </ul>
        </div>

        <!-- 笔记列表 -->
        <div class="sidebar-section notes-section">
          <div class="section-label"><span>笔记</span></div>
          <div v-loading="loading" class="sidebar-note-list">
            <div v-if="notes.length === 0 && !loading" class="sidebar-empty">暂无笔记</div>
            <div
              v-for="note in notes"
              :key="note.id"
              :class="['sidebar-note-item', { active: selectedId === note.id }]"
              @click="selectNote(note)"
            >
              <div class="sn-title">
                <span v-if="note.isPinned === 1" class="pin-dot" title="已置顶"></span>
                <span class="sn-title-text">{{ note.title }}</span>
              </div>
              <div class="sn-time">{{ formatDate(note.updatedTime) }}</div>
            </div>
          </div>
          <div v-if="total > pageSize" class="sidebar-pagination">
            <el-pagination
              small
              background
              :current-page="currentPage"
              :page-size="pageSize"
              :total="total"
              layout="prev, pager, next"
              @current-change="loadNotes"
            />
          </div>
        </div>
      </aside>

      <!-- ==================== 右侧阅读/编辑区 ==================== -->
      <main class="kb-reader">
        <!-- 编辑态：就地编辑（备忘录式） -->
        <div v-if="mode === 'edit'" class="reader-body">
          <input
            ref="editTitleRef"
            v-model="editForm.title"
            class="edit-title-input"
            placeholder="输入标题..."
            maxlength="100"
          />
          <div class="edit-meta-row">
            <el-select v-model="editForm.categoryId" placeholder="选择分类（可选）" clearable size="small" style="width:160px">
              <el-option v-for="cat in categories" :key="cat.id" :label="cat.name" :value="cat.id" />
            </el-select>
            <el-input v-model="editForm.tags" placeholder="标签，逗号分隔（可选）" size="small" style="flex:1" maxlength="200" />
            <el-button size="small" @click="cancelEdit">取消</el-button>
            <el-button
              size="small"
              type="primary"
              :loading="saving"
              :disabled="!editForm.title.trim() || !editForm.content.trim()"
              @click="saveEdit"
            >
              {{ editForm.id ? '保存' : '创建' }}
            </el-button>
          </div>
          <textarea
            ref="editContentRef"
            v-model="editForm.content"
            class="edit-content-area"
            placeholder="开始写笔记..."
            @input="autoResizeEdit"
          ></textarea>
        </div>

        <!-- 加载态 -->
        <div v-else-if="detailLoading" class="reader-body">
          <el-skeleton :rows="2" animated style="margin-bottom: 24px" />
          <el-skeleton :rows="6" animated />
        </div>

        <!-- 阅读态 -->
        <div v-else-if="detail" class="reader-body">
          <h1 class="reader-title">{{ detail.title }}</h1>
          <div class="reader-meta">
            <el-tag v-if="detail.categoryName" size="small" type="info">{{ detail.categoryName }}</el-tag>
            <span v-if="detail.tags" class="meta-tags">{{ detail.tags }}</span>
            <span class="meta-time">更新于 {{ formatTime(detail.updatedTime) }}</span>
            <div class="reader-actions">
              <el-button text :icon="Edit" size="small" @click="startEdit">编辑</el-button>
              <el-button text :icon="Top" size="small" @click="handlePin(detail)">
                {{ detail.isPinned === 1 ? '取消置顶' : '置顶' }}
              </el-button>
              <el-popconfirm title="确定删除此笔记？" @confirm="handleDelete(detail.id)">
                <template #reference>
                  <el-button text :icon="Delete" size="small" type="danger">删除</el-button>
                </template>
              </el-popconfirm>
            </div>
          </div>
          <el-divider />
          <pre v-if="detail.content" class="reader-content">{{ detail.content }}</pre>
          <div v-else class="reader-no-content">这篇笔记还没有内容，点击右上角「编辑」开始撰写</div>
        </div>

        <!-- 空态 -->
        <div v-else class="reader-empty">
          <el-icon :size="56" color="#b0d1ff"><Notebook /></el-icon>
          <p>{{ notes.length > 0 ? '从左侧选择一篇笔记开始阅读' : '暂无笔记，点击右上角「新建笔记」开始记录' }}</p>
        </div>
      </main>

      <!-- ==================== AI 问答抽屉 ==================== -->
      <transition name="drawer-slide">
        <aside v-if="showQa" class="qa-drawer">
          <!-- 头部 -->
          <div class="qa-drawer-header">
            <div v-if="showHistory" class="qa-title">
              <el-icon class="qa-title-icon"><Clock /></el-icon>
              <span>问答历史</span>
            </div>
            <div v-else class="qa-title">
              <el-icon class="qa-title-icon"><ChatDotRound /></el-icon>
              <span>智能问答</span>
              <el-text size="small" type="info" class="qa-subtitle">基于笔记与简历</el-text>
            </div>
            <div class="qa-header-right">
              <el-button v-if="!showHistory" text :icon="Clock" size="small" @click="openHistory" title="历史记录" />
              <el-button v-else text size="small" @click="showHistory = false">返回对话</el-button>
              <el-button text :icon="Close" circle size="small" @click="showQa = false" title="收起" />
            </div>
          </div>

          <!-- 历史面板 -->
          <div v-if="showHistory" class="qa-history">
            <el-button type="primary" size="small" :icon="Plus" class="new-session-btn"
              @click="newSession(); showHistory = false">
              新对话
            </el-button>
            <div v-if="sessions.length === 0" class="qa-empty">
              <el-icon :size="36" color="#c0c4cc"><ChatDotRound /></el-icon>
              <p>暂无历史问答</p>
            </div>
            <div
              v-for="s in sessions"
              :key="s.id"
              class="session-row"
              @click="openSession(s)"
            >
              <div class="session-info">
                <span class="session-title">{{ s.title }}</span>
                <span class="session-meta">{{ s.messageCount }} 条对话 · {{ formatTime(s.updatedTime) }}</span>
              </div>
              <el-popconfirm
                title="确定删除此对话？"
                @confirm.stop="handleDeleteSession(s.id)"
              >
                <template #reference>
                  <el-button
                    text :icon="Delete" size="small" type="danger"
                    @click.stop
                  />
                </template>
              </el-popconfirm>
            </div>
          </div>

          <!-- 消息区 -->
          <template v-else>
            <div class="qa-messages" ref="qaMsgsRef">
              <div v-if="qaMessages.length === 0" class="qa-empty">
                <el-icon :size="40" color="#c0c4cc"><ChatDotRound /></el-icon>
                <p>输入问题，AI 将从你的知识库中检索相关内容回答</p>
                <div class="qa-suggestions">
                  <span v-for="s in qaSuggestions" :key="s" class="qa-suggestion" @click="useSuggestion(s)">{{ s }}</span>
                </div>
              </div>
              <div v-for="(msg, idx) in qaMessages" :key="idx" class="qa-item">
                <div class="qa-q">
                  <div class="qa-bubble q-bubble">{{ msg.question }}</div>
                  <el-avatar :size="28" class="user-avatar" icon="UserFilled" />
                </div>
                <div class="qa-a">
                  <el-avatar :size="28" class="ai-avatar">AI</el-avatar>
                  <div class="qa-bubble a-bubble">
                    <el-skeleton v-if="msg.loading" :rows="2" animated />
                    <MarkdownRenderer v-else :text="msg.answer" />
                    <div v-if="msg.sources && msg.sources.length > 0" class="qa-sources">
                      <h6>参考来源</h6>
                      <div v-for="(s, si) in msg.sources" :key="si" class="qa-source">
                        <span class="src-name">{{ s.fileName }}</span>
                        <span class="src-score">{{ (s.score * 100).toFixed(0) }}%</span>
                        <p class="src-snippet">{{ s.snippet }}</p>
                      </div>
                    </div>
                  </div>
                </div>
              </div>
            </div>

            <div class="qa-input-row">
              <el-input
                v-model="qaInput"
                placeholder="向知识库提问… (Ctrl+Enter)"
                :disabled="qaAsking"
                @keyup.ctrl.enter="handleQaAsk"
              />
              <el-button type="primary" :icon="Promotion" :loading="qaAsking" :disabled="!qaInput.trim()" @click="handleQaAsk">
                提问
              </el-button>
            </div>
          </template>
        </aside>
      </transition>
    </div>

    <!-- 分类管理弹窗 -->
    <el-dialog v-model="showCategoryDialog" title="管理分类" width="480px" destroy-on-close>
      <div class="dialog-category-list">
        <div v-for="cat in categories" :key="cat.id" class="category-row">
          <span>{{ cat.name }}</span>
          <div>
            <el-button text :icon="Edit" size="small" @click="startRename(cat)">重命名</el-button>
            <el-popconfirm title="确定删除此分类？" @confirm="handleDeleteCategory(cat.id)">
              <template #reference>
                <el-button text :icon="Delete" size="small" type="danger">删除</el-button>
              </template>
            </el-popconfirm>
          </div>
        </div>
        <div v-if="categories.length === 0" style="color:#909399;text-align:center;padding:20px">暂无分类</div>
      </div>
      <div class="add-category">
        <el-input v-model="newCategoryName" placeholder="新分类名称" size="small" style="flex:1" />
        <el-button size="small" type="primary" :disabled="!newCategoryName.trim()" @click="handleAddCategory">添加</el-button>
      </div>
      <el-dialog v-model="renameVisible" title="重命名分类" width="320px" append-to-body>
        <el-input v-model="renameName" placeholder="分类名称" />
        <template #footer>
          <el-button @click="renameVisible = false">取消</el-button>
          <el-button type="primary" :disabled="!renameName.trim()" @click="handleRename">确定</el-button>
        </template>
      </el-dialog>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted, nextTick } from 'vue'
import { Plus, Search, Setting, Edit, Delete, Top, Notebook, ChatDotRound, Promotion, Files, Folder, Close, Clock } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { listNotes, getNote, createNote, updateNote, deleteNote, togglePin, listCategories, createCategory, updateCategory, deleteCategory } from '@/api/note'
import { ask, listSessions, getSessionMessages, deleteSession } from '@/api/qa'
import type { NoteVO, NoteCategory, AskSource, QaSessionVO, QaMessageVO } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

// ==================== 笔记列表 ====================

const notes = ref<NoteVO[]>([])
const categories = ref<NoteCategory[]>([])
const loading = ref(false)
const keyword = ref('')
const categoryId = ref<number | undefined>()
const currentPage = ref(1)
const pageSize = 15
const total = ref(0)

// ==================== 阅读区 ====================

const selectedId = ref<number>()
const detail = ref<NoteVO | null>(null)
const detailLoading = ref(false)

// ==================== 就地编辑（语雀式：打开即可编辑，不跳页） ====================

const mode = ref<'view' | 'edit'>('view')
const saving = ref(false)
const editForm = reactive({
  id: undefined as number | undefined,
  title: '',
  content: '',
  tags: '',
  categoryId: undefined as number | undefined
})
const editTitleRef = ref<HTMLInputElement>()
const editContentRef = ref<HTMLTextAreaElement>()

/* 正文随内容自动增高（备忘录体验） */
function autoResizeEdit() {
  const el = editContentRef.value
  if (!el) return
  el.style.height = 'auto'
  el.style.height = Math.max(320, el.scrollHeight) + 'px'
}

function startEdit() {
  if (!detail.value) return
  editForm.id = detail.value.id
  editForm.title = detail.value.title
  editForm.content = detail.value.content || ''
  editForm.tags = detail.value.tags || ''
  editForm.categoryId = detail.value.categoryId
  mode.value = 'edit'
  nextTick(() => { autoResizeEdit(); editContentRef.value?.focus() })
}

function startCreate() {
  editForm.id = undefined
  editForm.title = ''
  editForm.content = ''
  editForm.tags = ''
  editForm.categoryId = categoryId.value // 沿用当前筛选的分类
  mode.value = 'edit'
  nextTick(() => { autoResizeEdit(); editTitleRef.value?.focus() })
}

function cancelEdit() {
  mode.value = 'view'
}

async function saveEdit() {
  if (saving.value) return
  saving.value = true
  try {
    const payload = {
      title: editForm.title.trim(),
      content: editForm.content.trim(),
      tags: editForm.tags.trim() || undefined,
      categoryId: editForm.categoryId
    }
    if (editForm.id) {
      await updateNote(editForm.id, payload)
      ElMessage.success('已保存')
      detail.value = await getNote(editForm.id)
      mode.value = 'view'
      loadNotes(currentPage.value)
    } else {
      const created = await createNote(payload as any)
      ElMessage.success('笔记已创建')
      selectedId.value = created.id
      detail.value = created.content !== undefined ? created : await getNote(created.id)
      mode.value = 'view'
      loadNotes(1)
    }
  } catch { ElMessage.error('保存失败') }
  finally { saving.value = false }
}

const showCategoryDialog = ref(false)
const newCategoryName = ref('')
const renameVisible = ref(false)
const renameName = ref('')
const renamingCat = ref<NoteCategory | null>(null)

onMounted(() => { loadNotes(1); loadCategories() })

async function loadNotes(page: number) {
  loading.value = true; currentPage.value = page
  try {
    const res = await listNotes({ page, size: pageSize, categoryId: categoryId.value, keyword: keyword.value || undefined })
    // 当前页被删空时回退一页
    if (res.records.length === 0 && page > 1 && res.total > 0) {
      loading.value = false
      return loadNotes(page - 1)
    }
    notes.value = res.records; total.value = res.total
    // 若当前选中项不在本页，自动选中第一篇（语雀式默认打开首篇）
    if (notes.value.length > 0 && !notes.value.some(n => n.id === selectedId.value)) {
      selectNote(notes.value[0])
    } else if (notes.value.length === 0) {
      selectedId.value = undefined; detail.value = null
    }
  } finally { loading.value = false }
}

async function selectNote(note: NoteVO) {
  selectedId.value = note.id
  mode.value = 'view'
  detailLoading.value = true
  try {
    const res = await getNote(note.id)
    if (selectedId.value === note.id) detail.value = res
  } catch {
    if (selectedId.value === note.id) { detail.value = null; ElMessage.error('加载笔记失败') }
  } finally {
    if (selectedId.value === note.id) detailLoading.value = false
  }
}

async function loadCategories() {
  try { categories.value = await listCategories() } catch { /* ignore */ }
}

function selectCategory(id: number | undefined) { categoryId.value = id; handleSearch() }

function handleSearch() {
  currentPage.value = 1
  selectedId.value = undefined; detail.value = null
  mode.value = 'view'
  loadNotes(1)
}

async function handlePin(note: NoteVO) {
  try {
    await togglePin(note.id)
    if (detail.value && detail.value.id === note.id) {
      detail.value.isPinned = detail.value.isPinned === 1 ? 0 : 1
    }
    loadNotes(currentPage.value)
  } catch { ElMessage.error('操作失败') }
}

async function handleDelete(id: number) {
  try {
    await deleteNote(id)
    ElMessage.success('已删除')
    if (selectedId.value === id) { selectedId.value = undefined; detail.value = null }
    loadNotes(currentPage.value)
  } catch { ElMessage.error('删除失败') }
}

async function handleAddCategory() {
  const name = newCategoryName.value.trim()
  if (!name) return
  try { await createCategory(name); newCategoryName.value = ''; ElMessage.success('分类已添加'); loadCategories() }
  catch { ElMessage.error('添加失败') }
}

function startRename(cat: NoteCategory) { renamingCat.value = cat; renameName.value = cat.name; renameVisible.value = true }

async function handleRename() {
  if (!renamingCat.value || !renameName.value.trim()) return
  try { await updateCategory(renamingCat.value.id, renameName.value.trim()); renameVisible.value = false; ElMessage.success('已重命名'); loadCategories() }
  catch { ElMessage.error('重命名失败') }
}

async function handleDeleteCategory(id: number) {
  try { await deleteCategory(id); ElMessage.success('分类已删除'); loadCategories(); loadNotes(currentPage.value) }
  catch { ElMessage.error('删除失败') }
}

function formatTime(t: string) { return t ? t.replace('T', ' ').substring(0, 16) : '' }
function formatDate(t: string) { return t ? t.substring(5, 10) : '' }

// ==================== AI 问答 ====================

interface QaMessage { question: string; answer: string; sources: AskSource[]; loading: boolean }

const showQa = ref(false)
const showHistory = ref(false)
const qaInput = ref('')
const qaAsking = ref(false)
const qaMessages = ref<QaMessage[]>([])
const qaMsgsRef = ref<HTMLElement>()

/* 会话 */
const sessions = ref<QaSessionVO[]>([])
const activeSessionId = ref<number>()

/* 新手引导问题（点击即填入输入框） */
const qaSuggestions = [
  '总结我最近的笔记要点',
  '我的笔记里有哪些薄弱知识点？',
  '帮我梳理下笔记之间的关联'
]

function useSuggestion(s: string) {
  qaInput.value = s
  handleQaAsk()
}

function scrollQa() { nextTick(() => { if (qaMsgsRef.value) qaMsgsRef.value.scrollTop = qaMsgsRef.value.scrollHeight }) }

async function loadSessions() {
  try { sessions.value = await listSessions() } catch { /* ignore */ }
}

function openHistory() {
  showHistory.value = true
  loadSessions()
}

async function openSession(session: QaSessionVO) {
  showHistory.value = false
  activeSessionId.value = session.id
  try {
    const msgs = await getSessionMessages(session.id)
    qaMessages.value = msgs.map(m => ({
      question: m.question,
      answer: m.answer,
      sources: m.sources,
      loading: false
    }))
    scrollQa()
  } catch { ElMessage.error('加载对话失败') }
}

function newSession() {
  activeSessionId.value = undefined
  qaMessages.value = []
}

async function handleDeleteSession(id: number) {
  try {
    await deleteSession(id)
    ElMessage.success('已删除')
    if (activeSessionId.value === id) {
      activeSessionId.value = undefined
      qaMessages.value = []
    }
    loadSessions()
  } catch { ElMessage.error('删除失败') }
}

async function handleQaAsk() {
  const q = qaInput.value.trim()
  if (!q || qaAsking.value) return
  showQa.value = true
  showHistory.value = false
  qaInput.value = ''
  const msg: QaMessage = { question: q, answer: '', sources: [], loading: true }
  qaMessages.value.push(msg); scrollQa()
  qaAsking.value = true

  try {
    const res = await ask({ question: q, sessionId: activeSessionId.value })
    msg.answer = res.answer; msg.sources = res.sources
    // 首次提问时后端创建会话，前端记录 sessionId
    if (res.sessionId && !activeSessionId.value) {
      activeSessionId.value = res.sessionId
    }
  } catch { msg.answer = '抱歉，请求失败，请稍后重试' }
  finally { msg.loading = false; qaAsking.value = false; scrollQa() }
}
</script>

<style scoped>
/* ==================== 页面骨架 ==================== */

.notes-page {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 100px); /* 60px 顶栏 + el-main 上下各 20px padding */
  padding: 24px;
  max-width: 1400px;
  margin: 0 auto;
  box-sizing: border-box;
  width: 100%;
}

.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 16px; flex-shrink: 0; }

.page-header-right { display: flex; gap: 10px; align-items: center; }

/* ==================== 双栏工作区 ==================== */

.kb-workspace {
  flex: 1;
  min-height: 440px;
  display: flex;
  gap: 16px;
  overflow: hidden;
}

/* ==================== 左侧目录栏 ==================== */

.kb-sidebar {
  width: 264px;
  flex-shrink: 0;
  background: #fff;
  border-radius: 8px;
  border: 1px solid #ebeef5;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.sidebar-search {
  padding: 12px;
  border-bottom: 1px solid #f2f3f5;
  flex-shrink: 0;
}

.sidebar-section {
  flex-shrink: 0;
  padding: 10px 0 6px;
  border-bottom: 1px solid #f2f3f5;
  max-height: 34%;
  overflow-y: auto;
}

.sidebar-section.notes-section {
  flex: 1;
  min-height: 0;
  max-height: none;
  border-bottom: none;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  padding-bottom: 0;
}

.section-label {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  font-weight: 600;
  color: #909399;
  letter-spacing: 0.05em;
  padding: 0 14px 8px;
}

.label-action {
  cursor: pointer;
  color: #c0c4cc;
  font-size: 14px;
}

.label-action:hover { color: #1e80ff; }

.category-list {
  list-style: none;
  margin: 0;
  padding: 0;
}

.category-item {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 14px;
  cursor: pointer;
  font-size: 14px;
  color: #4a4a5a;
  border-left: 3px solid transparent;
  transition: all 0.15s;
}

.category-item:hover { background: #f7f8fa; }

.category-item.active {
  color: #1e80ff;
  background: #e8f3ff;
  border-left-color: #1e80ff;
  font-weight: 600;
}

.category-item.active .cat-count { color: #1e80ff; }

.cat-icon { font-size: 15px; flex-shrink: 0; color: #909399; }
.category-item.active .cat-icon { color: #1e80ff; }

.cat-name {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.cat-count {
  font-size: 12px;
  color: #909399;
  flex-shrink: 0;
}

/* ---- 侧栏笔记列表 ---- */

.sidebar-note-list {
  flex: 1;
  min-height: 60px;
  overflow-y: auto;
  padding-bottom: 4px;
}

.sidebar-empty {
  text-align: center;
  color: #c0c4cc;
  font-size: 13px;
  padding: 32px 0;
}

.sidebar-note-item {
  padding: 9px 14px;
  cursor: pointer;
  border-left: 3px solid transparent;
  transition: background 0.15s;
}

.sidebar-note-item:hover { background: #f7f8fa; }

.sidebar-note-item.active {
  background: #e8f3ff;
  border-left-color: #1e80ff;
}

.sn-title {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 14px;
  color: #303133;
  font-weight: 500;
}

.sidebar-note-item.active .sn-title { color: #1e80ff; font-weight: 600; }

.sn-title-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.pin-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #faad14;
  flex-shrink: 0;
}

.sn-time {
  font-size: 12px;
  color: #c0c4cc;
  margin-top: 2px;
}

.sidebar-pagination {
  flex-shrink: 0;
  padding: 8px 10px;
  border-top: 1px solid #f2f3f5;
  display: flex;
  justify-content: center;
}

.sidebar-pagination :deep(.el-pagination) {
  justify-content: center;
  padding: 0;
}

/* ==================== 右侧阅读区 ==================== */

.kb-reader {
  flex: 1;
  min-width: 0;
  background: #fff;
  border-radius: 8px;
  border: 1px solid #ebeef5;
  overflow-y: auto;
}

.reader-body {
  max-width: 860px;
  margin: 0 auto;
  padding: 36px 44px 48px;
}

.reader-title {
  font-size: 26px;
  font-weight: 700;
  color: #1a1a2e;
  line-height: 1.4;
  margin: 0 0 10px;
  word-break: break-all;
}

.reader-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 13px;
  color: #909399;
}

.meta-tags { color: #b0b8c4; }
.meta-time { white-space: nowrap; }

.reader-actions {
  margin-left: auto;
  display: flex;
  gap: 2px;
  flex-shrink: 0;
}

.reader-content { margin-top: 8px; }

.reader-no-content {
  text-align: center;
  color: #c0c4cc;
  padding: 60px 0;
  font-size: 14px;
}

.reader-empty {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 14px;
  color: #909399;
  font-size: 14px;
  padding: 40px 20px;
  text-align: center;
}

/* ==================== 编辑态（备忘录式就地编辑） ==================== */

.edit-title-input {
  width: 100%;
  border: none;
  outline: none;
  font-size: 26px;
  font-weight: 700;
  color: #1a1a2e;
  font-family: inherit;
  line-height: 1.4;
  padding: 4px 0 14px;
  margin-bottom: 14px;
  border-bottom: 1px solid #ebeef5;
  background: transparent;
  box-sizing: border-box;
}

.edit-title-input::placeholder { color: #c0c4cc; }

.edit-meta-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-bottom: 18px;
}

.edit-content-area {
  width: 100%;
  border: none;
  outline: none;
  resize: none;
  overflow: hidden;
  font-size: 15px;
  line-height: 1.8;
  color: #303133;
  font-family: inherit;
  padding: 0;
  min-height: 320px;
  background: transparent;
  box-sizing: border-box;
}

.edit-content-area::placeholder { color: #c0c4cc; }

/* ==================== Q&A 抽屉（右侧并排） ==================== */

.qa-drawer {
  width: 420px;
  flex-shrink: 0;
  background: #fff;
  border: 1px solid #ebeef5;
  border-radius: 8px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  margin-left: 0;
  box-shadow: 0 2px 12px rgba(30, 128, 255, 0.06);
}

.qa-drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 12px 16px;
  border-bottom: 1px solid #f2f3f5;
  flex-shrink: 0;
}

.qa-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 15px;
  font-weight: 600;
  color: #1a1a2e;
}

.qa-title-icon {
  font-size: 16px;
  color: #1e80ff;
}

.qa-subtitle { margin-left: 4px; font-weight: 400; }

.qa-header-right { display: flex; align-items: center; gap: 4px; }

/* ==================== 历史面板 ==================== */

.qa-history {
  flex: 1;
  overflow-y: auto;
  padding: 12px 16px;
  background: #fafbfc;
}

.new-session-btn {
  width: 100%;
  margin-bottom: 12px;
}

.session-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 10px 12px;
  cursor: pointer;
  border-radius: 6px;
  transition: background 0.15s;
}

.session-row:hover { background: #f0f2f5; }

.session-info {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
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

.qa-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 16px;
  background: #fafbfc;
}

.qa-empty {
  text-align: center;
  padding: 40px 0;
  color: #c0c4cc;
  font-size: 13px;
}

.qa-empty p { margin: 10px 0 16px; }

.qa-suggestions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  justify-content: center;
  padding: 0 8px;
}

.qa-suggestion {
  font-size: 12px;
  color: #1e80ff;
  background: #e8f3ff;
  border: 1px solid #d6e9ff;
  padding: 6px 12px;
  border-radius: 14px;
  cursor: pointer;
  transition: all 0.15s;
}

.qa-suggestion:hover {
  background: #1e80ff;
  color: #fff;
  border-color: #1e80ff;
}

.qa-item { margin-bottom: 16px; }

.qa-q, .qa-a {
  display: flex;
  gap: 8px;
  margin-bottom: 6px;
}

.qa-q {
  justify-content: flex-end;
}

.user-avatar {
  background: #e8f3ff;
  color: #1e80ff;
  font-size: 13px;
}

.ai-avatar {
  background: linear-gradient(135deg, #1e80ff, #4a9eff) !important;
  color: #fff;
  font-size: 12px;
  font-weight: 700;
}

.qa-bubble {
  max-width: 80%;
  padding: 10px 14px;
  border-radius: 10px;
  line-height: 1.6;
  font-size: 13px;
  word-break: break-word;
}

.qa-bubble.q-bubble {
  background: #1e80ff;
  color: #fff;
  border-bottom-right-radius: 3px;
}

.qa-bubble.a-bubble {
  background: #fff;
  border-bottom-left-radius: 3px;
  border: 1px solid #ebeef5;
}

.qa-sources {
  margin-top: 10px;
  padding-top: 8px;
  border-top: 1px solid #e4e7ed;
}

.qa-sources h6 {
  font-size: 12px;
  margin: 0 0 6px;
  color: #909399;
}

.qa-source {
  margin-bottom: 6px;
  padding: 6px 8px;
  background: #f7f8fa;
  border-radius: 4px;
}

.qa-source:last-child { margin-bottom: 0; }

.src-name { font-size: 12px; font-weight: 600; color: #1e80ff; }
.src-score { font-size: 11px; color: #67c23a; margin-left: 8px; }

.src-snippet {
  font-size: 11px;
  color: #909399;
  margin: 3px 0 0;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.qa-input-row {
  display: flex;
  gap: 8px;
  padding: 12px 16px;
  border-top: 1px solid #f2f3f5;
  background: #fff;
  flex-shrink: 0;
}

.qa-input-row .el-input { flex: 1; }

/* 抽屉滑入动画 */
.drawer-slide-enter-active,
.drawer-slide-leave-active {
  transition: width 0.28s ease, opacity 0.28s ease, margin-left 0.28s ease;
  overflow: hidden;
}

.drawer-slide-enter-from,
.drawer-slide-leave-to {
  width: 0 !important;
  opacity: 0;
  margin-left: 0 !important;
  border-color: transparent;
}

/* ==================== 分类管理弹窗 ==================== */

.category-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 10px 0;
  border-bottom: 1px solid #f2f2f2;
}

.add-category {
  display: flex;
  gap: 10px;
  margin-top: 16px;
}

/* ==================== 移动端响应式 ==================== */

@media (max-width: 768px) {
  .notes-page {
    height: auto;
    padding: 12px;
  }

  .kb-workspace {
    flex-direction: column;
    overflow: visible;
    min-height: 0;
  }

  .kb-sidebar {
    width: 100%;
  }

  .sidebar-section {
    max-height: none;
  }

  .sidebar-note-list {
    max-height: 260px;
  }

  .kb-reader {
    overflow-y: visible;
    min-height: 320px;
  }

  .reader-body {
    padding: 22px 18px 32px;
  }

  .reader-title { font-size: 21px; }

  .reader-actions {
    width: 100%;
    margin-left: 0;
    justify-content: flex-end;
  }

  .edit-title-input { font-size: 21px; }

  .edit-content-area { min-height: 240px; }

  /* 移动端：抽屉变全屏底部 sheet */
  .qa-drawer {
    position: fixed;
    left: 0;
    right: 0;
    bottom: 0;
    top: 60px; /* 顶栏之下 */
    width: 100% !important;
    z-index: 100;
    border-radius: 12px 12px 0 0;
    box-shadow: 0 -4px 20px rgba(0, 0, 0, 0.1);
    margin-left: 0 !important;
  }

  .drawer-slide-enter-from,
  .drawer-slide-leave-to {
    transform: translateY(100%);
    width: 100% !important;
  }
}
</style>
