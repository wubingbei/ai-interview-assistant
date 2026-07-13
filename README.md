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

**技术栈：** Spring Boot 3.5 / Spring AI 1.1 / Java 17 / MyBatis-Plus / MySQL / Redis / PGVector / RabbitMQ / Vue 3 + TypeScript / 阿里百炼 qwen-plus

---

## 系统架构

```
┌─────────────────────────────────────────────────────────┐
│                    前端 (Vue 3 + TS)                     │
│          Element Plus / Pinia / Vue Router              │
└──────────────────────────┬──────────────────────────────┘
                           │ HTTP / SSE
┌──────────────────────────┴──────────────────────────────┐
│                     接入层 (Controller)                 │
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
│  ┌───────────┐  │  │  语义检索 (PGVector)                │
│  │  Retry x3 │  │  │  关键词检索 (MySQL FULLTEXT ngram)  │
│  │  指数退避  │  │  │  RRF 融合 (k=60, topK=8)            │
│  └───────────┘  │  │  LLM Reranker (topK=4)              │
│  ┌───────────┐  │  │  三级回退兜底                       │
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
   ┌──────────┐   ┌──────────────┐   ┌──────────┐
   │  MySQL   │   │  PostgreSQL  │   │  Redis   │
   │  7 张表  │   │ + pgvector    │   │ 验证码   │
   │ FULLTEXT │   │  HNSW 索引    │   │ 频率控制 │
   └──────────┘   └──────────────┘   └──────────┘
         │
         ▼
   ┌──────────┐
   │ RabbitMQ │  异步文档处理管道
   └──────────┘
```

---

## 技术亮点

### 1. 混合检索管道 — 解决 Naive RAG 精确术语召回率低的问题

**问题：** 单一向量检索擅长语义匹配，但对精确技术术语（如 "RabbitMQ"、"MyBatis-Plus"）召回率低，导致面试题脱离简历实际技术栈。

**方案：** 设计三级检索管道：

```
查询文本
  ├── 语义检索：PGVector topK=10（HNSW 索引，COSINE 距离，捕获语义相似）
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

> **为什么选 PGVector 而不是 Milvus？** PostgreSQL + pgvector 扩展将向量存储与关系数据统一在同一数据库生态中，部署运维更简单（一条 `CREATE EXTENSION vector;` 即可），HNSW 索引的查询性能与 Milvus IVF_FLAT 相当，且支持直接用 SQL 做混合检索（向量相似度 + 全文关键词），无需维护两套数据库系统。

### 2. RabbitMQ 异步文档处理 — 解决上传阻塞 30s+ 的问题

**问题：** 简历上传后需要同步完成解析 → 分块 → 向量化 → PGVector 写入，耗时 30 秒以上，用户体验极差。

**方案：**

```
上传文件 → 保存本地 → 写 DB(status=1 处理中) → 投递 MQ 消息 → 立即返回
                                                   │
                     Consumer 异步消费 ←────────────┘
                     ├── PDF: ParagraphReader 优先, Tika 兜底
                     ├── TokenTextSplitter 分块 (800 token)
                     ├── PGVector 向量化存储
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

```
用户上传简历 (PDF/DOCX/MD/TXT)
     │
     ▼
MQ 异步处理：解析 → 分块(800 token) → 向量化 → PGVector
     │
     ▼
用户粘贴 JD（可选）→ AI 解析 JD 关键信息
     │
     ▼
创建面试 → RAG 检索简历片段 → 生成第一题（技术类）
     │
     ▼
┌──────────────── 循环（默认 5 题）────────────────┐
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
- PostgreSQL 15+（需安装 pgvector 扩展）
- Redis 7+
- RabbitMQ 3.12+
- 阿里云百炼 API Key（[获取地址](https://bailian.console.aliyun.com/)）

### 1. 克隆项目

```bash
git clone https://github.com/wubingbei/ai-interview-assistant.git
cd ai-interview-assistant
```

### 2. 初始化数据库

```bash
# MySQL：创建业务数据库
mysql -u root -p -e "CREATE DATABASE aiia DEFAULT CHARACTER SET utf8mb4;"
mysql -u root -p aiia < sql/aiia.sql

# PostgreSQL：创建向量数据库 + 安装 pgvector 扩展
psql -U postgres -c "CREATE DATABASE aiia_vector;"
psql -U postgres -d aiia_vector -c "CREATE EXTENSION vector;"
```

### 3. 配置环境变量

在 `application.yaml` 中配置以下信息（**请勿提交真实密钥**）：

```yaml
# LLM
spring:
  ai:
    openai:
      api-key: ${DASHSCOPE_API_KEY}      # 阿里百炼 API Key
      base-url: https://dashscope.aliyuncs.com/compatible-mode

# MySQL
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/aiia
    username: root
    password: ${MYSQL_PASSWORD}

# PGVector 向量库
pgvector:
  host: localhost
  port: 5432
  database: aiia_vector
  username: postgres
  password: ${PG_PASSWORD}
  table-name: vector_store
  dimensions: 1024
  initialize-schema: true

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

## 技术决策记录

| 决策点 | 选择 | 原因 |
|--------|------|------|
| LLM 接入方式 | Spring AI ChatClient | 声明式调用 + 原生支持 Advisor/Structured Output，比手写 HTTP 更简洁 |
| 向量库 | PGVector (PostgreSQL + pgvector) | 统一数据库生态，部署简单（`CREATE EXTENSION vector`），HNSW 索引性能优异，支持 SQL 直接做混合检索 |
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
