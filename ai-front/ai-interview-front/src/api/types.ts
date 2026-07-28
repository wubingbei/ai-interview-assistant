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
  scoringStatus?: string  // PENDING=异步评分中, DONE=同步完成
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
  scoreStatus: string  // PENDING=待评分, SCORING=评分中, DONE=已完成, FAILED=评分失败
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

/** 单题评分轮询响应 */
export interface ScoreVO {
  chatId: number
  scoreStatus: string  // PENDING=待评分, SCORING=评分中, DONE=已完成, FAILED=失败
  score?: number
  standardAnswer?: string
  suggestion?: string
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

/** 题库生成任务状态（供轮询） */
export interface GenerateTaskStatus {
  taskId: string
  status: string        // PROCESSING/DONE/FAILED
  progress: number       // 0-100
  progressText: string   // 当前阶段描述
  totalCount: number
  completedCount: number
  questions?: QuestionVO[]
  errorMsg?: string
}

// ==================== RAG问答 ====================

export interface AskRequest {
  question: string
  sessionId?: number
}

export interface AskResponse {
  question: string
  answer: string
  sources: AskSource[]
  sessionId: number
  messages: QaMessageVO[]
}

export interface QaSessionVO {
  id: number
  title: string
  messageCount: number
  createdTime: string
  updatedTime: string
}

export interface QaMessageVO {
  id: number
  question: string
  answer: string
  sources: AskSource[]
  createdTime: string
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
