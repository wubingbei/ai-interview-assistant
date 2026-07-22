// ==================== 通用类型 ====================

/** 统一响应 */
export interface Result<T = unknown> {
  code: number
  message: string
  data: T
}

/** 分页 */
export interface Page<T> {
  records: T[]
  total: number
  size: number
  current: number
  pages: number
}

// ==================== 用户 ====================

export interface LoginRequest {
  email: string
  password?: string
  code?: string
}

export interface RegisterRequest {
  email: string
  password: string
  nickname?: string
}

export interface SendCodeRequest {
  email: string
}

export interface LoginResponse {
  token: string
  userId: number
  email: string
  nickname: string
}

export interface UserProfileVO {
  userId: number
  email: string
  nickname: string
  lastLoginTime: string
  createdTime: string
}

export interface UpdateProfileRequest {
  nickname: string
}

export interface ChangePasswordRequest {
  oldPassword: string
  newPassword: string
}

// ==================== 文档/知识库 ====================

export interface DocumentVO {
  id: number
  userId: number
  title: string
  fileName: string
  fileType: string
  fileSize: number
  status: number  // 1=处理中, 2=完成, 3=失败
  chunkCount: number
  createdTime: string
}

export interface PasteTextRequest {
  title: string
  content: string
}

export interface AnalyzeResumeVO {
  name: string
  email: string
  phone: string
  education: string
  skills: string[]
  experiences: WorkExperience[]
  projects: ProjectExperience[]
}

export interface WorkExperience {
  company: string
  position: string
  duration: string
  description: string
}

export interface ProjectExperience {
  name: string
  role: string
  description: string
}

// ==================== 面试 ====================

export interface CreateInterviewRequest {
  userId: number
  jdTitle: string
  jdContent: string
  documentId: number
  questionCount?: number
  preference?: string
}

export interface StartInterviewVO {
  recordId: number
  firstQuestion: NextQuestionVO
}

export interface SubmitAnswerRequest {
  recordId: number
  chatId: number
  userAnswer: string
}

export interface AnswerResultVO {
  score?: number
  standardAnswer?: string
  suggestion?: string
  nextQuestion?: NextQuestionVO
  totalScore?: number
  interviewSummary?: string
}

export interface NextQuestionVO {
  chatId: number
  questionIndex: number
  questionType: string
  question: string
}

export interface ChatVO {
  id: number
  questionIndex: number
  questionType: string
  aiQuestion: string
  userAnswer: string
  singleScore: number
  standardAnswer: string
  suggestion: string
  createdTime: string
}

export interface InterviewDetailVO {
  id: number
  jdTitle: string
  jdContent: string
  status: number
  totalQuestions: number
  totalScore: number
  interviewSummary: string
  chats: ChatVO[]
  createdTime: string
}

export interface InterviewListItemVO {
  id: number
  jdTitle: string
  status: number
  totalScore: number
  questionCount: number
  createdTime: string
}

// ==================== AI题库 ====================

export interface GenerateQuestionRequest {
  documentId: number
  jdTitle: string
  jdContent: string
  questionCount?: number
  types?: string[]
}

export interface QuestionVO {
  id: number
  questionType: string
  question: string
  standardAnswer: string
  difficulty: number
  jdTitle: string
  createdTime: string
}

// ==================== RAG问答 ====================

export interface AskRequest {
  question: string
  history?: { question: string; answer: string }[]
}

export interface AskResponse {
  question: string
  answer: string
  sources: AskSource[]
}

// ==================== 笔记/知识库 ====================

export interface NoteVO {
  id: number
  userId: number
  title: string
  summary: string
  tags: string
  categoryId: number
  categoryName: string
  isPinned: number
  content?: string
  createdTime: string
  updatedTime: string
}

export interface NoteCategory {
  id: number
  userId: number
  name: string
  sortOrder: number
}

export interface AskSource {
  documentId: number
  fileName: string
  chunkIndex: number
  snippet: string
  score: number
}
