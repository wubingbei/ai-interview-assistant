import { get, post, del } from '@/utils/request'
import type { Page, GenerateQuestionRequest, QuestionVO, GenerateTaskStatus } from './types'

export function submitGenerateTask(data: GenerateQuestionRequest) {
  return post<{ taskId: string }>('/question-bank/generate', data)
}
export function getGenerateTaskStatus(taskId: string) {
  return get<GenerateTaskStatus>(`/question-bank/generate/${taskId}/status`)
}
export function listQuestions(page: number = 1, size: number = 20, type?: string) {
  return get<Page<QuestionVO>>('/question-bank', { params: { page, size, type } } as any)
}
export function getQuestion(id: number) {
  return get<QuestionVO>(`/question-bank/${id}`)
}
export function deleteQuestion(id: number) {
  return del<void>(`/question-bank/${id}`)
}
export function regenerateAnswer(id: number) {
  return post<QuestionVO>(`/question-bank/${id}/regenerate-answer`, undefined, { timeout: 120000 })
}
export function saveFromInterview(chatId: number) {
  return post<QuestionVO>(`/question-bank/save-from-interview/${chatId}`)
}
export function saveAllFromInterview(recordId: number) {
  return post<number>(`/question-bank/save-all-from-interview/${recordId}`)
}
