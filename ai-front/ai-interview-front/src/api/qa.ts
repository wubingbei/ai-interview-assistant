import { post } from '@/utils/request'
import type { AskResponse } from './types'

export function ask(question: string) {
  return post<AskResponse>('/qa/ask', { question })
}
