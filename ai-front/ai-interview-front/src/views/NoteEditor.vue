<template>
  <div class="page-container">
    <div class="page-header">
      <el-button :icon="ArrowLeft" @click="$router.back()">返回</el-button>
      <h2 class="page-title">{{ modeText }}</h2>
      <div v-if="isView" style="margin-left:auto">
        <el-button :icon="Edit" type="primary" @click="$router.push(`/notes/${noteId}/edit`)">编辑</el-button>
      </div>
    </div>

    <div class="editor-container">
      <!-- 标题 -->
      <el-input v-model="title" placeholder="笔记标题" size="large" class="title-input"
        maxlength="100" show-word-limit :disabled="isView" />

      <!-- 分类 + 标签（仅编辑模式显示） -->
      <div v-if="!isView" class="meta-row">
        <el-select v-model="categoryId" placeholder="选择分类（可选）" clearable style="width:180px">
          <el-option v-for="cat in categories" :key="cat.id" :label="cat.name" :value="cat.id" />
        </el-select>
        <el-input v-model="tags" placeholder="标签，逗号分隔（可选）" style="flex:1" maxlength="200" />
      </div>
      <div v-else class="meta-row">
        <el-tag v-if="categoryName" type="info">{{ categoryName }}</el-tag>
        <span v-if="tags" class="tags-text">{{ tags }}</span>
        <span class="meta-time">更新于 {{ updateTime }}</span>
      </div>

      <!-- 查看模式：仅显示渲染后的 Markdown -->
      <div v-if="isView" class="view-body">
        <MarkdownRenderer v-if="content" :text="content" />
        <div v-else style="color:#c0c4cc;text-align:center;padding:60px 0">暂无内容</div>
      </div>

      <!-- 编辑模式：左右分栏 -->
      <div v-else class="editor-split">
        <div class="editor-pane">
          <div class="pane-label">编辑</div>
          <el-input v-model="content" type="textarea" :rows="20" placeholder="在此输入 Markdown 内容..."
            class="content-textarea" />
        </div>
        <div class="preview-pane">
          <div class="pane-label">预览</div>
          <MarkdownRenderer v-if="content" :text="content" class="preview-body" />
          <div v-else class="preview-empty">预览区域</div>
        </div>
      </div>

      <!-- 编辑/创建模式操作按钮 -->
      <div v-if="!isView" class="editor-actions">
        <el-button @click="$router.back()">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!title.trim() || !content.trim()" @click="handleSave">
          {{ isEdit ? '保存修改' : '创建笔记' }}
        </el-button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Edit } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { createNote, updateNote, getNote, listCategories } from '@/api/note'
import type { NoteCategory } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

const route = useRoute()
const router = useRouter()
const noteId = route.params.id as string | undefined

const isView = computed(() => !!noteId && !route.path.endsWith('/edit'))
const isEdit = computed(() => !!noteId && route.path.endsWith('/edit'))
const isCreate = computed(() => !noteId)
const modeText = computed(() => isCreate.value ? '新建笔记' : isEdit.value ? '编辑笔记' : '笔记详情')

const title = ref('')
const content = ref('')
const tags = ref('')
const categoryId = ref<number | undefined>()
const categoryName = ref('')
const updateTime = ref('')
const categories = ref<NoteCategory[]>([])
const saving = ref(false)

onMounted(async () => {
  if (!isView.value) {
    try { categories.value = await listCategories() } catch { /* ignore */ }
  }
  if (noteId) {
    try {
      const note = await getNote(Number(noteId))
      title.value = note.title
      content.value = note.content || ''
      tags.value = note.tags || ''
      categoryId.value = note.categoryId
      categoryName.value = note.categoryName || ''
      updateTime.value = note.updatedTime ? note.updatedTime.replace('T', ' ').substring(0, 16) : ''
    } catch { ElMessage.error('笔记不存在'); router.replace('/notes') }
  }
})

async function handleSave() {
  saving.value = true
  try {
    const data = {
      title: title.value.trim(),
      content: content.value.trim(),
      tags: tags.value.trim() || undefined,
      categoryId: categoryId.value
    }
    if (isEdit.value) {
      await updateNote(Number(noteId), data)
      ElMessage.success('笔记已更新')
    } else {
      await createNote(data as any)
      ElMessage.success('笔记已创建')
    }
    router.push('/notes')
  } catch { ElMessage.error('保存失败') }
  finally { saving.value = false }
}
</script>

<style scoped>
.page-header { display: flex; align-items: center; gap: 16px; margin-bottom: 20px; }
.page-title { margin: 0; font-size: 20px; }
.editor-container { background: #fff; border-radius: 10px; padding: 24px; }
.title-input { margin-bottom: 16px; }
.title-input :deep(.el-input__inner) { font-size: 18px; font-weight: 600; }
.meta-row { display: flex; gap: 12px; margin-bottom: 16px; align-items: center; }
.tags-text { color: #909399; font-size: 13px; }
.meta-time { color: #c0c4cc; font-size: 12px; margin-left: auto; }
.view-body { min-height: 400px; padding: 16px 0; }
.editor-split { display: flex; gap: 16px; min-height: 500px; margin-bottom: 20px; }
.editor-pane, .preview-pane { flex: 1; border: 1px solid #e4e7ed; border-radius: 8px; overflow: hidden; display: flex; flex-direction: column; }
.pane-label { background: #f5f7fa; padding: 6px 12px; font-size: 12px; color: #909399; border-bottom: 1px solid #e4e7ed; }
.content-textarea { flex: 1; }
.content-textarea :deep(.el-textarea__inner) { border: none; border-radius: 0; height: 100% !important; resize: none; font-family: 'Consolas', 'Courier New', monospace; font-size: 14px; line-height: 1.7; }
.preview-body { flex: 1; padding: 16px; overflow-y: auto; }
.preview-empty { flex: 1; display: flex; align-items: center; justify-content: center; color: #c0c4cc; font-size: 14px; }
.editor-actions { display: flex; justify-content: flex-end; gap: 12px; }

@media (max-width: 768px) {
  .editor-split { flex-direction: column; }
  .meta-row { flex-direction: column; align-items: stretch; }
}
</style>
