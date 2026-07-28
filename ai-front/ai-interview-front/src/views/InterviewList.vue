<template>
  <div class="page-container">
    <div class="page-header">
      <h2 class="page-title">模拟面试</h2>
      <el-button type="primary" :icon="Plus" @click="$router.push('/interview/create')">创建面试</el-button>
    </div>
    <el-card>
      <el-table :data="interviews" v-loading="loading" empty-text="暂无面试记录" class="desktop-table">
        <el-table-column prop="jdTitle" label="岗位名称" min-width="240" show-overflow-tooltip />
        <el-table-column label="状态" min-width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'warning' : 'success'" size="small">{{ row.status === 0 ? '进行中' : '已结束' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="questionCount" label="题数" min-width="90" />
        <el-table-column prop="totalScore" label="总分" min-width="90">
          <template #default="{ row }">
            <span :style="{ color: row.totalScore >= 80 ? '#67c23a' : row.totalScore >= 60 ? '#e6a23c' : '#f56c6c' }">{{ row.totalScore }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="createdTime" label="创建时间" min-width="180">
          <template #default="{ row }">{{ formatTime(row.createdTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" min-width="180">
          <template #default="{ row }">
            <el-button v-if="row.status === 0" type="primary" size="small" @click="$router.push(`/interview/${row.id}`)">继续</el-button>
            <el-button v-else type="primary" size="small" @click="$router.push(`/interview/${row.id}/review`)">查看</el-button>
            <el-button type="danger" size="small" plain @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 移动端：面试卡片列表 -->
      <div class="mobile-card-list" v-if="interviews.length > 0">
        <div v-for="item in interviews" :key="item.id" class="mobile-card-item"
          @click="$router.push(item.status === 0 ? `/interview/${item.id}` : `/interview/${item.id}/review`)">
          <div class="mc-row">
            <span class="mc-label">岗位</span>
            <span class="mc-value" style="font-weight:600">{{ item.jdTitle }}</span>
          </div>
          <div class="mc-row">
            <span class="mc-label">信息</span>
            <span class="mc-value">
              <el-tag :type="item.status === 0 ? 'warning' : 'success'" size="small">{{ item.status === 0 ? '进行中' : '已结束' }}</el-tag>
              <span style="margin-left:8px">{{ item.questionCount }}题</span>
            </span>
          </div>
          <div class="mc-row">
            <span class="mc-label">总分</span>
            <span class="mc-value" :style="{ color: item.totalScore >= 80 ? '#67c23a' : item.totalScore >= 60 ? '#e6a23c' : '#f56c6c', fontSize:'18px',fontWeight:700 }">{{ item.totalScore }}</span>
          </div>
          <div class="mc-row"><span class="mc-label">时间</span><span class="mc-value">{{ formatTime(item.createdTime) }}</span></div>
          <div class="mc-actions">
            <el-button v-if="item.status === 0" type="primary" size="small" @click.stop="$router.push(`/interview/${item.id}`)">继续</el-button>
            <el-button v-else type="primary" size="small" @click.stop="$router.push(`/interview/${item.id}/review`)">查看</el-button>
            <el-button type="danger" size="small" plain @click.stop="handleDelete(item)">删除</el-button>
          </div>
        </div>
      </div>
      <div v-if="interviews.length === 0 && !loading" class="mobile-empty">暂无面试记录</div>
      <el-pagination v-if="total > 0" v-model:current-page="page" :page-size="size" :total="total"
        layout="total, prev, pager, next" style="margin-top: 16px; justify-content: flex-end" @change="loadData" />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Plus } from '@element-plus/icons-vue'
import { ElMessageBox } from 'element-plus'
import { listInterviews, deleteInterview } from '@/api/interview'
import type { InterviewListItemVO } from '@/api/types'

const interviews = ref<InterviewListItemVO[]>([])
const loading = ref(false)
const page = ref(1)
const size = ref(10)
const total = ref(0)

function formatTime(t: string) { return t ? t.replace('T', ' ').substring(0, 19) : '' }

async function loadData() {
  loading.value = true
  try {
    const res = await listInterviews(page.value, size.value)
    interviews.value = res.records
    total.value = res.total
  } finally { loading.value = false }
}

async function handleDelete(row: InterviewListItemVO) {
  try {
    await ElMessageBox.confirm(`确定删除面试「${row.jdTitle}」？删除后无法恢复。`, '确认删除', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    })
  } catch {
    return // 用户取消
  }
  try {
    await deleteInterview(row.id)
    await loadData()
  } catch { /* 错误已在拦截器处理 */ }
}

onMounted(loadData)
</script>
