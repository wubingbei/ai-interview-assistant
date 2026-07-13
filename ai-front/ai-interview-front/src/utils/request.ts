import axios from 'axios'
import { ElMessage } from 'element-plus'

const service = axios.create({
  baseURL: '/aiia-api',
  timeout: 30000
})

// 请求拦截器
service.interceptors.request.use(config => {
  const token = localStorage.getItem('token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

// 响应拦截器：解包 Result 结构，返回 data 字段
service.interceptors.response.use(
  res => {
    const body = res.data
    if (body && typeof body.code === 'number') {
      if (body.code === 200) {
        return body.data  // 直接返回业务数据
      }
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message || '请求失败'))
    }
    return body
  },
  err => {
    const status = err.response?.status
    if (status === 401) {
      localStorage.removeItem('token')
      ElMessage.error('登录已过期，请重新登录')
      window.location.href = '/aiia/login'
    } else if (status === 500) {
      ElMessage.error('服务器内部错误')
    } else {
      ElMessage.error(err.response?.data?.message || err.message || '网络错误')
    }
    return Promise.reject(err)
  }
)

/** 类型安全的 GET 请求，返回 T 类型数据 */
export function get<T>(url: string, config?: Record<string, unknown>): Promise<T> {
  return service.get(url, config) as unknown as Promise<T>
}

/** 类型安全的 POST 请求，返回 T 类型数据 */
export function post<T>(url: string, data?: unknown, config?: Record<string, unknown>): Promise<T> {
  return service.post(url, data, config) as unknown as Promise<T>
}

/** 类型安全的 PUT 请求，返回 T 类型数据 */
export function put<T>(url: string, data?: unknown, config?: Record<string, unknown>): Promise<T> {
  return service.put(url, data, config) as unknown as Promise<T>
}

/** 类型安全的 DELETE 请求，返回 T 类型数据 */
export function del<T>(url: string, config?: Record<string, unknown>): Promise<T> {
  return service.delete(url, config) as unknown as Promise<T>
}

export default service
