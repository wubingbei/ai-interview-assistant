<template>
  <div class="page-container">
    <h2 class="page-title">创建面试</h2>
    <el-card class="create-card">
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" style="max-width: 700px">
        <el-form-item label="岗位名称" prop="jdTitle">
          <el-input v-model="form.jdTitle" placeholder="例如：Java高级开发工程师" />
        </el-form-item>
        <el-form-item label="岗位JD" prop="jdContent">
          <el-input v-model="form.jdContent" type="textarea" :rows="6" placeholder="请粘贴岗位JD详细描述" />
          <el-button type="primary" link style="margin-top: 8px" @click="jdAnalyzeVisible = true">使用AI解析JD</el-button>
        </el-form-item>
        <el-form-item label="选择简历" prop="documentId">
          <el-select v-model="form.documentId" placeholder="请选择一份已处理的简历" style="width: 100%">
            <el-option v-for="doc in docs" :key="doc.id" :label="`${doc.title} (${doc.fileType.toUpperCase()})`" :value="doc.id" />
          </el-select>
          <div v-if="docs.length === 0" style="color:#909399;font-size:13px;margin-top:4px">
            暂无可用简历，请先去<el-button type="primary" link @click="$router.push('/resume')">简历知识库</el-button>上传
          </div>
        </el-form-item>
        <el-form-item label="题目数量">
          <el-slider v-model="form.questionCount" :min="1" :max="10" :marks="marks" show-stops style="max-width: 400px" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" :loading="creating" @click="handleCreate">开始面试</el-button>
          <el-button @click="$router.back()">取消</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- AI解析JD弹窗 -->
    <el-dialog v-model="jdAnalyzeVisible" title="AI 解析JD" width="600px" destroy-on-close>
      <el-input v-model="jdText" type="textarea" :rows="6" placeholder="请粘贴岗位JD文本" />
      <div v-if="jdResult" style="margin-top:16px;padding:16px;background:#f5f7fa;border-radius:8px">
        <p><strong>识别岗位：</strong>{{ jdResult.jobTitle }}</p>
        <div v-if="jdResult.techRequirements.length"><strong>技术要求：</strong><el-space wrap style="margin-top:4px"><el-tag v-for="t in jdResult.techRequirements" :key="t" size="small">{{ t }}</el-tag></el-space></div>
      </div>
      <template #footer>
        <el-button @click="jdAnalyzeVisible = false">取消</el-button>
        <el-button type="primary" :loading="analyzing" @click="handleAnalyzeAndFill">解析并填充</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { analyzeJd, listDocuments } from '@/api/document'
import { createInterview } from '@/api/interview'
import type { DocumentVO, AnalyzeJdVO } from '@/api/types'

const router = useRouter()
const formRef = ref<FormInstance>()

const form = reactive({ jdTitle: '', jdContent: '', documentId: null as number | null, questionCount: 5 })
const creating = ref(false)

const rules: FormRules = {
  jdTitle: [{ required: true, message: '请输入岗位名称', trigger: 'blur' }],
  jdContent: [{ required: true, message: '请输入岗位JD', trigger: 'blur' }],
  documentId: [{ required: true, message: '请选择简历', trigger: 'change' }]
}
const marks = { 1: '1题', 3: '3题', 5: '5题', 7: '7题', 10: '10题' }

const docs = ref<DocumentVO[]>([])
onMounted(async () => {
  const res = await listDocuments(1, 50)
  docs.value = res.records.filter((d: DocumentVO) => d.status === 2)
})

const jdAnalyzeVisible = ref(false)
const jdText = ref('')
const analyzing = ref(false)
const jdResult = ref<AnalyzeJdVO | null>(null)

async function handleAnalyzeAndFill() {
  if (!jdText.value.trim()) { ElMessage.warning('请输入JD内容'); return }
  analyzing.value = true
  try {
    const result = await analyzeJd(jdText.value)
    jdResult.value = result
    if (result.jobTitle) form.jdTitle = result.jobTitle
    form.jdContent = jdText.value
    jdAnalyzeVisible.value = false
    ElMessage.success('已解析并填充JD')
  } finally { analyzing.value = false }
}

async function handleCreate() {
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  creating.value = true
  try {
    const res = await createInterview({
      userId: 0, jdTitle: form.jdTitle, jdContent: form.jdContent,
      documentId: form.documentId!, questionCount: form.questionCount
    })
    ElMessage.success('面试已创建')
    router.push(`/interview/${res.recordId}`)
  } finally { creating.value = false }
}
</script>

<style scoped>
.create-card { max-width: 750px; }

@media (max-width: 768px) {
  .create-card { max-width: 100%; }
  .create-card :deep(.el-slider) { max-width: 100% !important; }
  .create-card :deep(.el-form-item:last-child) .el-button { width: 100%; margin-bottom: 8px; margin-left: 0 !important; }
}
</style>
