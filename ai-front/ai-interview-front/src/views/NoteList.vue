<template>
  <div class="page-container">
    <div class="page-header">
      <h2 class="page-title">📝 知识库</h2>
      <el-button type="primary" :icon="Plus" @click="$router.push('/notes/new')">新建笔记</el-button>
    </div>

    <!-- 搜索 + 分类筛选 -->
    <div class="toolbar">
      <el-input v-model="keyword" placeholder="搜索笔记..." :prefix-icon="Search" clearable class="search-input"
        @keyup.enter="handleSearch" @clear="handleSearch" />
      <el-select v-model="categoryId" placeholder="全部分类" clearable class="category-select" @change="handleSearch">
        <el-option v-for="cat in categories" :key="cat.id" :label="cat.name" :value="cat.id" />
      </el-select>
      <el-button :icon="Setting" @click="showCategoryDialog = true">管理分类</el-button>
    </div>

    <!-- 笔记卡片 -->
    <div v-if="notes.length === 0 && !loading" class="empty-hint">
      <el-icon :size="64" color="#c0c4cc"><Notebook /></el-icon>
      <p>还没有笔记，点击"新建笔记"开始记录</p>
    </div>

    <div v-loading="loading" class="note-grid">
      <div v-for="note in notes" :key="note.id" class="note-card" :class="{ pinned: note.isPinned === 1 }"
        @click="$router.push(`/notes/${note.id}`)">
        <div class="card-header">
          <span v-if="note.isPinned === 1" class="pin-badge">📌</span>
          <h3 class="card-title">{{ note.title }}</h3>
        </div>
        <p class="card-summary">{{ note.summary || '暂无内容' }}</p>
        <div class="card-meta">
          <el-tag v-if="note.categoryName" size="small" type="info">{{ note.categoryName }}</el-tag>
          <span class="card-time">{{ formatTime(note.updatedTime) }}</span>
        </div>
        <div class="card-actions" @click.stop>
          <el-button text :icon="Edit" size="small" @click="$router.push(`/notes/${note.id}/edit`)">编辑</el-button>
          <el-button text :icon="Top" size="small" @click="handlePin(note)">{{ note.isPinned === 1 ? '取消' : '置顶' }}</el-button>
          <el-popconfirm title="确定删除此笔记？" @confirm="handleDelete(note.id)">
            <template #reference>
              <el-button text :icon="Delete" size="small" type="danger">删除</el-button>
            </template>
          </el-popconfirm>
        </div>
      </div>
    </div>

    <!-- 分页 -->
    <div v-if="total > pageSize" class="pagination-box">
      <el-pagination background :current-page="currentPage" :page-size="pageSize" :total="total"
        layout="prev, pager, next" @current-change="loadNotes" />
    </div>

    <!-- ==================== AI 知识库问答 ==================== -->
    <div class="qa-section">
      <div class="qa-section-header" @click="showQa = !showQa">
        <span>🤖 知识库问答</span>
        <el-text size="small" type="info">基于你的笔记和简历内容智能回答</el-text>
        <el-icon :class="{ rotated: showQa }" style="margin-left:auto"><ArrowDown /></el-icon>
      </div>

      <div v-show="showQa" class="qa-body">
        <div class="qa-messages" ref="qaMsgsRef">
          <div v-if="qaMessages.length === 0" class="qa-empty">
            <el-icon :size="36" color="#c0c4cc"><ChatDotRound /></el-icon>
            <p>输入问题，AI 将从你的知识库中检索相关内容回答</p>
          </div>
          <div v-for="(msg, idx) in qaMessages" :key="idx" class="qa-item">
            <div class="qa-q"><el-avatar :size="28" icon="UserFilled" /><div class="qa-bubble q-bubble">{{ msg.question }}</div></div>
            <div class="qa-a">
              <el-avatar :size="28" class="ai-avatar">🤖</el-avatar>
              <div class="qa-bubble a-bubble">
                <el-skeleton v-if="msg.loading" :rows="2" animated />
                <MarkdownRenderer v-else :text="msg.answer" />
                <div v-if="msg.sources && msg.sources.length > 0" class="qa-sources">
                  <h6>📚 参考来源</h6>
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
          <el-input v-model="qaInput" placeholder="向知识库提问..." :disabled="qaAsking"
            @keyup.ctrl.enter="handleQaAsk" />
          <el-button type="primary" :icon="Promotion" :loading="qaAsking" :disabled="!qaInput.trim()" @click="handleQaAsk">
            提问
          </el-button>
        </div>
      </div>
    </div>

    <!-- 分类管理弹窗 -->
    <el-dialog v-model="showCategoryDialog" title="管理分类" width="480px" destroy-on-close>
      <div class="category-list">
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
import { ref, onMounted, nextTick } from 'vue'
import { Plus, Search, Setting, Edit, Delete, Top, Notebook, ArrowDown, ChatDotRound, Promotion } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { listNotes, deleteNote, togglePin, listCategories, createCategory, updateCategory, deleteCategory } from '@/api/note'
import { ask } from '@/api/qa'
import type { NoteVO, NoteCategory, AskSource } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

// ==================== 笔记列表 ====================

const notes = ref<NoteVO[]>([])
const categories = ref<NoteCategory[]>([])
const loading = ref(false)
const keyword = ref('')
const categoryId = ref<number | undefined>()
const currentPage = ref(1)
const pageSize = 12
const total = ref(0)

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
    notes.value = res.records; total.value = res.total
  } finally { loading.value = false }
}

async function loadCategories() {
  try { categories.value = await listCategories() } catch { /* ignore */ }
}

function handleSearch() { currentPage.value = 1; loadNotes(1) }

async function handlePin(note: NoteVO) {
  try { await togglePin(note.id); note.isPinned = note.isPinned === 1 ? 0 : 1 }
  catch { ElMessage.error('操作失败') }
}

async function handleDelete(id: number) {
  try { await deleteNote(id); ElMessage.success('已删除'); loadNotes(currentPage.value) }
  catch { ElMessage.error('删除失败') }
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

// ==================== AI 问答 ====================

interface QaMessage { question: string; answer: string; sources: AskSource[]; loading: boolean }

const showQa = ref(false)
const qaInput = ref('')
const qaAsking = ref(false)
const qaMessages = ref<QaMessage[]>([])
const qaMsgsRef = ref<HTMLElement>()

function scrollQa() { nextTick(() => { if (qaMsgsRef.value) qaMsgsRef.value.scrollTop = qaMsgsRef.value.scrollHeight }) }

async function handleQaAsk() {
  const q = qaInput.value.trim()
  if (!q || qaAsking.value) return
  showQa.value = true
  qaInput.value = ''
  const msg: QaMessage = { question: q, answer: '', sources: [], loading: true }
  qaMessages.value.push(msg); scrollQa()
  qaAsking.value = true

  // 构建最近 5 轮对话历史
  const history = qaMessages.value
    .filter(m => !m.loading && m.answer)
    .slice(-10)
    .map(m => ({ question: m.question, answer: m.answer }))

  try {
    const res = await ask({ question: q, history: history.length > 0 ? history : undefined } as any)
    msg.answer = res.answer; msg.sources = res.sources
  } catch { msg.answer = '抱歉，请求失败，请稍后重试' }
  finally { msg.loading = false; qaAsking.value = false; scrollQa() }
}
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 20px; }
.toolbar { display: flex; gap: 12px; align-items: center; margin-bottom: 20px; flex-wrap: wrap; }
.search-input { width: 280px; }
.category-select { width: 160px; }
.note-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(300px, 1fr)); gap: 16px; min-height: 200px; }
.note-card { background: #fff; border-radius: 10px; padding: 20px; cursor: pointer; transition: all 0.2s; border: 1px solid #ebeef5; position: relative; }
.note-card:hover { box-shadow: 0 4px 16px rgba(0,0,0,0.08); transform: translateY(-2px); }
.note-card.pinned { border-color: #e6a23c; background: #fef9f0; }
.card-header { display: flex; align-items: center; gap: 6px; margin-bottom: 10px; }
.pin-badge { font-size: 14px; }
.card-title { font-size: 16px; font-weight: 600; color: #303133; margin: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.card-summary { color: #909399; font-size: 13px; line-height: 1.6; margin-bottom: 12px; display: -webkit-box; -webkit-line-clamp: 3; -webkit-box-orient: vertical; overflow: hidden; min-height: 40px; }
.card-meta { display: flex; justify-content: space-between; align-items: center; margin-bottom: 8px; }
.card-time { font-size: 12px; color: #c0c4cc; }
.card-actions { display: flex; gap: 4px; border-top: 1px solid #f2f2f2; padding-top: 10px; }
.empty-hint { text-align: center; padding: 80px 0; color: #c0c4cc; }
.pagination-box { display: flex; justify-content: center; margin-top: 24px; }

/* Q&A 区域 */
.qa-section { margin-top: 32px; background: #fff; border-radius: 10px; border: 1px solid #ebeef5; overflow: hidden; }
.qa-section-header { display: flex; align-items: center; gap: 10px; padding: 14px 20px; cursor: pointer; user-select: none; background: #fafbfc; border-bottom: 1px solid #ebeef5; font-size: 15px; font-weight: 600; }
.qa-section-header:hover { background: #f5f7fa; }
.qa-section-header .el-icon { transition: transform 0.2s; font-size: 14px; color: #909399; }
.qa-section-header .el-icon.rotated { transform: rotate(180deg); }
.qa-body { display: flex; flex-direction: column; }
.qa-messages { min-height: 120px; max-height: 360px; overflow-y: auto; padding: 16px 20px; }
.qa-empty { text-align: center; padding: 30px 0; color: #c0c4cc; font-size: 13px; }
.qa-item { margin-bottom: 16px; }
.qa-q, .qa-a { display: flex; gap: 8px; margin-bottom: 6px; }
.qa-q { justify-content: flex-end; }
.ai-avatar { background: linear-gradient(135deg, #667eea, #764ba2) !important; font-size: 14px; }
.qa-bubble { max-width: 75%; padding: 10px 14px; border-radius: 10px; line-height: 1.6; font-size: 13px; }
.q-bubble { background: #409eff; color: #fff; border-bottom-right-radius: 3px; }
.a-bubble { background: #f5f7fa; border-bottom-left-radius: 3px; }
.qa-sources { margin-top: 10px; padding-top: 8px; border-top: 1px solid #e4e7ed; }
.qa-sources h6 { font-size: 12px; margin: 0 0 6px; color: #909399; }
.qa-source { margin-bottom: 6px; padding: 6px 8px; background: #fff; border-radius: 4px; }
.qa-source:last-child { margin-bottom: 0; }
.src-name { font-size: 12px; font-weight: 600; color: #409eff; }
.src-score { font-size: 11px; color: #67c23a; margin-left: 8px; }
.src-snippet { font-size: 11px; color: #909399; margin: 3px 0 0; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; }
.qa-input-row { display: flex; gap: 10px; padding: 12px 20px; border-top: 1px solid #ebeef5; background: #fafbfc; }
.qa-input-row .el-input { flex: 1; }

.category-row { display: flex; justify-content: space-between; align-items: center; padding: 10px 0; border-bottom: 1px solid #f2f2f2; }
.add-category { display: flex; gap: 10px; margin-top: 16px; }
</style>
