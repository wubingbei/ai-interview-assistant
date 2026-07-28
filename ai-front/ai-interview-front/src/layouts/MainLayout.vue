<template>
  <el-container class="main-layout">
    <!-- 左侧导航 -->
    <el-aside :width="isCollapse ? '64px' : '220px'" class="aside">
      <div class="logo" @click="$router.push('/home')">
        <span class="logo-mark">AI</span>
        <span v-if="!isCollapse" class="logo-text">AI面试助手</span>
      </div>
      <el-menu
        :default-active="activeMenu"
        :collapse="isCollapse"
        :collapse-transition="false"
        router
        background-color="#ffffff"
        text-color="#4a4a5a"
        active-text-color="#1e80ff"
      >
        <el-menu-item index="/home"><el-icon><HomeFilled /></el-icon><span>首页</span></el-menu-item>
        <el-menu-item index="/resume"><el-icon><Document /></el-icon><span>简历库</span></el-menu-item>
        <el-menu-item index="/notes"><el-icon><Notebook /></el-icon><span>知识库</span></el-menu-item>
        <el-menu-item index="/interview"><el-icon><ChatLineSquare /></el-icon><span>模拟面试</span></el-menu-item>
        <el-menu-item index="/questions"><el-icon><Collection /></el-icon><span>AI题库</span></el-menu-item>
      </el-menu>
    </el-aside>

    <!-- 右侧主体 -->
    <el-container>
      <el-header class="header">
        <div class="header-left">
          <span class="hamburger-btn" @click="mobileMenuVisible = true">
            <span class="hbar"></span><span class="hbar"></span><span class="hbar"></span>
          </span>
          <el-icon class="collapse-btn desktop-only" @click="isCollapse = !isCollapse" :size="20">
            <Fold v-if="!isCollapse" /><Expand v-else />
          </el-icon>
          <el-breadcrumb separator="/">
            <el-breadcrumb-item :to="{ path: '/home' }">首页</el-breadcrumb-item>
            <el-breadcrumb-item v-if="currentTitle">{{ currentTitle }}</el-breadcrumb-item>
          </el-breadcrumb>
        </div>
        <div class="header-right">
          <el-dropdown trigger="click">
            <span class="user-info">
              <el-avatar :size="32" icon="UserFilled" />
              <span class="nickname">{{ user.nickname || user.email || '用户' }}</span>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>{{ user.email }}</el-dropdown-item>
                <el-dropdown-item @click="showProfileDialog">
                  <el-icon><User /></el-icon> 个人信息
                </el-dropdown-item>
                <el-dropdown-item divided @click="handleLogout">
                  <el-icon><SwitchButton /></el-icon> 退出登录
                </el-dropdown-item>
                <el-dropdown-item divided @click="showDeleteAccountDialog" style="color: #f56c6c">
                  <el-icon><Delete /></el-icon> 注销账户
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>

      <el-main class="main-content">
        <router-view />
      </el-main>
    </el-container>

    <!-- 个人信息弹窗 -->
    <el-dialog v-model="profileVisible" title="个人信息" width="480px" destroy-on-close>
      <el-tabs v-model="profileTab">
        <!-- 基本资料 -->
        <el-tab-pane label="基本资料" name="info">
          <el-form v-if="profile" label-position="top">
            <el-form-item label="邮箱">
              <el-input :model-value="profile.email" disabled />
            </el-form-item>
            <el-form-item label="昵称">
              <el-input v-model="nicknameForm" placeholder="请输入新昵称" maxlength="32" show-word-limit />
            </el-form-item>
            <el-form-item label="注册时间" v-if="profile.createdTime">
              <el-input :model-value="formatTime(profile.createdTime)" disabled />
            </el-form-item>
            <el-form-item label="最后登录" v-if="profile.lastLoginTime">
              <el-input :model-value="formatTime(profile.lastLoginTime)" disabled />
            </el-form-item>
            <el-button type="primary" :loading="savingNickname" @click="handleSaveNickname">保存昵称</el-button>
          </el-form>
          <el-skeleton v-else :rows="4" animated />
        </el-tab-pane>

        <!-- 修改密码 -->
        <el-tab-pane label="修改密码" name="password">
          <el-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" label-position="top">
            <el-form-item label="旧密码" prop="oldPassword">
              <el-input v-model="pwdForm.oldPassword" type="password" show-password placeholder="请输入旧密码" />
            </el-form-item>
            <el-form-item label="新密码" prop="newPassword">
              <el-input v-model="pwdForm.newPassword" type="password" show-password placeholder="至少6位" />
            </el-form-item>
            <el-form-item label="确认新密码" prop="confirmPassword">
              <el-input v-model="pwdForm.confirmPassword" type="password" show-password placeholder="再次输入新密码" />
            </el-form-item>
            <el-button type="primary" :loading="changingPwd" @click="handleChangePassword">修改密码</el-button>
          </el-form>
        </el-tab-pane>
      </el-tabs>
    </el-dialog>

    <!-- 注销账户确认弹窗 -->
    <el-dialog v-model="deleteAccountVisible" title="注销账户" width="480px" :close-on-click-modal="false">
      <div style="text-align:center;padding:8px 0 16px">
        <el-icon :size="48" color="#f56c6c"><WarningFilled /></el-icon>
        <p style="font-size:15px;color:#303133;margin:12px 0">确定要<strong style="color:#f56c6c">永久注销</strong>您的账户吗？</p>
        <p style="font-size:13px;color:#909399">
          此操作<strong style="color:#f56c6c">不可撤销</strong>，您的所有数据将被永久删除：<br />
          账户信息、简历知识库、面试记录、AI题库等
        </p>
      </div>
      <el-form label-position="top">
        <el-form-item label="请输入密码以确认注销">
          <el-input v-model="deletePwd" type="password" show-password placeholder="输入您的登录密码" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="deleteAccountVisible = false">取消</el-button>
        <el-button type="danger" :loading="deleting" :disabled="!deletePwd" @click="handleDeleteAccount">
          确认注销
        </el-button>
      </template>
    </el-dialog>
  </el-container>

  <!-- 移动端：Drawer 侧滑菜单 -->
  <el-drawer v-model="mobileMenuVisible" direction="ltr" size="200px" :with-header="false" class="mobile-drawer">
    <div class="drawer-logo" @click="mobileMenuVisible = false; $router.push('/home')">
      <span class="logo-mark">AI</span> AI面试助手
    </div>
    <el-menu :default-active="activeMenu" router background-color="#fff" text-color="#4a4a5a" active-text-color="#1e80ff" class="drawer-menu" @select="mobileMenuVisible = false">
      <el-menu-item index="/home"><el-icon><HomeFilled /></el-icon><span>首页</span></el-menu-item>
      <el-menu-item index="/resume"><el-icon><Document /></el-icon><span>简历库</span></el-menu-item>
      <el-menu-item index="/notes"><el-icon><Notebook /></el-icon><span>知识库</span></el-menu-item>
      <el-menu-item index="/interview"><el-icon><ChatLineSquare /></el-icon><span>模拟面试</span></el-menu-item>
      <el-menu-item index="/questions"><el-icon><Collection /></el-icon><span>AI题库</span></el-menu-item>
    </el-menu>
  </el-drawer>
</template>

<script setup lang="ts">
import { ref, computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import {
  HomeFilled, Document, Notebook, ChatLineSquare, Collection,
  Fold, Expand, ArrowDown, SwitchButton, User, Delete, WarningFilled
} from '@element-plus/icons-vue'
import { getProfile, updateProfile, changePassword, deleteAccount } from '@/api/user'
import type { UserProfileVO } from '@/api/types'

const route = useRoute()
const router = useRouter()
const user = useUserStore()

const isCollapse = ref(false)
const mobileMenuVisible = ref(false)
const activeMenu = computed(() => {
  const path = route.path
  if (path.startsWith('/interview')) return '/interview'
  if (path.startsWith('/notes')) return '/notes'
  return path
})
const currentTitle = computed(() => route.meta?.title as string || '')

// ========== 个人信息弹窗 ==========
const profileVisible = ref(false)
const profileTab = ref('info')
const profile = ref<UserProfileVO | null>(null)
const nicknameForm = ref('')
const savingNickname = ref(false)

async function showProfileDialog() {
  profileVisible.value = true
  profileTab.value = 'info'
  try {
    profile.value = await getProfile()
    nicknameForm.value = profile.value.nickname
  } catch { /* 错误已在拦截器处理 */ }
}

async function handleSaveNickname() {
  if (!nicknameForm.value.trim()) { ElMessage.warning('昵称不能为空'); return }
  savingNickname.value = true
  try {
    const res = await updateProfile(nicknameForm.value.trim())
    // 更新 store 中的昵称
    user.nickname = res.nickname
    localStorage.setItem('nickname', res.nickname)
    if (profile.value) profile.value.nickname = res.nickname
    ElMessage.success('昵称已更新')
  } finally { savingNickname.value = false }
}

// ========== 修改密码 ==========
const pwdFormRef = ref<FormInstance>()
const changingPwd = ref(false)
const pwdForm = ref({ oldPassword: '', newPassword: '', confirmPassword: '' })

const validateConfirm = (_rule: any, value: string, cb: Function) => {
  if (value !== pwdForm.value.newPassword) cb(new Error('两次密码不一致'))
  else cb()
}
const pwdRules: FormRules = {
  oldPassword: [{ required: true, message: '请输入旧密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    { min: 6, message: '至少6位', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请确认新密码', trigger: 'blur' },
    { validator: validateConfirm, trigger: 'blur' }
  ]
}

async function handleChangePassword() {
  const valid = await pwdFormRef.value?.validate().catch(() => false)
  if (!valid) return
  changingPwd.value = true
  try {
    await changePassword(pwdForm.value.oldPassword, pwdForm.value.newPassword)
    ElMessage.success('密码已修改，请重新登录')
    pwdForm.value = { oldPassword: '', newPassword: '', confirmPassword: '' }
    profileVisible.value = false
    user.logout()
    router.push('/login')
  } finally { changingPwd.value = false }
}

// ========== 注销账户 ==========
const deleteAccountVisible = ref(false)
const deletePwd = ref('')
const deleting = ref(false)

function showDeleteAccountDialog() {
  deletePwd.value = ''
  deleteAccountVisible.value = true
}

async function handleDeleteAccount() {
  if (!deletePwd.value) { ElMessage.warning('请输入密码'); return }
  try {
    await ElMessageBox.confirm(
      '此操作将永久删除您的账户及所有关联数据（简历、面试记录、题库等），不可恢复。确定继续吗？',
      '最后确认',
      { type: 'error', confirmButtonText: '我确定，永久注销', cancelButtonText: '取消', confirmButtonClass: 'el-button--danger' as any }
    )
  } catch { return }

  deleting.value = true
  try {
    await deleteAccount(deletePwd.value)
    ElMessage.success('账户已注销')
    deleteAccountVisible.value = false
    user.logout()
    router.push('/login')
  } catch { /* 错误已在拦截器处理 */ }
  finally { deleting.value = false }
}

function formatTime(t: string) {
  return t ? t.replace('T', ' ').substring(0, 19) : ''
}

// ========== 退出登录 ==========
async function handleLogout() {
  await ElMessageBox.confirm('确定要退出登录吗？', '提示', {
    type: 'warning', confirmButtonText: '确定', cancelButtonText: '取消'
  })
  user.logout()
  router.push('/login')
}
</script>

<style scoped>
.main-layout { height: 100vh; }
.aside { background: #fff; overflow-y: auto; overflow-x: hidden; transition: width 0.3s; border-right: 1px solid var(--border, #e5e7eb); }
.aside .el-menu { border-right: none; }
.logo { height: 60px; display: flex; align-items: center; justify-content: center; gap: 8px; color: var(--text, #1a1a2e); font-size: 16px; font-weight: 700; cursor: pointer; border-bottom: 1px solid #f2f3f5; letter-spacing: 0.03em; }
.logo-mark { display: inline-flex; align-items: center; justify-content: center; width: 28px; height: 28px; background: var(--primary, #1e80ff); color: #fff; border-radius: 6px; font-size: 13px; font-weight: 700; letter-spacing: -0.5px; flex-shrink: 0; }
.header { display: flex; justify-content: space-between; align-items: center; background: #fff; border-bottom: 1px solid #e5e7eb; padding: 0 20px; height: 60px; box-shadow: 0 1px 3px rgba(0,0,0,0.04); }
.header-left { display: flex; align-items: center; gap: 16px; }
.collapse-btn { cursor: pointer; color: #86909c; }
.collapse-btn:hover { color: var(--primary, #1e80ff); }
.header-right { display: flex; align-items: center; }
.user-info { display: flex; align-items: center; gap: 8px; cursor: pointer; color: #4a4a5a; }
.user-info:hover { color: var(--primary, #1e80ff); }
.nickname { max-width: 120px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.main-content { background: #f7f8fa; overflow-y: auto; height: calc(100vh - 60px); }

/* 汉堡菜单按钮（仅移动端显示） */
.hamburger-btn {
  display: none;
  flex-direction: column;
  justify-content: center;
  gap: 4px;
  cursor: pointer;
  padding: 8px 6px;
  border-radius: 4px;
  width: 32px;
  height: 32px;
}
.hamburger-btn:hover { background: #f2f3f5; }
.hbar {
  display: block;
  height: 2px;
  background: #4a4a5a;
  border-radius: 1px;
}
.hamburger-btn:hover .hbar { background: var(--primary, #1e80ff); }

/* 移动端 Drawer */
.mobile-drawer :deep(.el-drawer__body) { padding: 0; background: #fff; }
.drawer-logo {
  height: 52px;
  display: flex;
  align-items: center;
  padding: 0 20px;
  color: #1a1a2e;
  font-size: 16px;
  font-weight: 600;
  border-bottom: 1px solid #f2f3f5;
  cursor: pointer;
  gap: 8px;
}
.drawer-menu { border-right: none !important; }
.drawer-menu :deep(.el-menu-item) {
  height: 44px; line-height: 44px; font-size: 14px;
  border-bottom: 1px solid #f2f3f5; margin: 0; padding: 0 20px !important;
}
.drawer-menu :deep(.el-menu-item:last-child) { border-bottom: none; }
.drawer-menu :deep(.el-menu-item:hover) { background-color: #f7f8fa !important; }
.drawer-menu :deep(.el-menu-item.is-active) { color: #1e80ff !important; background-color: #e8f3ff !important; }

@media (max-width: 768px) {
  .aside { display: none; }
  .desktop-only { display: none; }
  .hamburger-btn { display: inline-flex; }
  .header { padding: 0 12px; height: 52px; }
  .header-left { gap: 8px; }
  .main-content { height: calc(100vh - 52px); padding-bottom: env(safe-area-inset-bottom, 0px); }
  .nickname { max-width: 80px; font-size: 13px; }
}
</style>
