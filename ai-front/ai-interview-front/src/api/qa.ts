import { post } from '@/utils/request'
import type { AskResponse } from './types'

export function ask(data: { question: string; history?: { question: string; answer: string }[] }) {
  return post<AskResponse>('/qa/ask', data)
}

/** 多模态问答：文本 + 图片/文件上传 */
export function askWithFiles(question: string, files: File[]) {
  const formData = new FormData()
  formData.append('question', question)
  files.forEach(f => formData.append('files', f))
  return post<AskResponse>('/qa/ask-files', formData)
}
