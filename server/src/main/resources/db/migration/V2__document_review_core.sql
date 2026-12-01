-- REVIEW CANDIDATE ONLY. NOT APPROVED, NOT EXECUTED, NOT A DEPLOYMENT INSTRUCTION.
-- Basis: main 656b33ab4f115ae09e81d3df6573b516e160a0fd and PR #26 e85791b.
-- Requires immutable V1__auth_core.sql in a separately approved EMPTY business schema.
-- Never apply over the old verification DOCUMENT/DOCUMENT_GRANT fixtures.
-- DDL may commit implicitly. Review schema, backup, privileges and recovery separately.
-- Only the existing D01 JDBC slice is represented. No fabricated TEMPLATE_VERSION/AI_TASK.

CREATE TABLE DOCUMENT (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY ix_document_creator (created_by,created_at,id),
    CONSTRAINT fk_document_creator FOREIGN KEY (created_by)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- document_type is intentionally absent: PR #26 INSERT supplies only id/created_by.
-- Type resolution through the bound template remains an explicit handoff to the template owner.
CREATE TABLE DOCUMENT_GRANT (
    document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    action VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    active BOOLEAN NOT NULL,
    granted_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (document_id,user_id,action),
    KEY ix_document_grant_user (user_id,active,document_id),
    CONSTRAINT ck_document_grant_action CHECK
        (action IN ('VIEW','EDIT','GENERATE','REVIEW','EXPORT','MANAGE_GRANTS')),
    CONSTRAINT ck_document_grant_active CHECK (active IN (0,1)),
    CONSTRAINT fk_document_grant_document FOREIGN KEY (document_id)
        REFERENCES DOCUMENT(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_document_grant_user FOREIGN KEY (user_id)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_document_grant_actor FOREIGN KEY (granted_by)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE DOCUMENT_VERSION (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version_no INT NOT NULL,
    parent_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    template_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    revision BIGINT NOT NULL DEFAULT 0,
    fact_text LONGTEXT NULL,
    elements_json LONGTEXT NULL,
    manual_body LONGTEXT NULL,
    current_snapshot_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    active_generation_task_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_document_version_number UNIQUE (document_id,version_no),
    CONSTRAINT uq_document_version_owner UNIQUE (document_id,id),
    CONSTRAINT uq_document_version_template UNIQUE (id,template_version_id),
    CONSTRAINT ck_document_version_number CHECK (version_no > 0),
    CONSTRAINT ck_document_version_revision CHECK (revision >= 0),
    CONSTRAINT ck_document_version_status CHECK
        (status IN ('DRAFT','CONFIRMED','PENDING_REVIEW','APPROVED','REJECTED')),
    CONSTRAINT ck_document_version_parent CHECK (parent_version_id IS NULL OR parent_version_id <> id),
    CONSTRAINT ck_document_version_elements CHECK
        (CASE WHEN elements_json IS NULL THEN TRUE
              WHEN JSON_VALID(elements_json) THEN JSON_TYPE(elements_json) = 'ARRAY'
              ELSE FALSE END = TRUE),
    CONSTRAINT fk_document_version_document FOREIGN KEY (document_id)
        REFERENCES DOCUMENT(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_document_version_parent FOREIGN KEY (document_id,parent_version_id)
        REFERENCES DOCUMENT_VERSION(document_id,id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- template_version_id has no FK until the template owner supplies a reviewed physical contract.
-- active_generation_task_id has no FK until the task owner supplies AI_TASK and attempt semantics.
-- No global UNIQUE(version_id) on snapshots: one editable version may have many immutable confirmations.
-- LONGTEXT preserves stored JSON characters; a JSON column could normalize object ordering and
-- invalidate the current DocumentContentDigest input. JSON validity/type is checked separately.
CREATE TABLE CONFIRMED_SNAPSHOT (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_revision BIGINT NOT NULL,
    fact_text LONGTEXT NULL,
    elements_json LONGTEXT NULL,
    manual_body LONGTEXT NULL,
    template_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    content_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    confirmer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    confirmed_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_confirmed_snapshot_version UNIQUE (version_id,id),
    KEY ix_confirmed_snapshot_history (version_id,confirmed_at,id),
    CONSTRAINT ck_confirmed_snapshot_revision CHECK (source_revision >= 0),
    CONSTRAINT ck_confirmed_snapshot_elements CHECK
        (CASE WHEN elements_json IS NULL THEN TRUE
              WHEN JSON_VALID(elements_json) THEN JSON_TYPE(elements_json) = 'ARRAY'
              ELSE FALSE END = TRUE),
    CONSTRAINT fk_confirmed_snapshot_version_template FOREIGN KEY (version_id,template_version_id)
        REFERENCES DOCUMENT_VERSION(id,template_version_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_confirmed_snapshot_confirmer FOREIGN KEY (confirmer_id)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- The circular reference is added after both tables exist. Insert version with NULL pointer,
-- append snapshot, then set pointer in the SAME caller transaction. Cross-version pointers fail.
ALTER TABLE DOCUMENT_VERSION ADD CONSTRAINT fk_document_version_current_snapshot
    FOREIGN KEY (id,current_snapshot_id) REFERENCES CONFIRMED_SNAPSHOT(version_id,id)
    ON UPDATE RESTRICT ON DELETE RESTRICT;

-- UNIQUE(version_id) follows the CURRENT approved one-review-task-per-version contract.
-- A rejected/approved version is revised by deriving a NEW version and new review task.
-- Reopening the SAME version for another review would require a new reviewed contract;
-- do not silently remove this key, overwrite old decisions or invent REVIEW_ROUND here.
CREATE TABLE REVIEW_TASK (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reviewer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_review_task_version UNIQUE (version_id),
    CONSTRAINT uq_review_task_owner UNIQUE (id,version_id),
    KEY ix_review_task_assignee (reviewer_id,status,created_at,id),
    CONSTRAINT ck_review_task_status CHECK (status IN ('OPEN','DECIDED')),
    CONSTRAINT fk_review_task_version FOREIGN KEY (version_id)
        REFERENCES DOCUMENT_VERSION(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_review_task_reviewer FOREIGN KEY (reviewer_id)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

CREATE TABLE REVIEW_DECISION (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    review_task_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    decision VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    opinion LONGTEXT NULL,
    decided_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    decided_at TIMESTAMP(6) NOT NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_review_decision_task UNIQUE (review_task_id),
    CONSTRAINT ck_review_decision_value CHECK (decision IN ('APPROVED','REJECTED')),
    CONSTRAINT ck_review_decision_reason CHECK
        (decision <> 'REJECTED' OR (opinion IS NOT NULL AND REGEXP_LIKE(opinion,'[^[:space:]]'))),
    CONSTRAINT fk_review_decision_task FOREIGN KEY (review_task_id)
        REFERENCES REVIEW_TASK(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_review_decision_actor FOREIGN KEY (decided_by)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- Single-statement trigger bodies: no client DELIMITER command is needed.
-- Normal app/test DML cannot change historical snapshots. DDL-capable administrators remain trusted.
CREATE TRIGGER trg_confirmed_snapshot_no_update BEFORE UPDATE ON CONFIRMED_SNAPSHOT
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Confirmation snapshots are append-only';

CREATE TRIGGER trg_confirmed_snapshot_no_delete BEFORE DELETE ON CONFIRMED_SNAPSHOT
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Confirmation snapshots are append-only';
