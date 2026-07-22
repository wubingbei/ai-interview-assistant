import { get, post, put, del } from '@/utils/request'
import type { Page, NoteVO, NoteCategory } from './types'

// ==================== 笔记 CRUD ====================

export function createNote(data: { title: string; content: string; tags?: string; categoryId?: number }) {
  return post<NoteVO>('/notes', data)
}

export function updateNote(id: number, data: { title?: string; content?: string; tags?: string; categoryId?: number }) {
  return put<NoteVO>(`/notes/${id}`, data)
}

export function getNote(id: number) {
  return get<NoteVO>(`/notes/${id}`)
}

export function listNotes(params: { page?: number; size?: number; categoryId?: number; keyword?: string }) {
  return get<Page<NoteVO>>('/notes', { params } as any)
}

export function deleteNote(id: number) {
  return del<void>(`/notes/${id}`)
}

export function togglePin(id: number) {
  return put<void>(`/notes/${id}/pin`)
}

// ==================== 分类管理 ====================

export function listCategories() {
  return get<NoteCategory[]>('/notes/categories')
}

export function createCategory(name: string) {
  return post<NoteCategory>('/notes/categories', { name })
}

export function updateCategory(id: number, name: string) {
  return put<void>(`/notes/categories/${id}`, { name })
}

export function deleteCategory(id: number) {
  return del<void>(`/notes/categories/${id}`)
}
