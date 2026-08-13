-- =====================================================================
-- AI Report Analyzer - Initial Database Schema
-- MySQL 8.x / InnoDB / utf8mb4
-- =====================================================================


-- =====================================================================
-- 1. Application Users
-- =====================================================================

CREATE TABLE app_user (
    id            VARCHAR(36)  NOT NULL,
    email         VARCHAR(320) NOT NULL,
    password_hash VARCHAR(100) NOT NULL,
    display_name  VARCHAR(120) NULL,
    role          VARCHAR(20)  NOT NULL,
    enabled       BIT(1)       NOT NULL DEFAULT b'1',
    created_at    DATETIME(6)  NOT NULL,

    CONSTRAINT pk_app_user
        PRIMARY KEY (id),

    CONSTRAINT uk_app_user_email
        UNIQUE (email)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;


-- =====================================================================
-- 2. Report Documents
-- =====================================================================

CREATE TABLE report_document (
    id                VARCHAR(36)  NOT NULL,
    owner_id          VARCHAR(36)  NOT NULL,
    original_filename VARCHAR(400) NOT NULL,
    content_type      VARCHAR(150) NOT NULL,
    size_bytes        BIGINT       NOT NULL,
    content_hash      CHAR(64)     NOT NULL,
    storage_key       VARCHAR(512) NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    chunk_count       INT          NULL,
    character_count   BIGINT       NULL,
    failure_reason    TEXT         NULL,
    created_at        DATETIME(6)  NOT NULL,
    updated_at        DATETIME(6)  NOT NULL,
    version           BIGINT       NOT NULL DEFAULT 0,

    CONSTRAINT pk_report_document
        PRIMARY KEY (id),

    CONSTRAINT uk_document_owner_hash
        UNIQUE (owner_id, content_hash),

    CONSTRAINT fk_document_owner
        FOREIGN KEY (owner_id)
        REFERENCES app_user (id)
        ON DELETE CASCADE

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;


CREATE INDEX ix_document_owner_created
    ON report_document (owner_id, created_at DESC);

CREATE INDEX ix_document_status
    ON report_document (status);


-- =====================================================================
-- 3. Document Summary
-- =====================================================================

CREATE TABLE document_summary (
    id                VARCHAR(36)  NOT NULL,
    document_id       VARCHAR(36)  NOT NULL,
    owner_id          VARCHAR(36)  NOT NULL,
    model_name        VARCHAR(120) NOT NULL,
    headline          VARCHAR(500) NULL,
    executive_summary TEXT         NOT NULL,
    chunks_considered INT          NULL,
    created_at        DATETIME(6)  NOT NULL,

    CONSTRAINT pk_document_summary
        PRIMARY KEY (id),

    CONSTRAINT fk_summary_document
        FOREIGN KEY (document_id)
        REFERENCES report_document (id)
        ON DELETE CASCADE,

    CONSTRAINT fk_summary_owner
        FOREIGN KEY (owner_id)
        REFERENCES app_user (id)
        ON DELETE CASCADE

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;


CREATE INDEX ix_summary_document
    ON document_summary (document_id, created_at DESC);

CREATE INDEX ix_summary_owner
    ON document_summary (owner_id);


-- =====================================================================
-- 4. Document Summary Findings
-- =====================================================================

CREATE TABLE document_summary_finding (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    summary_id VARCHAR(36)  NOT NULL,
    finding    VARCHAR(1000) NULL,

    CONSTRAINT pk_finding
        PRIMARY KEY (id),

    CONSTRAINT fk_finding_summary
        FOREIGN KEY (summary_id)
        REFERENCES document_summary (id)
        ON DELETE CASCADE

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;


CREATE INDEX ix_finding_summary
    ON document_summary_finding (summary_id);


-- =====================================================================
-- 5. Document Summary Risks
-- =====================================================================

CREATE TABLE document_summary_risk (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    summary_id VARCHAR(36)  NOT NULL,
    risk       VARCHAR(1000) NULL,

    CONSTRAINT pk_risk
        PRIMARY KEY (id),

    CONSTRAINT fk_risk_summary
        FOREIGN KEY (summary_id)
        REFERENCES document_summary (id)
        ON DELETE CASCADE

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;


CREATE INDEX ix_risk_summary
    ON document_summary_risk (summary_id);


-- =====================================================================
-- 6. Document Summary Actions
-- =====================================================================

CREATE TABLE document_summary_action (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    summary_id VARCHAR(36)  NOT NULL,
    action     VARCHAR(1000) NULL,

    CONSTRAINT pk_action
        PRIMARY KEY (id),

    CONSTRAINT fk_action_summary
        FOREIGN KEY (summary_id)
        REFERENCES document_summary (id)
        ON DELETE CASCADE

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;


CREATE INDEX ix_action_summary
    ON document_summary_action (summary_id);


-- =====================================================================
-- 7. Chat Conversations
-- =====================================================================

CREATE TABLE chat_conversation (
    id              VARCHAR(36)  NOT NULL,
    owner_id        VARCHAR(36)  NOT NULL,
    document_id     VARCHAR(36)  NULL,
    title           VARCHAR(300) NOT NULL,
    created_at      DATETIME(6)  NOT NULL,
    last_message_at DATETIME(6)  NOT NULL,

    CONSTRAINT pk_chat_conversation
        PRIMARY KEY (id),

    CONSTRAINT fk_conversation_owner
        FOREIGN KEY (owner_id)
        REFERENCES app_user (id)
        ON DELETE CASCADE,

    CONSTRAINT fk_conversation_document
        FOREIGN KEY (document_id)
        REFERENCES report_document (id)
        ON DELETE SET NULL

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;


CREATE INDEX ix_conversation_owner
    ON chat_conversation (owner_id, last_message_at DESC);

CREATE INDEX ix_conversation_document
    ON chat_conversation (document_id);


-- =====================================================================
-- 8. Spring AI JDBC Chat Memory
-- =====================================================================

CREATE TABLE IF NOT EXISTS SPRING_AI_CHAT_MEMORY (
    conversation_id VARCHAR(36) NOT NULL,
    content         TEXT        NOT NULL,
    type            ENUM ('USER', 'ASSISTANT', 'SYSTEM', 'TOOL') NOT NULL,
    timestamp       TIMESTAMP   NOT NULL,
    sequence_id     BIGINT      NOT NULL,

    INDEX SPRING_AI_CHAT_MEMORY_CONVERSATION_ID_TIMESTAMP_IDX
        (conversation_id, timestamp),

    INDEX SPRING_AI_CHAT_MEMORY_CONVERSATION_ID_SEQUENCE_ID_IDX
        (conversation_id, sequence_id)

) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;