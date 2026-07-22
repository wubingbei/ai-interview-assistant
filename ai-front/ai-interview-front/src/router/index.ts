import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login.vue'),
    meta: { title: '登录' }
  },
  {
    path: '/',
    component: () => import('@/layouts/MainLayout.vue'),
    children: [
      { path: '', redirect: '/home' },
      {
        path: 'home',
        name: 'Home',
        component: () => import('@/views/Home.vue'),
        meta: { title: '首页' }
      },
      {
        path: 'resume',
        name: 'ResumeLib',
        component: () => import('@/views/ResumeLib.vue'),
        meta: { title: '简历知识库' }
      },
      {
        path: 'interview',
        name: 'InterviewList',
        component: () => import('@/views/InterviewList.vue'),
        meta: { title: '模拟面试' }
      },
      {
        path: 'interview/create',
        name: 'InterviewCreate',
        component: () => import('@/views/InterviewCreate.vue'),
        meta: { title: '创建面试' }
      },
      {
        path: 'interview/:id',
        name: 'InterviewSession',
        component: () => import('@/views/InterviewSession.vue'),
        meta: { title: '面试中' }
      },
      {
        path: 'interview/:id/review',
        name: 'InterviewDetail',
        component: () => import('@/views/InterviewDetail.vue'),
        meta: { title: '面试回顾' }
      },
      {
        path: 'notes',
        name: 'NoteList',
        component: () => import('@/views/NoteList.vue'),
        meta: { title: '知识库' }
      },
      {
        path: 'notes/new',
        name: 'NoteCreate',
        component: () => import('@/views/NoteEditor.vue'),
        meta: { title: '新建笔记' }
      },
      {
        path: 'notes/:id',
        name: 'NoteDetail',
        component: () => import('@/views/NoteEditor.vue'),
        meta: { title: '笔记详情' }
      },
      {
        path: 'notes/:id/edit',
        name: 'NoteEdit',
        component: () => import('@/views/NoteEditor.vue'),
        meta: { title: '编辑笔记' }
      },
      {
        path: 'questions',
        name: 'QuestionBank',
        component: () => import('@/views/QuestionBank.vue'),
        meta: { title: 'AI题库' }
      }
    ]
  }
]

const router = createRouter({
  history: createWebHistory('/aiia/'),
  routes
})

// 路由守卫：未登录跳转登录页
router.beforeEach((to, _from, next) => {
  const token = localStorage.getItem('token')
  if (to.name !== 'Login' && !token) {
    next({ name: 'Login' })
  } else if (to.name === 'Login' && token) {
    next({ name: 'Home' })
  } else {
    next()
  }
})

// 设置页面标题
router.afterEach(to => {
  const title = to.meta?.title as string
  if (title) {
    document.title = `${title} - AI面试助手`
  }
})

export default router
