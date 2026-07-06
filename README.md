<div align="center">

# AI 面试助手

**基于 Spring AI 的 RAG 增强型智能模拟面试平台**

上传简历 → RAG 检索 → AI 出题 → 评分反馈 → 综合总结，覆盖模拟面试完整链路

[![Java](https://img.shields.io/badge/Java-17-orange.svg)](https://adoptium.net/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.5.15-green.svg)](https://spring.io/projects/spring-boot)
[![Spring AI](https://img.shields.io/badge/Spring%20AI-1.1.8-blue.svg)](https://spring.io/projects/spring-ai)

</div>

---

## 项目介绍

求职者准备面试时面临两个痛点：**不知道会被问什么**，以及**回答后缺乏专业反馈**。本项目通过 RAG 技术构建了一套「混合检索 → 自适应出题 → 结构化评分 → 流式反馈」的完整工程链路，让 AI 基于求职者真实简历生成针对性面试题，并给出 0-100 分量化评分 + 标准答案 + 优化建议，帮助求职者在正式面试前完成高质量模拟训练。

---

## 核心特性

| 特性 | 说明 |
|------|------|
| **混合检索引擎** | 向量语义检索 + MySQL FULLTEXT 关键词检索 + RRF 融合 + LLM Reranker 精排，解决单一向量检索精确术语召回率低的问题 |
| **自适应出题策略** | 根据上一题得分动态调整难度（< 40 分降难度 → 40-70 分正常 → > 70 分追问架构设计），模拟真实面试官节奏 |
| **异步文档处理** | RabbitMQ 消息驱动，上传 API 毫秒级返回，消费者异步完成解析 → 分块 → 向量化 |
| **三重韧性保护** | Resilience4j 熔断（9 个独立实例）+ Spring Retry 指数退避重试 + 多级 Fallback 兜底 |
| **SSE 流式评分** | Server-Sent Events 推送评分内容，打字机效果，用户体验流畅 |
| **结构化输出** | Spring AI `callEntity` 直接 JSON → Java Record，替代脆弱的正则解析 |
| **简历解析缓存** | LLM 解析结果持久化到 `resume_analysis` 表，二次访问零延迟 |

---

## 系统架构

```
┌─────────────────────────────────────────────────────────┐
│                    前端 (Vue 3 + TS)                    │
│          Element Plus / Pinia / Vue Router              │
└──────────────────────────┬──────────────────────────────┘
                           │ HTTP / SSE
┌──────────────────────────┴──────────────────────────────┐
│                     接入层 (Controller)                  │
│         JwtAuthFilter + 5 个 REST Controller            │
└──────────────────────────┬──────────────────────────────┘
                           │
┌──────────────────────────┴──────────────────────────────┐
│                    业务服务层 (Service)                  │
│    User / Document / Interview / QuestionBank / Qa      │
└──────────┬───────────────────┬──────────────────────────┘
           │                   │
           ▼                   ▼
┌─────────────────┐  ┌─────────────────────────────────────┐
│   AiInvoker     │  │            RagService               │
│  ┌───────────┐  │  │  语义检索 (Milvus)                   │ 
│  │  Retry x3 │  │  │  关键词检索 (MySQL FULLTEXT ngram)   │
│  │  指数退避  │  │  │  RRF 融合 (k=60, topK=8)            │
│  └───────────┘  │  │  LLM Reranker (topK=4)              │
│  ┌───────────┐  │  │  三级回退兜底                        │
│  │ Circuit   │  │  └─────────────────────────────────────┘
│  │ Breaker   │  │
│  │ ×9 实例   │  │  PromptTemplates (集中提示词管理)
│  └───────────┘  │
└────────┬────────┘
         │
         ▼
┌─────────────────────────────────────────────────────────┐
│                    Spring AI 1.1.8                      │
│         ChatClient / VectorStore / DocumentReaders      │
│              阿里百炼 qwen-plus (OpenAI 兼容)            │
└────────┬──────────────┬──────────────┬──────────────────┘
         │              │              │
         ▼              ▼              ▼
   ┌──────────┐   ┌──────────┐   ┌──────────┐
   │  MySQL   │   │  Milvus  │   │  Redis   │
   │  7 张表  │    │ 1024 维  │   │ 验证码   │
   │ FULLTEXT │   │ IVF_FLAT │   │ 频率控制  │
   └──────────┘   └──────────┘   └──────────┘
         │
         ▼
   ┌──────────┐
   │ RabbitMQ │  异步文档处理管道
   └──────────┘
```

---

## 技术栈

### 后端

| 类别 | 技术 | 版本 |
|------|------|------|
| 核心框架 | Spring Boot | 3.5.15 |
| AI 框架 | Spring AI (ChatClient + VectorStore + DocumentReaders) | 1.1.8 |
| 语言 | Java | 17 |
| LLM | 阿里百炼 qwen-plus + text-embedding-v3 (OpenAI 兼容接口) | - |
| 向量数据库 | Milvus (1024 维, IVF_FLAT, COSINE) | - |
| ORM | MyBatis-Plus | 3.5.9 |
| 关系数据库 | MySQL 8 (FULLTEXT ngram 中文分词) | 8.0.34 |
| 缓存 | Redis (验证码 TTL + 频率控制) | - |
| 消息队列 | RabbitMQ (异步文档处理) | - |
| 鉴权 | JWT (jjwt) + BCrypt | 0.12.6 |
| 韧性 | Resilience4j 熔断 + Spring Retry 重试 | - |
| 文档解析 | Apache Tika + Spring AI PDF Readers | - |

---

## 技术亮点

### 1. 混合检索管道 — 解决 Naive RAG 精确术语召回率低的问题

**问题：** 单一向量检索擅长语义匹配，但对精确技术术语（如 "RabbitMQ"、"MyBatis-Plus"）召回率低，导致面试题脱离简历实际技术栈。

**方案：** 设计三级检索管道：

```
查询文本
  ├── 语义检索：Milvus topK=10（捕获语义相似）
  ├── 关键词检索：MySQL FULLTEXT ngram topK=10（捕获精确匹配）
  │
  └── RRF 融合：score(d) = Σ 1/(k + rank + 1)，k=60，取 topK=8
       │
       └── LLM Reranker：让 LLM 从 8 条候选中选出最相关 4 条
            │
            └── 格式化为上下文文本，注入 Prompt
```

**收益：** 检索结果既覆盖语义关联又保证精确匹配，LLM 二次精排进一步提升相关性。检索逻辑统一封装在 `RagService`，消除多服务重复代码。

**容错设计：** 混合检索失败 → 回退纯语义检索 → 回退占位文本，保证面试流程不中断。

### 2. RabbitMQ 异步文档处理 — 解决上传阻塞 30s+ 的问题

**问题：** 简历上传后需要同步完成解析 → 分块 → 向量化 → Milvus 写入，耗时 30 秒以上，用户体验极差。

**方案：**

```
上传文件 → 保存本地 → 写 DB(status=1 处理中) → 投递 MQ 消息 → 立即返回
                                                         │
                     Consumer 异步消费 ←──────────────────┘
                     ├── PDF: ParagraphReader 优先, Tika 兜底
                     ├── TokenTextSplitter 分块 (800 token)
                     ├── Milvus 向量化存储
                     └── DB status=2 完成
```

**收益：** 上传 API 毫秒级返回，用户无需等待。手动 ACK + 拒绝不重入队保证消息可靠性。

### 3. 三重韧性保护 — 解决 LLM 调用无容错的问题

**问题：** LLM 服务不稳定（超时、限流、格式异常），一旦调用失败整个面试流程中断。

**方案：** 统一封装 `AiInvoker`，为全站 LLM 调用提供透明容错：

```
AiInvoker
├── call(prompt, opName)      → 同步调用：重试 3 次 + 熔断保护
├── callEntity(prompt, Class) → 结构化输出：JSON → Java Record
└── stream(prompt, opName)    → 流式调用：仅熔断，不重试（避免重复推送）
```

- **重试：** Spring Retry，最多 3 次，指数退避（1s → 2s → 4s）
- **熔断：** Resilience4j，9 个独立实例（每个 AI 操作一个），50% 失败率触发，15 秒后半开探测
- **流式不重试：** 避免 SSE 客户端收到重复数据

**收益：** 业务层完全不用关心韧性逻辑，依赖服务异常时核心面试流程仍可完成。

### 4. Spring AI Structured Output — 替代脆弱的正则解析

**问题：** LLM 输出格式微调（多一个换行、嵌套层级变化）导致正则解析失败。

**方案：** 评分和总结场景使用 `callEntity` 直接将 LLM 输出的 JSON 映射为 Java Record：

```java
public record ScoreResult(
    int score,           // 0-100
    String standardAnswer, // STAR 格式标准答案
    String suggestion     // 优化建议
) {}

// 一行代码完成解析
ScoreResult result = aiInvoker.callEntity(prompt, ScoreResult.class);
```

流式场景（需要逐字推送）才手动解析 JSON + Regex 兜底。

### 5. ChatClient Advisor 隔离 — 避免非检索场景被意外注入上下文

**问题：** Spring AI 的全局 Advisor 会自动为所有 ChatClient 调用注入 RAG 上下文，但 JD 解析、评分等场景不需要向量检索。

**方案：** 共享 ChatClient Bean **故意不注册全局 Advisor**，需要 RAG 的场景通过 `.mutate().defaultAdvisors()` 显式传入：

```java
// JD 解析 — 不需要 RAG，直接调用
chatClient.prompt().user(prompt).call().content();

// 面试出题 — 需要 RAG，显式注入 Advisor
chatClient.mutate()
    .defaultAdvisors(ragAdvisor)
    .prompt()
    .user(prompt)
    .call()
    .content();
```

### 6. 自适应出题策略 — 模拟真实面试官节奏

根据上一题得分动态调整出题策略，题目类型在 tech → project → behavior → textbook 之间轮换：

| 上一题得分 | 出题策略 |
|-----------|----------|
| < 40 分 | 降低难度，追问基础概念 |
| 40 - 70 分 | 正常难度，覆盖不同话题 |
| > 70 分 | 深入追问架构设计、性能优化 |

---

## 核心业务流程

### 完整面试链路

```
用户上传简历 (PDF/DOCX/MD/TXT)
     │
     ▼
MQ 异步处理：解析 → 分块(800 token) → 向量化 → Milvus
     │
     ▼
用户粘贴 JD（可选）→ AI 解析 JD 关键信息
     │
     ▼
创建面试 → RAG 检索简历片段 → 生成第一题（技术类）
     │
     ▼
┌─────────────── 循环（默认 5 题）─────────────────┐
│                                                 │
│  用户提交回答                                    │
│     ├── 同步模式：AI 评分(0-100) + 标准答案 + 建议│
│     └── 流式模式：SSE 推送评分内容（打字机效果）   │
│                                                 │
│  非最后一题：注入对话历史 + 自适应策略 → 下一题     │
│                                                 │
└─────────────────────────────────────────────────┘
     │
     ▼
最后一题作答完成 → AI 生成综合总结（总分 + 整体评价）
     │
     ▼
面试题可一键存入 AI 题库（支持单题 / 批量）
```

---

## 快速开始

### 环境要求

- JDK 17+
- MySQL 8.0+
- Redis 7+
- Milvus 2.4+（standalone 模式即可）
- RabbitMQ 3.12+
- 阿里云百炼 API Key（[获取地址](https://bailian.console.aliyun.com/)）

### 1. 克隆项目

```bash
git clone https://github.com/wubingbei/ai-interview-assistant.git
cd ai-interview-assistant
```

### 2. 初始化数据库

```bash
# 创建数据库
mysql -u root -p -e "CREATE DATABASE aiia DEFAULT CHARACTER SET utf8mb4;"

# 导入表结构
mysql -u root -p aiia < sql/aiia.sql
```

### 3. 配置环境变量

在 `application.yaml` 中配置以下信息（**请勿提交真实密钥**）：

```yaml
# LLM
dashscope:
  api-key: ${DASHSCOPE_API_KEY}     # 阿里百炼 API Key
  base-url: https://dashscope.aliyuncs.com/compatible-mode/v1

# MySQL
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/aiia
    username: root
    password: ${MYSQL_PASSWORD}

# Milvus
spring:
  ai:
    vectorstore:
      milvus:
        host: localhost
        port: 19530
        collection-name: rag_knowledge
        dimension: 1024

# Redis
spring:
  data:
    redis:
      host: localhost
      port: 6379
      database: 1

# RabbitMQ
spring:
  rabbitmq:
    host: localhost
    port: 5672
    username: guest
    password: guest

# 邮件（QQ 邮箱 SMTP）
spring:
  mail:
    username: ${MAIL_USERNAME}
    password: ${MAIL_AUTH_CODE}      # QQ 邮箱授权码，非登录密码
```

### 4. 启动后端

```bash
mvn spring-boot:run
# 服务运行在 http://localhost:8082
```

### 5. 启动前端

```bash
cd ai-front/ai-interview-front
npm install
npm run dev
# 前端运行在 http://localhost:5173
```

---

## API 概览

### 用户模块 `/api/user`

| 接口 | 方法 | 功能 |
|------|------|------|
| `/register` | POST | 邮箱 + 密码注册，返回 JWT |
| `/login` | POST | 密码登录 / 验证码登录 |
| `/send-code` | POST | 发送邮箱验证码（Redis 5 分钟 TTL + 60 秒频控） |
| `/profile` | GET/PUT | 查看 / 修改昵称 |
| `/password` | PUT | 修改密码 |
| `/account` | DELETE | 注销账户（密码确认 + 级联删除） |

### 知识库模块 `/api/knowledge-base`

| 接口 | 方法 | 功能 |
|------|------|------|
| `/documents` | POST | 上传简历文件（PDF/DOCX/MD/TXT） |
| `/documents/text` | POST | 粘贴文本简历 |
| `/documents` | GET | 文档列表（分页） |
| `/documents/{id}` | DELETE | 删除文档（含向量删除） |
| `/jd/analyze` | POST | AI 解析 JD |
| `/documents/{id}/analyze` | POST | AI 解析简历（带缓存） |

### 模拟面试模块 `/api/interview`

| 接口 | 方法 | 功能 |
|------|------|------|
| `/create` | POST | 创建面试 + 生成第一题 |
| `/answer` | POST | 提交回答（同步评分 + 下一题） |
| `/answer/stream` | POST | 提交回答（SSE 流式评分） |
| `/{recordId}` | GET | 面试详情 |
| `/list` | GET | 面试列表 |
| `/{recordId}/end` | POST | 手动结束 + 生成总结 |

### AI 题库模块 `/api/question-bank`

| 接口 | 方法 | 功能 |
|------|------|------|
| `/generate` | POST | AI 批量生成题目（1-10 题） |
| `/` | GET | 题库列表（分页 + 类型过滤） |
| `/{id}` | GET | 单题详情 |
| `/{id}` | DELETE | 删除题目（逻辑删除） |
| `/{id}/regenerate-answer` | POST | 重新生成标准答案 |
| `/save-from-interview/{chatId}` | POST | 面试题存入题库 |
| `/save-all-from-interview/{recordId}` | POST | 批量存入题库 |

### 智能问答模块 `/api/qa`

| 接口 | 方法 | 功能 |
|------|------|------|
| `/ask` | POST | RAG 单轮问答（混合检索 + 来源引用） |

---

## 数据库设计

```
┌──────────────┐       ┌──────────────────┐
│    user      │       │   kb_document    │
│──────────────│       │──────────────────│
│ id (PK)      │◄──┐   │ id (PK)          │◄──┐
│ email (UQ)   │   │   │ user_id (FK)     │   │
│ password     │   │   │ file_name        │   │
│ nickname     │   │   │ file_type        │   │
│ status       │   │   │ status (1/2/3)   │   │
│ is_deleted   │   │   │ chunk_count      │   │
└──────────────┘   │   │ is_deleted       │   │
                   │   └────────┬─────────┘   │
                   │            │ 1:N         │
                   │            ▼             │
                   │   ┌──────────────────┐   │
                   │   │    kb_chunk       │   │
                   │   │──────────────────│   │
                   │   │ id (PK)          │   │
                   │   │ document_id (FK) │───┘
                   │   │ content          │
                   │   │ vector_id        │
                   │   │ FULLTEXT(ngram)  │
                   │   │ is_deleted       │
                   │   └──────────────────┘
                   │
                   │   ┌──────────────────┐
                   │   │ resume_analysis  │
                   │   │──────────────────│
                   │   │ id (PK)          │
                   │   │ document_id (UQ) │─── ► kb_document.id
                   │   │ name/email/phone │
                   │   │ skills (JSON)    │
                   │   │ experiences(JSON)│
                   │   │ projects (JSON)  │
                   │   └──────────────────┘
                   │
                   │   ┌─────────────────────┐
                   ├──►│ interview_record    │
                   │   │─────────────────────│
                   │   │ id (PK)             │
                   │   │ user_id (FK)        │
                   │   │ jd_content          │
                   │   │ status (0/1)        │
                   │   │ total_score         │
                   │   │ interview_summary   │
                   │   │ question_count      │
                   │   │ is_deleted          │
                   │   └─────────┬───────────┘
                   │             │ 1:N
                   │             ▼
                   │   ┌─────────────────────┐
                   │   │  interview_chat     │
                   │   │─────────────────────│
                   │   │ id (PK)             │
                   │   │ record_id (FK)      │─── ► interview_record.id
                   │   │ question_index      │
                   │   │ question_type       │
                   │   │ ai_question         │
                   │   │ user_answer         │
                   │   │ single_score        │
                   │   │ standard_answer     │
                   │   │ suggestion          │
                   │   └─────────────────────┘
                   │
                   │   ┌─────────────────────┐
                   │   │ interview_resume    │
                   │   │─────────────────────│
                   │   │ id (PK)             │
                   │   │ record_id (FK)      │─── ► interview_record.id
                   │   │ document_id (FK)    │─── ► kb_document.id
                   │   │ UQ(record_id, doc_id)│
                   │   └─────────────────────┘
                   │
                   │   ┌─────────────────────┐
                   └──►│   question_bank     │
                       │─────────────────────│
                       │ id (PK)             │
                       │ user_id (FK)        │
                       │ question_type       │
                       │ question            │
                       │ standard_answer     │
                       │ difficulty (1/2/3)  │
                       │ is_deleted          │
                       └─────────────────────┘
```

**设计特点：**

- 全局逻辑删除（`is_deleted` + MyBatis-Plus `@TableLogic`）
- 自动填充 `created_time` / `updated_time`
- `kb_chunk.content` 使用 FULLTEXT + ngram 分词器支持中文关键词检索
- `resume_analysis` 唯一索引 `document_id` 实现解析缓存
- `interview_resume` 联合唯一索引防止面试重复绑定同一简历

---

## 项目结构

```
ai-interview-assistant/
├── src/main/java/com/aiia/
│   ├── AiiApplication.java              # 启动类
│   │
│   ├── config/                          # 配置层
│   │   ├── ChatClientConfig.java        # ChatClient Bean + Advisor 隔离设计
│   │   ├── RabbitMQConfig.java          # 队列/交换机/绑定配置
│   │   ├── ResilienceConfig.java        # 9 个独立熔断器实例
│   │   ├── JwtAuthFilter.java           # JWT 认证过滤器 (Order=1)
│   │   ├── SecurityConfig.java          # Spring Security 配置
│   │   ├── MybatisPlusConfig.java       # 分页 + 自动填充
│   │   ├── WebConfig.java               # CORS + 静态资源
│   │   └── MailConfig.java             # 邮件发送配置
│   │
│   ├── constant/                        # 常量
│   │   └── PromptTemplates.java         # 所有提示词 + 正则 + 邮件模板
│   │
│   ├── controller/                      # 接入层
│   │   ├── UserController.java          # 用户模块
│   │   ├── DocumentController.java      # 知识库模块
│   │   ├── InterviewController.java     # 模拟面试模块
│   │   ├── QuestionBankController.java  # AI 题库模块
│   │   └── QaController.java           # 智能问答模块
│   │
│   ├── service/                         # 业务服务层
│   │   ├── AiInvoker.java              # ★ 统一 LLM 调用封装 (重试+熔断)
│   │   ├── RagService.java             # ★ 混合检索 + RRF + Rerank
│   │   ├── impl/
│   │   │   ├── UserServiceImpl.java
│   │   │   ├── DocumentServiceImpl.java
│   │   │   ├── InterviewServiceImpl.java
│   │   │   ├── QuestionBankServiceImpl.java
│   │   │   └── QaServiceImpl.java
│   │   └── (接口省略)
│   │
│   ├── consumer/                        # MQ 消费者
│   │   └── DocumentProcessConsumer.java # 异步文档处理
│   │
│   ├── entity/                          # 实体 (MyBatis-Plus)
│   ├── mapper/                          # Mapper 接口
│   ├── dto/                             # 数据传输对象
│   │   ├── request/                     # 请求 DTO
│   │   └── response/                    # 响应 DTO
│   │
│   ├── response/                        # 统一响应
│   │   ├── Result.java                  # 统一返回包装
│   │   └── ResultCode.java             # 状态码枚举
│   │
│   ├── exception/                       # 异常处理
│   │   └── GlobalExceptionHandler.java  # 全局异常处理器
│   │
│   └── utils/                           # 工具类
│       └── JwtUtil.java                # JWT 生成/解析
│
├── src/main/resources/
│   └── application.yaml                 # 配置文件
│
├── sql/
│   └── aiia.sql                         # 建表脚本 (7 张表)
│
├── ai-front/
│   └── ai-interview-front/              # Vue 3 前端
│       └── src/
│           ├── views/                   # 页面组件
│           ├── components/              # 通用组件
│           ├── stores/                  # Pinia 状态管理
│           ├── router/                  # Vue Router
│           ├── api/                     # Axios 封装
│           └── utils/                   # 工具函数
│
├── pom.xml                              # Maven 依赖
└── README.md
```

---

## 技术决策记录

| 决策点 | 选择 | 原因 |
|--------|------|------|
| LLM 接入方式 | Spring AI ChatClient | 声明式调用 + 原生支持 Advisor/Structured Output，比手写 HTTP 更简洁 |
| 向量库 | Milvus | 开源 + 本地部署 + 支持 IVF_FLAT + COSINE，适合个人项目 |
| 检索策略 | 混合检索 + RRF + Rerank | 单一向量检索精确术语召回率低，混合检索兼顾语义和精确匹配 |
| 文档处理 | RabbitMQ 异步 | 同步处理 30s+ 阻塞用户，异步后毫秒级返回 |
| 韧性方案 | Resilience4j + Spring Retry | 熔断保护服务 + 重试处理临时故障，两层互补 |
| 输出解析 | callEntity (Structured Output) | 直接 JSON → Record，比正则解析更健壮 |
| 前端框架 | Vue 3 + Element Plus | 生态成熟 + 组件丰富 + TypeScript 支持好 |
| 认证方案 | JWT + 邮箱验证码 | 无状态 + 免去密码找回流程 |

---


<div align="center">

**如果这个项目对你有帮助，欢迎 Star 支持**

</div>
