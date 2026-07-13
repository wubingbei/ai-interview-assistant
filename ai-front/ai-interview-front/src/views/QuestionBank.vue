<template>
  <div class="page-container">
    <div class="page-header">
      <h2 class="page-title">AI题库</h2>
      <el-button type="primary" :icon="MagicStick" @click="genDialogVisible = true">生成题目</el-button>
    </div>

    <el-card>
      <div class="filter-bar">
        <el-radio-group v-model="filterType" @change="loadData">
          <el-radio-button value="">全部</el-radio-button>
          <el-radio-button value="tech">技术能力</el-radio-button>
          <el-radio-button value="project">项目经验</el-radio-button>
          <el-radio-button value="behavior">行为素质</el-radio-button>
          <el-radio-button value="textbook">基础理论</el-radio-button>
        </el-radio-group>
      </div>

      <el-table :data="questions" v-loading="loading" empty-text="暂无题目，请先生成" class="desktop-table">
        <el-table-column label="类型" width="100">
          <template #default="{ row }"><el-tag :type="typeMap[row.questionType] || 'info'" size="small">{{ typeName[row.questionType] || row.questionType }}</el-tag></template>
        </el-table-column>
        <el-table-column label="难度" width="90">
          <template #default="{ row }">
            <el-rate :model-value="row.difficulty" :max="3" disabled show-score :colors="['#67c23a', '#e6a23c', '#f56c6c']" />
          </template>
        </el-table-column>
        <el-table-column prop="question" label="问题" min-width="300" show-overflow-tooltip />
        <el-table-column prop="jdTitle" label="来源岗位" width="150" show-overflow-tooltip />
        <el-table-column prop="createdTime" label="创建时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createdTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="240" fixed="right">
          <template #default="{ row }">
            <el-button type="primary" size="small" link @click="showDetail(row.id)">详情</el-button>
            <el-button type="success" size="small" link :loading="regeneratingId === row.id" @click="handleRegenerate(row.id)">重生成答案</el-button>
            <el-button type="danger" size="small" link @click="handleDelete(row.id)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 移动端：题目卡片列表 -->
      <div class="mobile-card-list" v-if="questions.length > 0">
        <div v-for="q in questions" :key="q.id" class="mobile-card-item" @click="showDetail(q.id)">
          <div class="mc-row">
            <span class="mc-label">类型</span>
            <span class="mc-value"><el-tag :type="typeMap[q.questionType] || 'info'" size="small">{{ typeName[q.questionType] || q.questionType }}</el-tag></span>
          </div>
          <div class="mc-row">
            <span class="mc-label">难度</span>
            <span class="mc-value">
              <el-rate :model-value="q.difficulty" :max="3" disabled show-score :colors="['#67c23a', '#e6a23c', '#f56c6c']" style="height:18px" />
            </span>
          </div>
          <div class="mc-row">
            <span class="mc-label">问题</span>
            <span class="mc-value text-ellipsis-2">{{ q.question }}</span>
          </div>
          <div class="mc-row"><span class="mc-label">来源</span><span class="mc-value">{{ q.jdTitle }}</span></div>
          <div class="mc-row"><span class="mc-label">时间</span><span class="mc-value">{{ formatTime(q.createdTime) }}</span></div>
          <div class="mc-actions">
            <el-button type="primary" size="small" @click.stop="showDetail(q.id)">详情</el-button>
            <el-button type="success" size="small" :loading="regeneratingId === q.id" @click.stop="handleRegenerate(q.id)">重生成</el-button>
            <el-button type="danger" size="small" @click.stop="handleDelete(q.id)">删除</el-button>
          </div>
        </div>
      </div>
      <div v-if="questions.length === 0 && !loading" class="mobile-empty">暂无题目，请先生成</div>

      <el-pagination v-if="total > 0" v-model:current-page="page" :page-size="size" :total="total"
        layout="total, prev, pager, next" style="margin-top: 16px; justify-content: flex-end" @change="loadData" />
    </el-card>

    <!-- 生成题目弹窗 -->
    <el-dialog v-model="genDialogVisible" title="AI 批量生成面试题" width="650px" destroy-on-close>
      <el-form ref="genFormRef" :model="genForm" :rules="genRules" label-position="top">
        <el-form-item label="选择简历" prop="documentId">
          <el-select v-model="genForm.documentId" placeholder="选择一份简历" style="width: 100%">
            <el-option v-for="d in docs" :key="d.id" :label="d.title" :value="d.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="岗位名称" prop="jdTitle"><el-input v-model="genForm.jdTitle" placeholder="岗位名称" /></el-form-item>
        <el-form-item label="岗位JD" prop="jdContent"><el-input v-model="genForm.jdContent" type="textarea" :rows="5" placeholder="粘贴JD内容" /></el-form-item>
        <el-row :gutter="20">
          <el-col :span="12"><el-form-item label="题目数量"><el-input-number v-model="genForm.questionCount" :min="1" :max="10" /></el-form-item></el-col>
          <el-col :span="12"><el-form-item label="题目类型"><el-checkbox-group v-model="genForm.types"><el-checkbox label="tech">技术</el-checkbox><el-checkbox label="project">项目</el-checkbox><el-checkbox label="behavior">行为</el-checkbox><el-checkbox label="textbook">基础理论</el-checkbox></el-checkbox-group></el-form-item></el-col>
        </el-row>
      </el-form>
      <template #footer>
        <el-button @click="genDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="generating" @click="handleGenerate">开始生成</el-button>
      </template>
    </el-dialog>

    <!-- 题目详情弹窗 -->
    <el-dialog v-model="detailVisible" title="题目详情" width="650px">
      <div v-if="detailData">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="类型"><el-tag :type="typeMap[detailData.questionType] || 'info'" size="small">{{ typeName[detailData.questionType] }}</el-tag></el-descriptions-item>
          <el-descriptions-item label="难度"><el-rate :model-value="detailData.difficulty" :max="3" disabled show-score /></el-descriptions-item>
          <el-descriptions-item label="来源岗位" :span="2">{{ detailData.jdTitle }}</el-descriptions-item>
        </el-descriptions>
        <div style="margin-top:16px"><h4>🔍 问题</h4><MarkdownRenderer :text="detailData.question" /></div>
        <div style="margin-top:16px"><h4>📝 标准答案</h4><MarkdownRenderer :text="detailData.standardAnswer" /></div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { MagicStick } from '@element-plus/icons-vue'
import type { FormInstance, FormRules } from 'element-plus'
import { listQuestions, generateQuestions, getQuestion, deleteQuestion, regenerateAnswer } from '@/api/questionBank'
import { listDocuments } from '@/api/document'
import type { QuestionVO, DocumentVO } from '@/api/types'
import MarkdownRenderer from '@/components/MarkdownRenderer.vue'

const questions = ref<QuestionVO[]>([])
const loading = ref(false)
const page = ref(1); const size = ref(20); const total = ref(0)
const filterType = ref('')

const typeMap: Record<string, string> = { tech: 'primary', project: 'success', behavior: 'warning', textbook: 'info' }
const typeName: Record<string, string> = { tech: '技术能力', project: '项目经验', behavior: '行为素质', textbook: '基础理论' }

function formatTime(t: string) { return t ? t.replace('T', ' ').substring(0, 19) : '' }

async function loadData() {
  loading.value = true
  try {
    const res = await listQuestions(page.value, size.value, filterType.value || undefined)
    questions.value = res.records; total.value = res.total
  } finally { loading.value = false }
}

const genDialogVisible = ref(false)
const genFormRef = ref<FormInstance>()
const generating = ref(false)
const docs = ref<DocumentVO[]>([])

const genForm = reactive({ documentId: null as number | null, jdTitle: '', jdContent: '', questionCount: 5, types: [] as string[] })
const genRules: FormRules = {
  documentId: [{ required: true, message: '请选择简历', trigger: 'change' }],
  jdTitle: [{ required: true, message: '请输入岗位名称', trigger: 'blur' }],
  jdContent: [{ required: true, message: '请输入JD内容', trigger: 'blur' }]
}

async function handleGenerate() {
  const valid = await genFormRef.value?.validate().catch(() => false)
  if (!valid) return
  generating.value = true
  try {
    const res = await generateQuestions({
      documentId: genForm.documentId!, jdTitle: genForm.jdTitle, jdContent: genForm.jdContent,
      questionCount: genForm.questionCount, types: genForm.types.length > 0 ? genForm.types : undefined
    })
    ElMessage.success(`成功生成 ${res.length} 道题目`)
    genDialogVisible.value = false; loadData()
  } finally { generating.value = false }
}

const detailVisible = ref(false)
const detailData = ref<QuestionVO | null>(null)

async function showDetail(id: number) { detailData.value = await getQuestion(id); detailVisible.value = true }

async function handleDelete(id: number) {
  await ElMessageBox.confirm('确定删除该题目？', '提示', { type: 'warning' })
  await deleteQuestion(id); ElMessage.success('已删除'); loadData()
}

const regeneratingId = ref<number | null>(null)
async function handleRegenerate(id: number) {
  regeneratingId.value = id
  try { await regenerateAnswer(id); ElMessage.success('答案已更新'); loadData() }
  finally { regeneratingId.value = null }
}

onMounted(async () => {
  loadData()
  const res = await listDocuments(1, 50)
  docs.value = res.records.filter((d: DocumentVO) => d.status === 2)
})
</script>

<style scoped>
.filter-bar { margin-bottom: 16px; }

/* 移动端适配 */
@media (max-width: 768px) {
  .filter-bar :deep(.el-radio-group) { display: flex; flex-wrap: wrap; }
  .filter-bar :deep(.el-radio-button) { font-size: 12px; }
  .filter-bar :deep(.el-radio-button__inner) { padding: 6px 10px; }

  /* 生成弹窗：el-row 堆叠 */
  :deep(.el-dialog) .el-row { display: block; }
  :deep(.el-dialog) .el-col { width: 100% !important; max-width: 100% !important; flex: none !important; margin-bottom: 12px; }
}
</style>
