import { get, post } from '@/utils/request'
import type { Page, CreateInterviewRequest, StartInterviewVO, SubmitAnswerRequest, AnswerResultVO, InterviewDetailVO, InterviewListItemVO } from './types'

export function createInterview(data: CreateInterviewRequest) {
  return post<StartInterviewVO>('/interview/create', data)
}
export function submitAnswer(data: SubmitAnswerRequest) {
  return post<AnswerResultVO>('/interview/answer', data)
}

/** SSE 流式提交回答 — 返回原始 fetch Response，由调用方读取 ReadableStream */
export function submitAnswerStream(data: SubmitAnswerRequest, signal?: AbortSignal): Promise<Response> {
  const token = localStorage.getItem('token')
  return fetch('/aiia-api/interview/answer/stream', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...(token ? { Authorization: `Bearer ${token}` } : {})
    },
    body: JSON.stringify(data),
    signal
  })
}

export function getInterviewDetail(recordId: number) {
  return get<InterviewDetailVO>(`/interview/${recordId}`)
}
export function listInterviews(page: number = 1, size: number = 10) {
  return get<Page<InterviewListItemVO>>('/interview/list', { params: { page, size } } as any)
}
export function endInterview(recordId: number) {
  return post<AnswerResultVO>(`/interview/${recordId}/end`)
}

/** 导出面试 PDF 报告（使用 fetch 直接下载二进制，避免 axios 拦截器干扰） */
export async function exportPdf(recordId: number): Promise<void> {
  const token = localStorage.getItem('token')
  const res = await fetch(`/aiia-api/interview/${recordId}/export-pdf`, {
    headers: token ? { Authorization: `Bearer ${token}` } : {}
  })

  if (!res.ok) {
    const text = await res.text()
    let message = `PDF 导出失败 (HTTP ${res.status})`
    try {
      const err = JSON.parse(text) as { message?: string }
      if (err.message) message = err.message
    } catch { /* 非 JSON 响应 */ }
    throw new Error(message)
  }

  const blob = await res.blob()
  const header = await blob.slice(0, 5).text()
  if (!header.startsWith('%PDF')) {
    throw new Error('下载内容不是有效 PDF，请检查 Nginx 代理配置')
  }

  const url = window.URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = `interview-report-${recordId}.pdf`
  document.body.appendChild(a)
  a.click()
  // 延迟释放 Blob URL，避免浏览器下载未完成就被回收导致文件截断
  setTimeout(() => {
    document.body.removeChild(a)
    window.URL.revokeObjectURL(url)
  }, 3000)
}
