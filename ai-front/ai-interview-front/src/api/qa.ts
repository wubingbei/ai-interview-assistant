import { get, post, del } from '@/utils/request'
import type { AskResponse, QaSessionVO, QaMessageVO } from './types'

/** RAG 问答（sessionId 可选，不传则自动创建新会话） */
export function ask(data: { question: string; sessionId?: number }) {
  return post<AskResponse>('/qa/ask', data)
}

/** 多模态问答：文本 + 图片/文件上传 */
export function askWithFiles(question: string, files: File[]) {
  const formData = new FormData()
  formData.append('question', question)
  files.forEach(f => formData.append('files', f))
  return post<AskResponse>('/qa/ask-files', formData)
}

/** Q&A 会话列表 */
export function listSessions() {
  return get<QaSessionVO[]>('/qa/sessions')
}

/** 获取某个会话的全部消息 */
export function getSessionMessages(sessionId: number) {
  return get<QaMessageVO[]>(`/qa/sessions/${sessionId}/messages`)
}

/** 删除会话 */
export function deleteSession(sessionId: number) {
  return del<void>(`/qa/sessions/${sessionId}`)
}
