import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import * as userApi from '@/api/user'

export const useUserStore = defineStore('user', () => {
  const token = ref(localStorage.getItem('token') || '')
  const userId = ref(Number(localStorage.getItem('userId')) || 0)
  const email = ref(localStorage.getItem('email') || '')
  const nickname = ref(localStorage.getItem('nickname') || '')

  const isLoggedIn = computed(() => !!token.value)

  function saveState(t: string, uid: number, em: string, nick: string) {
    token.value = t
    userId.value = uid
    email.value = em
    nickname.value = nick
    localStorage.setItem('token', t)
    localStorage.setItem('userId', String(uid))
    localStorage.setItem('email', em)
    localStorage.setItem('nickname', nick)
  }

  async function login(em: string, password?: string, code?: string) {
    const res = await userApi.login(em, password, code)
    saveState(res.token, res.userId, res.email, res.nickname)
    return res
  }

  async function register(em: string, password: string, nick?: string) {
    const res = await userApi.register(em, password, nick)
    saveState(res.token, res.userId, res.email, res.nickname)
    return res
  }

  function logout() {
    token.value = ''
    userId.value = 0
    email.value = ''
    nickname.value = ''
    localStorage.removeItem('token')
    localStorage.removeItem('userId')
    localStorage.removeItem('email')
    localStorage.removeItem('nickname')
  }

  return { token, userId, email, nickname, isLoggedIn, login, register, logout }
})
