import { get, post, put, del } from '@/utils/request'
import type { Page, DocumentVO, AnalyzeJdVO, AnalyzeResumeVO } from './types'

export function uploadDocument(file: File, title?: string) {
  const form = new FormData()
  form.append('file', file)
  if (title) form.append('title', title)
  return post<DocumentVO>('/knowledge-base/documents', form, {
    headers: { 'Content-Type': 'multipart/form-data' }
  })
}
export function createTextDocument(title: string, content: string) {
  return post<DocumentVO>('/knowledge-base/documents/text', { title, content })
}
export function listDocuments(page: number = 1, size: number = 10) {
  return get<Page<DocumentVO>>('/knowledge-base/documents', { params: { page, size } } as any)
}
export function deleteDocument(id: number) {
  return del<void>(`/knowledge-base/documents/${id}`)
}
export function analyzeJd(content: string) {
  return post<AnalyzeJdVO>('/knowledge-base/jd/analyze', { content })
}
export function analyzeResume(documentId: number) {
  return post<AnalyzeResumeVO>(`/knowledge-base/documents/${documentId}/analyze`)
}
export function retryDocument(id: number) {
  return put<void>(`/knowledge-base/documents/${id}/retry`)
}
