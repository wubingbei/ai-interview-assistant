<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-header">
        <h1>AI面试助手</h1>
        <p>智能模拟面试，助你轻松拿Offer</p>
      </div>

      <el-tabs v-model="activeTab" class="login-tabs">
        <!-- ===== 登录 ===== -->
        <el-tab-pane label="登录" name="login">
          <el-form
            ref="loginFormRef"
            :model="loginForm"
            :rules="loginRules"
            label-position="top"
            @keyup.enter="handleLogin"
          >
            <el-form-item label="邮箱" prop="email">
              <el-input v-model="loginForm.email" placeholder="请输入邮箱" :prefix-icon="Message" />
            </el-form-item>

            <el-form-item label="登录方式">
              <el-radio-group v-model="loginType">
                <el-radio value="password">密码登录</el-radio>
                <el-radio value="code">验证码登录</el-radio>
              </el-radio-group>
            </el-form-item>

            <el-form-item v-if="loginType === 'password'" label="密码" prop="password">
              <el-input
                v-model="loginForm.password"
                type="password"
                placeholder="请输入密码"
                :prefix-icon="Lock"
                show-password
              />
            </el-form-item>

            <el-form-item v-if="loginType === 'code'" label="验证码" prop="code">
              <div class="code-row">
                <el-input v-model="loginForm.code" placeholder="请输入验证码" :prefix-icon="Key" />
                <el-button
                  :disabled="codeCountdown > 0 || codeSending"
                  @click="handleSendCode"
                  style="width: 130px; margin-left: 12px"
                >
                  {{ codeCountdown > 0 ? `${codeCountdown}s后重发` : '发送验证码' }}
                </el-button>
              </div>
            </el-form-item>

            <el-button type="primary" :loading="loading" class="submit-btn" @click="handleLogin">
              登 录
            </el-button>
          </el-form>
        </el-tab-pane>

        <!-- ===== 注册 ===== -->
        <el-tab-pane label="注册" name="register">
          <el-form
            ref="registerFormRef"
            :model="registerForm"
            :rules="registerRules"
            label-position="top"
            @keyup.enter="handleRegister"
          >
            <el-form-item label="邮箱" prop="email">
              <el-input v-model="registerForm.email" placeholder="请输入邮箱" :prefix-icon="Message" />
            </el-form-item>
            <el-form-item label="昵称" prop="nickname">
              <el-input v-model="registerForm.nickname" placeholder="请输入昵称（选填）" :prefix-icon="User" />
            </el-form-item>
            <el-form-item label="密码" prop="password">
              <el-input
                v-model="registerForm.password"
                type="password"
                placeholder="请输入密码（至少6位）"
                :prefix-icon="Lock"
                show-password
              />
            </el-form-item>
            <el-form-item label="确认密码" prop="confirmPassword">
              <el-input
                v-model="registerForm.confirmPassword"
                type="password"
                placeholder="请再次输入密码"
                :prefix-icon="Lock"
                show-password
              />
            </el-form-item>
            <el-button type="primary" :loading="loading" class="submit-btn" @click="handleRegister">
              注 册
            </el-button>
          </el-form>
        </el-tab-pane>
      </el-tabs>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { ElMessage, type FormInstance, type FormRules } from 'element-plus'
import { Message, Lock, Key, User } from '@element-plus/icons-vue'
import { sendCode } from '@/api/user'

const router = useRouter()
const userStore = useUserStore()

const activeTab = ref('login')
const loginType = ref<'password' | 'code'>('password')
const loading = ref(false)
const codeSending = ref(false)
const codeCountdown = ref(0)

const loginFormRef = ref<FormInstance>()
const registerFormRef = ref<FormInstance>()

const loginForm = reactive({ email: '', password: '', code: '' })
const registerForm = reactive({ email: '', nickname: '', password: '', confirmPassword: '' })

const loginRules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
  code: [{ required: true, message: '请输入验证码', trigger: 'blur' }]
}

const validateConfirmPassword = (_rule: any, value: string, cb: Function) => {
  if (value !== registerForm.password) cb(new Error('两次密码不一致'))
  else cb()
}

const registerRules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, message: '密码至少6位', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请确认密码', trigger: 'blur' },
    { validator: validateConfirmPassword, trigger: 'blur' }
  ]
}

async function handleSendCode() {
  if (!loginForm.email) { ElMessage.warning('请先输入邮箱'); return }
  codeSending.value = true
  try {
    await sendCode(loginForm.email)
    ElMessage.success('验证码已发送')
    codeCountdown.value = 60
    const timer = setInterval(() => {
      codeCountdown.value--
      if (codeCountdown.value <= 0) clearInterval(timer)
    }, 1000)
  } finally {
    codeSending.value = false
  }
}

async function handleLogin() {
  const valid = await loginFormRef.value?.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  try {
    const { password, code } = loginForm
    await userStore.login(
      loginForm.email,
      loginType.value === 'password' ? password : undefined,
      loginType.value === 'code' ? code : undefined
    )
    ElMessage.success('登录成功')
    router.push('/home')
  } finally { loading.value = false }
}

async function handleRegister() {
  const valid = await registerFormRef.value?.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  try {
    await userStore.register(registerForm.email, registerForm.password, registerForm.nickname)
    ElMessage.success('注册成功')
    router.push('/home')
  } finally { loading.value = false }
}
</script>

<style scoped>
.login-page {
  height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #f7f8fa;
}
.login-card {
  width: 420px;
  max-width: calc(100vw - 32px);
  padding: 40px;
  background: #fff;
  border-radius: 12px;
  box-shadow: 0 4px 24px rgba(0, 0, 0, 0.08);
  border: 1px solid #e5e7eb;
}
.login-header {
  text-align: center;
  margin-bottom: 24px;
}
.login-header h1 { font-size: 26px; font-weight: 700; color: #1a1a2e; margin-bottom: 8px; letter-spacing: 0.03em; }
.login-header p { color: #86909c; font-size: 14px; }
.login-tabs :deep(.el-tabs__nav) { width: 100%; display: flex; }
.login-tabs :deep(.el-tabs__item) { flex: 1; text-align: center; font-size: 16px; }
.code-row { display: flex; align-items: center; }
.code-row .el-input { flex: 1; }
.submit-btn { width: 100%; height: 44px; font-size: 16px; margin-top: 8px; }

@media (max-width: 768px) {
  .login-card {
    width: 100%;
    max-width: 100%;
    padding: 28px 20px;
    border-radius: 0;
    min-height: 100vh;
    display: flex;
    flex-direction: column;
    justify-content: center;
    border: none;
    box-shadow: none;
  }
  .login-header h1 { font-size: 24px; }
  .code-row { flex-direction: column; gap: 10px; }
  .code-row .el-button { width: 100%; margin-left: 0 !important; }
}
</style>
