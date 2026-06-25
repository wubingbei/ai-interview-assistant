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
  return fetch('/api/interview/answer/stream', {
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
