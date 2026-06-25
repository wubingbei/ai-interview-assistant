<template>
  <div class="page-container">
    <h2 class="page-title">首页</h2>
    <p style="color: #909399; margin-bottom: 24px">欢迎使用 AI面试助手，开启你的智能模拟面试之旅 🚀</p>

    <div class="stat-cards">
      <el-card class="quick-card" shadow="hover" @click="$router.push('/resume')">
        <div class="card-inner">
          <el-icon :size="36" color="#409eff"><DocumentAdd /></el-icon>
          <div class="card-text"><h3>简历知识库</h3><p>上传简历，AI智能解析</p></div>
        </div>
      </el-card>
      <el-card class="quick-card" shadow="hover" @click="$router.push('/interview/create')">
        <div class="card-inner">
          <el-icon :size="36" color="#67c23a"><ChatLineSquare /></el-icon>
          <div class="card-text"><h3>开始面试</h3><p>AI模拟面试，实时评分</p></div>
        </div>
      </el-card>
      <el-card class="quick-card" shadow="hover" @click="$router.push('/questions')">
        <div class="card-inner">
          <el-icon :size="36" color="#e6a23c"><Collection /></el-icon>
          <div class="card-text"><h3>AI题库</h3><p>批量生成针对性面试题</p></div>
        </div>
      </el-card>
      <el-card class="quick-card" shadow="hover" @click="$router.push('/qa')">
        <div class="card-inner">
          <el-icon :size="36" color="#f56c6c"><Comment /></el-icon>
          <div class="card-text"><h3>智能问答</h3><p>基于知识库的RAG问答</p></div>
        </div>
      </el-card>
    </div>

    <el-card class="section-card">
      <template #header>
        <div class="card-header">
          <span>最近面试记录</span>
          <el-button type="primary" link @click="$router.push('/interview')">查看全部</el-button>
        </div>
      </template>
      <el-table :data="interviews" v-loading="loading" empty-text="暂无面试记录">
        <el-table-column prop="jdTitle" label="岗位名称" min-width="180" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'warning' : 'success'" size="small">
              {{ row.status === 0 ? '进行中' : '已结束' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="questionCount" label="题数" width="80" />
        <el-table-column prop="totalScore" label="总分" width="80" />
        <el-table-column prop="createdTime" label="创建时间" width="170">
          <template #default="{ row }">{{ formatTime(row.createdTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="160">
          <template #default="{ row }">
            <el-button v-if="row.status === 0" type="primary" size="small" link @click="$router.push(`/interview/${row.id}`)">继续</el-button>
            <el-button v-else type="primary" size="small" link @click="$router.push(`/interview/${row.id}/review`)">查看</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { DocumentAdd, ChatLineSquare, Collection, Comment } from '@element-plus/icons-vue'
import { listInterviews } from '@/api/interview'
import type { InterviewListItemVO } from '@/api/types'

const interviews = ref<InterviewListItemVO[]>([])
const loading = ref(false)

function formatTime(t: string) {
  return t ? t.replace('T', ' ').substring(0, 19) : ''
}

onMounted(async () => {
  loading.value = true
  try {
    const res = await listInterviews(1, 5)
    interviews.value = res.records
  } finally { loading.value = false }
})
</script>

<style scoped>
.quick-card { cursor: pointer; transition: transform 0.2s; }
.quick-card:hover { transform: translateY(-4px); }
.card-inner { display: flex; align-items: center; gap: 16px; }
.card-text h3 { font-size: 16px; margin-bottom: 4px; color: #303133; }
.card-text p { font-size: 13px; color: #909399; }
.section-card { margin-top: 20px; }
.card-header { display: flex; justify-content: space-between; align-items: center; }
</style>
