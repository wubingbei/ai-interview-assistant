-- 删表顺序：从子表到主表









-- ==============================================
-- 1. 简历AI解析结果缓存表（解析一次，查库复用）
-- ==============================================
DROP TABLE IF EXISTS resume_analysis;
CREATE TABLE `resume_analysis` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `document_id` BIGINT NOT NULL COMMENT '关联的简历文档ID kb_document.id',
    `name` VARCHAR(64) DEFAULT '' COMMENT '姓名',
    `email` VARCHAR(128) DEFAULT '' COMMENT '邮箱',
    `phone` VARCHAR(32) DEFAULT '' COMMENT '电话',
    `education` VARCHAR(128) DEFAULT '' COMMENT '最高学历',
    `skills` TEXT DEFAULT NULL COMMENT '技能列表 JSON数组字符串',
    `experiences` TEXT DEFAULT NULL COMMENT '工作经历 JSON数组字符串',
    `projects` TEXT DEFAULT NULL COMMENT '项目经历 JSON数组字符串',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_document_id` (`document_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='简历AI解析结果缓存';

-- ==============================================
-- 2. 用户表
-- ==============================================
DROP TABLE IF EXISTS user;
CREATE TABLE `user` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `email` VARCHAR(128) NOT NULL COMMENT '登录账号（邮箱）',
    `password` VARCHAR(100) NOT NULL COMMENT 'BCrypt加密密码',
    `nickname` VARCHAR(64) NOT NULL DEFAULT '' COMMENT '用户昵称',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '账号状态：0禁用，1正常',
    `is_deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0未删，1已删',
    `last_login_time` DATETIME DEFAULT NULL COMMENT '最后登录时间',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_email` (`email`),
    INDEX `idx_status` (`status`),
    INDEX `idx_is_deleted` (`is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='用户表';

-- ==============================================
-- 2. 知识库文档表（存放简历PDF/TXT等文件）
-- ==============================================
DROP TABLE IF EXISTS kb_document;
CREATE TABLE `kb_document` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id` BIGINT NOT NULL COMMENT '所属用户ID，关联user.id',
    `title` VARCHAR(255) DEFAULT '' COMMENT '自定义简历标题',
    `file_name` VARCHAR(255) NOT NULL COMMENT '原始文件名',
    `file_type` VARCHAR(20) NOT NULL COMMENT '文件类型：pdf/txt/md/docx',
    `file_size` BIGINT NOT NULL DEFAULT 0 COMMENT '文件大小(字节)',
    `file_path` VARCHAR(500) NOT NULL COMMENT '本地存储路径',
    `status` TINYINT NOT NULL DEFAULT 1 COMMENT '文件处理状态：1处理中，2完成，3失败',
    `chunk_count` INT NOT NULL DEFAULT 0 COMMENT '文档切片总数',
    `is_deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_status` (`status`),
    INDEX `idx_is_deleted` (`is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='简历知识库文档';

-- ==============================================
-- 3. 文档切片表（简历文本分片，关联Milvus向量）
-- ==============================================
DROP TABLE IF EXISTS kb_chunk;
CREATE TABLE `kb_chunk` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `document_id` BIGINT NOT NULL COMMENT '所属简历文档id，kb_document.id',
    `chunk_index` INT NOT NULL COMMENT '切片序号，从0开始',
    `content` LONGTEXT NOT NULL COMMENT '切片文本内容',
    `chunk_abstract` TEXT DEFAULT null COMMENT '切片摘要，前端展示用',
    `vector_id` VARCHAR(255) NOT NULL COMMENT 'Milvus向量唯一标识 documentId_chunkIndex',
    `is_deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_document_id` (`document_id`),
    INDEX `idx_is_deleted` (`is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='简历文本切片';

-- ==============================================
-- 4. 面试绑定简历中间表（一场面试绑定一份简历）
-- ==============================================
DROP TABLE IF EXISTS interview_resume;
CREATE TABLE `interview_resume` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `record_id` BIGINT NOT NULL COMMENT '面试会话id interview_record.id',
    `document_id` BIGINT NOT NULL COMMENT '使用的简历文档id kb_document.id',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_record_doc` (`record_id`,`document_id`),
    INDEX `idx_record_id` (`record_id`),
    INDEX `idx_document_id` (`document_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='面试-简历绑定关系';

-- ==============================================
-- 5. 面试会话总表（一场完整面试）
-- ==============================================
DROP TABLE IF EXISTS interview_record;
CREATE TABLE `interview_record` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id` BIGINT NOT NULL COMMENT '所属用户',
    `jd_title` VARCHAR(255) DEFAULT '' COMMENT '岗位名称',
    `jd_content` TEXT DEFAULT NULL COMMENT '岗位JD文本',
    `status` TINYINT NOT NULL DEFAULT 0 COMMENT '面试状态：0进行中，1已结束',
    `question_count` INT NOT NULL DEFAULT 5 COMMENT '本场面试题目总数',
    `total_score` INT DEFAULT 0 COMMENT '本场面试综合总分',
    `interview_summary` TEXT DEFAULT NULL COMMENT '本场面试整体总结评价',
    `is_deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    `updated_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_is_deleted` (`is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='面试会话总记录';

-- ==============================================
-- 6. 面试问答明细表（每一轮AI提问+你的回答）
-- ==============================================
DROP TABLE IF EXISTS interview_chat;
CREATE TABLE `interview_chat` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `record_id` BIGINT NOT NULL COMMENT '所属面试会话id',
    `question_index` INT NOT NULL DEFAULT 0 COMMENT '题目序号，从0开始',
    `question_type` VARCHAR(20) DEFAULT 'tech' COMMENT '类型: tech/project/behavior/textbook',
    `ai_question` TEXT NOT NULL COMMENT 'AI面试提问',
    `user_answer` TEXT DEFAULT NULL COMMENT '用户回答内容',
    `single_score` INT DEFAULT 0 COMMENT '单题得分0-100',
    `standard_answer` TEXT DEFAULT NULL COMMENT '标准满分回答模板',
    `suggestion` TEXT DEFAULT NULL COMMENT '回答优化建议、不足点评',
    `is_deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (`id`),
    INDEX `idx_record_id` (`record_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='面试单轮问答记录';

-- ==============================================
-- 7. AI题库表（独立管理的面试题目）
-- ==============================================
DROP TABLE IF EXISTS question_bank;
CREATE TABLE `question_bank` (
    `id` BIGINT NOT NULL AUTO_INCREMENT COMMENT '主键ID',
    `user_id` BIGINT NOT NULL COMMENT '所属用户ID',
    `question_type` VARCHAR(20) NOT NULL COMMENT '类型: tech/project/behavior/textbook',
    `question` TEXT NOT NULL COMMENT '面试问题',
    `standard_answer` TEXT NOT NULL COMMENT '标准满分回答 STAR格式',
    `difficulty` TINYINT NOT NULL DEFAULT 1 COMMENT '难度: 1简单/2中等/3困难',
    `jd_title` VARCHAR(255) DEFAULT '' COMMENT '来源JD岗位名称',
    `jd_content` TEXT DEFAULT NULL COMMENT '来源JD内容',
    `is_deleted` TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除: 0未删, 1已删',
    `created_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (`id`),
    INDEX `idx_user_id` (`user_id`),
    INDEX `idx_question_type` (`question_type`),
    INDEX `idx_is_deleted` (`is_deleted`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci COMMENT='AI题库';
