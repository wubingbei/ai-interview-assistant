import { get, post, put, del } from '@/utils/request'
import type { LoginResponse, UserProfileVO } from './types'

export function sendCode(email: string) {
  return post<string>('/user/send-code', { email })
}
export function register(email: string, password: string, nickname?: string) {
  return post<LoginResponse>('/user/register', { email, password, nickname })
}
export function login(email: string, password?: string, code?: string) {
  return post<LoginResponse>('/user/login', { email, password, code })
}
export function getProfile() {
  return get<UserProfileVO>('/user/profile')
}
export function updateProfile(nickname: string) {
  return put<LoginResponse>('/user/profile', { nickname })
}
export function changePassword(oldPassword: string, newPassword: string) {
  return put<void>('/user/password', { oldPassword, newPassword })
}
export function deleteAccount(password: string) {
  return del<void>('/user/account', { params: { password } } as any)
}
