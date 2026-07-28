<template>
  <div class="page-container">
    <h2 class="page-title">首页</h2>
    <p style="color: #909399; margin-bottom: 24px">欢迎使用 AI面试助手，开启你的智能模拟面试之旅</p>

    <div class="stat-cards">
      <el-card class="quick-card" shadow="hover" @click="$router.push('/resume')">
        <div class="card-inner">
          <el-icon :size="36" color="#1e80ff"><Document /></el-icon>
          <div class="card-text"><h3>简历库</h3><p>上传简历，AI智能解析</p></div>
        </div>
      </el-card>
      <el-card class="quick-card" shadow="hover" @click="$router.push('/notes')">
        <div class="card-inner">
          <el-icon :size="36" color="#1e80ff"><Notebook /></el-icon>
          <div class="card-text"><h3>知识库</h3><p>管理笔记，智能问答检索</p></div>
        </div>
      </el-card>
      <el-card class="quick-card" shadow="hover" @click="$router.push('/interview')">
        <div class="card-inner">
          <el-icon :size="36" color="#52c41a"><ChatLineSquare /></el-icon>
          <div class="card-text"><h3>模拟面试</h3><p>AI模拟面试，实时评分</p></div>
        </div>
      </el-card>
      <el-card class="quick-card" shadow="hover" @click="$router.push('/questions')">
        <div class="card-inner">
          <el-icon :size="36" color="#faad14"><Collection /></el-icon>
          <div class="card-text"><h3>AI题库</h3><p>批量生成针对性面试题</p></div>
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
      <el-table :data="interviews" v-loading="loading" empty-text="暂无面试记录" class="desktop-table">
        <el-table-column prop="jdTitle" label="岗位名称" min-width="220" show-overflow-tooltip />
        <el-table-column label="状态" min-width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 0 ? 'warning' : 'success'" size="small">
              {{ row.status === 0 ? '进行中' : '已结束' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="questionCount" label="题数" min-width="90" />
        <el-table-column prop="totalScore" label="总分" min-width="90" />
        <el-table-column prop="createdTime" label="创建时间" min-width="180">
          <template #default="{ row }">{{ formatTime(row.createdTime) }}</template>
        </el-table-column>
        <el-table-column label="操作" min-width="120">
          <template #default="{ row }">
            <el-button v-if="row.status === 0" type="primary" size="small" link @click="$router.push(`/interview/${row.id}`)">继续</el-button>
            <el-button v-else type="primary" size="small" link @click="$router.push(`/interview/${row.id}/review`)">查看</el-button>
          </template>
        </el-table-column>
      </el-table>

      <!-- 移动端：面试卡片列表 -->
      <div class="interview-mobile-list" v-if="interviews.length > 0">
        <div v-for="item in interviews" :key="item.id" class="interview-mobile-item"
          @click="$router.push(item.status === 0 ? `/interview/${item.id}` : `/interview/${item.id}/review`)">
          <div class="im-left">
            <div class="im-title">{{ item.jdTitle }}</div>
            <div class="im-meta">
              <span><el-tag :type="item.status === 0 ? 'warning' : 'success'" size="small">{{ item.status === 0 ? '进行中' : '已结束' }}</el-tag></span>
              <span>{{ item.questionCount }}题</span>
              <span>{{ formatTime(item.createdTime) }}</span>
            </div>
          </div>
          <div class="im-score" :style="{ color: item.totalScore >= 80 ? '#67c23a' : item.totalScore >= 60 ? '#e6a23c' : '#f56c6c' }">{{ item.totalScore }}</div>
        </div>
      </div>
      <div v-else-if="!loading" class="interview-mobile-list" style="text-align:center;color:#909399;padding:20px">暂无面试记录</div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue'
import { Document, Notebook, ChatLineSquare, Collection } from '@element-plus/icons-vue'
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

/* 移动端：表格隐藏，用卡片列表替代 */
@media (max-width: 768px) {
  .quick-card:hover { transform: none; }
  .card-inner { gap: 12px; }
  .card-text h3 { font-size: 15px; }
  .card-text p { font-size: 12px; }
  .section-card { margin-top: 14px; }

  /* 最近面试 → 卡片列表 */
  .interview-mobile-list { display: flex; flex-direction: column; gap: 10px; }
  .interview-mobile-item {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 12px;
    background: #fafafa;
    border-radius: 8px;
    border-left: 3px solid #1e80ff;
  }
  .im-left { flex: 1; min-width: 0; }
  .im-title { font-size: 14px; font-weight: 600; color: #303133; margin-bottom: 4px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
  .im-meta { font-size: 12px; color: #909399; display: flex; gap: 10px; }
  .im-score { font-size: 20px; font-weight: 700; color: #1e80ff; flex-shrink: 0; margin-left: 8px; }
}
</style>
