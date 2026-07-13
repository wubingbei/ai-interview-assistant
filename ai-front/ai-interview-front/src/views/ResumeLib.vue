<template>
  <div class="page-container">
    <div class="page-header">
      <h2 class="page-title">简历知识库</h2>
      <div class="header-actions">
        <el-button type="primary" :icon="Upload" @click="uploadDialogVisible = true">上传简历</el-button>
        <el-button :icon="Edit" @click="textDialogVisible = true">粘贴文本</el-button>
      </div>
    </div>

    <el-card>
      <el-table :data="documents" v-loading="loading" empty-text="暂无简历，请上传" class="desktop-table">
        <el-table-column prop="title" label="标题" min-width="140" show-overflow-tooltip />
        <el-table-column prop="fileName" label="文件名" min-width="160" show-overflow-tooltip />
        <el-table-column label="类型" width="70">
          <template #default="{ row }"><el-tag size="small">{{ row.fileType.toUpperCase() }}</el-tag></template>
        </el-table-column>
        <el-table-column label="大小" width="85">
          <template #default="{ row }">{{ formatSize(row.fileSize) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="statusMap[row.status]?.type || 'info'" size="small">{{ statusMap[row.status]?.text || '未知' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="chunkCount" label="切片数" width="70" />
        <el-table-column prop="createdTime" label="上传时间" width="150">
          <template #default="{ row }">{{ formatTime(row.createdTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="200">
          <template #default="{ row }">
            <el-button v-if="row.status === 3" type="warning" size="small" :icon="Refresh" link @click="handleRetry(row.id)">重试</el-button>
            <el-button v-if="row.status === 2" type="primary" size="small" link @click="handleAnalyzeResume(row.id)">解析</el-button>
            <el-button type="danger" size="small" link @click="handleDelete(row.id)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 移动端：文档卡片列表 -->
      <div class="mobile-card-list" v-if="documents.length > 0">
        <div v-for="doc in documents" :key="doc.id" class="mobile-card-item">
          <div class="mc-row"><span class="mc-label">标题</span><span class="mc-value">{{ doc.title }}</span></div>
          <div class="mc-row"><span class="mc-label">文件</span><span class="mc-value">{{ doc.fileName }}</span></div>
          <div class="mc-row">
            <span class="mc-label">信息</span>
            <span class="mc-value">
              <el-tag size="small">{{ doc.fileType.toUpperCase() }}</el-tag>
              {{ formatSize(doc.fileSize) }}
              <el-tag :type="statusMap[doc.status]?.type || 'info'" size="small" style="margin-left:4px">{{ statusMap[doc.status]?.text || '未知' }}</el-tag>
            </span>
          </div>
          <div class="mc-row"><span class="mc-label">切片</span><span class="mc-value">{{ doc.chunkCount }}</span></div>
          <div class="mc-row"><span class="mc-label">时间</span><span class="mc-value">{{ formatTime(doc.createdTime) }}</span></div>
          <div class="mc-actions">
            <el-button v-if="doc.status === 3" type="warning" size="small" @click="handleRetry(doc.id)">重试</el-button>
            <el-button v-if="doc.status === 2" type="primary" size="small" @click="handleAnalyzeResume(doc.id)">解析</el-button>
            <el-button type="danger" size="small" @click="handleDelete(doc.id)">删除</el-button>
          </div>
        </div>
      </div>
      <div v-if="documents.length === 0 && !loading" class="mobile-empty">暂无简历，请上传</div>
      <el-pagination
        v-if="total > 0" v-model:current-page="page" :page-size="size" :total="total"
        layout="total, prev, pager, next" style="margin-top: 16px; justify-content: flex-end" @change="loadData"
      />
    </el-card>

    <!-- 上传弹窗 -->
    <el-dialog v-model="uploadDialogVisible" title="上传简历" width="500px" destroy-on-close>
      <el-form label-position="top">
        <el-form-item label="简历标题">
          <el-input v-model="uploadTitle" placeholder="请输入简历标题（选填）" />
        </el-form-item>
        <el-form-item label="选择文件" required>
          <el-upload :auto-upload="false" :limit="1" :on-change="handleFileChange"
            :on-exceed="() => ElMessage.warning('一次只能上传一个文件')"
            accept=".pdf,.md,.txt,.docx,.doc" drag>
            <el-icon :size="40"><UploadFilled /></el-icon>
            <div class="upload-text">
              <p>将文件拖到此处，或 <em>点击选择</em></p>
              <p style="font-size:12px;color:#c0c4cc">支持 PDF / Markdown / TXT / DOCX</p>
            </div>
          </el-upload>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="uploadDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="uploading" @click="handleUpload">确认上传</el-button>
      </template>
    </el-dialog>

    <!-- 粘贴文本弹窗 -->
    <el-dialog v-model="textDialogVisible" title="粘贴文本简历" width="600px" destroy-on-close>
      <el-form label-position="top">
        <el-form-item label="简历标题" required><el-input v-model="textTitle" placeholder="例如：张三-前端工程师简历" /></el-form-item>
        <el-form-item label="简历内容" required>
          <el-input v-model="textContent" type="textarea" :rows="10" placeholder="请粘贴简历文本内容" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="textDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="textSaving" @click="handleSaveText">确认保存</el-button>
      </template>
    </el-dialog>

    <!-- 解析简历结果弹窗 -->
    <el-dialog v-model="resumeResultVisible" title="AI 简历解析结果" width="600px">
      <div v-if="resumeResult" class="resume-result">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="姓名">{{ resumeResult.name || '-' }}</el-descriptions-item>
          <el-descriptions-item label="邮箱">{{ resumeResult.email || '-' }}</el-descriptions-item>
          <el-descriptions-item label="电话">{{ resumeResult.phone || '-' }}</el-descriptions-item>
          <el-descriptions-item label="学历">{{ resumeResult.education || '-' }}</el-descriptions-item>
        </el-descriptions>
        <div v-if="resumeResult.skills.length" style="margin-top:12px"><h5>技能</h5><el-space wrap><el-tag v-for="s in resumeResult.skills" :key="s" type="success" size="small">{{ s }}</el-tag></el-space></div>
        <div v-if="resumeResult.experiences.length" style="margin-top:12px"><h5>工作经历</h5>
          <div v-for="(e, i) in resumeResult.experiences" :key="i" class="exp-item">
            <strong>{{ e.company }}</strong> · {{ e.position }} · {{ e.duration }}
            <p style="color:#909399;font-size:13px">{{ e.description }}</p>
          </div>
        </div>
        <div v-if="resumeResult.projects.length" style="margin-top:12px"><h5>项目经历</h5>
          <div v-for="(p, i) in resumeResult.projects" :key="i" class="exp-item">
            <strong>{{ p.name }}</strong> · {{ p.role }}
            <p style="color:#909399;font-size:13px">{{ p.description }}</p>
          </div>
        </div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted, onUnmounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Upload, Edit, UploadFilled, Refresh } from '@element-plus/icons-vue'
import * as docApi from '@/api/document'
import type { DocumentVO, AnalyzeResumeVO } from '@/api/types'

const documents = ref<DocumentVO[]>([])
const loading = ref(false)
const page = ref(1)
const size = ref(10)
const total = ref(0)

const statusMap: Record<number, { text: string; type: string }> = {
  1: { text: '处理中', type: 'warning' },
  2: { text: '完成', type: 'success' },
  3: { text: '失败', type: 'danger' }
}

function formatSize(bytes: number) {
  if (!bytes) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB']
  let i = 0, sz = bytes
  while (sz >= 1024 && i < units.length) { sz /= 1024; i++ }
  return `${sz.toFixed(1)} ${units[i]}`
}
function formatTime(t: string) { return t ? t.replace('T', ' ').substring(0, 19) : '' }

// 异步处理状态轮询：RabbitMQ 后台处理文档，前端定时刷新状态
let pollTimer: ReturnType<typeof setInterval> | null = null
const POLL_INTERVAL = 3000 // 3 秒轮询一次

function startPolling() {
  if (pollTimer) return
  pollTimer = setInterval(async () => {
    const hasProcessing = documents.value.some(d => d.status === 1)
    if (!hasProcessing) { stopPolling(); return }
    try {
      const res = await docApi.listDocuments(page.value, size.value)
      documents.value = res.records
      total.value = res.total
    } catch { /* 轮询失败不弹错误 */ }
  }, POLL_INTERVAL)
}

function stopPolling() {
  if (pollTimer) { clearInterval(pollTimer); pollTimer = null }
}

async function loadData() {
  loading.value = true
  try {
    const res = await docApi.listDocuments(page.value, size.value)
    documents.value = res.records
    total.value = res.total
    // 如果有处理中的文档，启动轮询
    if (documents.value.some(d => d.status === 1)) startPolling()
  } finally { loading.value = false }
}

// 上传
const uploadDialogVisible = ref(false)
const uploadTitle = ref('')
const uploading = ref(false)
const pendingFile = ref<File | null>(null)

function handleFileChange(file: any) { pendingFile.value = file.raw }
async function handleUpload() {
  if (!pendingFile.value) { ElMessage.warning('请选择文件'); return }
  uploading.value = true
  try {
    await docApi.uploadDocument(pendingFile.value, uploadTitle.value || undefined)
    ElMessage.success('上传成功，正在后台处理中...')
    uploadDialogVisible.value = false
    uploadTitle.value = ''
    pendingFile.value = null
    loadData()
    startPolling() // 启动轮询等待异步处理完成
  } finally { uploading.value = false }
}

// 粘贴文本
const textDialogVisible = ref(false)
const textTitle = ref('')
const textContent = ref('')
const textSaving = ref(false)

async function handleSaveText() {
  if (!textTitle.value.trim()) { ElMessage.warning('请输入标题'); return }
  if (!textContent.value.trim()) { ElMessage.warning('请输入简历内容'); return }
  textSaving.value = true
  try {
    await docApi.createTextDocument(textTitle.value, textContent.value)
    ElMessage.success('保存成功，正在后台处理中...')
    textDialogVisible.value = false
    textTitle.value = ''; textContent.value = ''
    loadData()
    startPolling() // 启动轮询等待异步处理完成
  } finally { textSaving.value = false }
}

// AI解析简历
const resumeResultVisible = ref(false)
const resumeResult = ref<AnalyzeResumeVO | null>(null)

async function handleAnalyzeResume(documentId: number) {
  loading.value = true
  try {
    resumeResult.value = await docApi.analyzeResume(documentId)
    resumeResultVisible.value = true
  } finally { loading.value = false }
}

// 重试失败的文档
async function handleRetry(id: number) {
  loading.value = true
  try {
    await docApi.retryDocument(id)
    ElMessage.success('已重新提交处理，请等待...')
    loadData()
    startPolling()
  } finally { loading.value = false }
}

// 删除
async function handleDelete(id: number) {
  await ElMessageBox.confirm('确定删除该简历？', '提示', { type: 'warning' })
  await docApi.deleteDocument(id)
  ElMessage.success('已删除')
  loadData()
}

onMounted(loadData)
onUnmounted(stopPolling)
</script>

<style scoped>
.header-actions { display: flex; gap: 8px; }
.upload-text p { margin: 4px 0; font-size: 14px; color: #606266; }
.upload-text em { color: #409eff; font-style: normal; }
.resume-result { margin-top: 16px; padding: 16px; background: #f5f7fa; border-radius: 8px; }
.resume-result h5 { font-size: 14px; margin: 12px 0 6px; color: #303133; }
.exp-item { padding: 8px 0; border-bottom: 1px solid #e4e7ed; }
.exp-item:last-child { border-bottom: none; }
</style>
