-- REVIEW CANDIDATE ONLY. NOT APPROVED, NOT EXECUTED, NOT A DEPLOYMENT INSTRUCTION.
-- Requires the reviewed V1 and V2 candidates in a separately approved project schema.
-- First typed audit slice: successful review decisions and document-grant changes ONLY.
-- Does not claim to implement login failures, reassignment, template, generation or export audit.
-- No free-form metadata, document text, review opinion, password, token, key or raw error column.
-- This table must be appended inside the SAME Connection/transaction as the protected write.

CREATE TABLE AUDIT_EVENT (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    action VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    target_type VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    target_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    result VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    occurred_at TIMESTAMP(6) NOT NULL,
    document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    review_task_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    decision VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
    account_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    grant_action VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    previous_active BOOLEAN NULL,
    new_active BOOLEAN NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    KEY ix_audit_actor_time (actor_id,occurred_at,id),
    KEY ix_audit_document_time (document_id,occurred_at,id),
    KEY ix_audit_target_time (target_type,target_id,occurred_at,id),
    KEY ix_audit_request (request_id),
    CONSTRAINT ck_audit_action CHECK (action IN ('REVIEW_DECISION','DOCUMENT_GRANT_CHANGED')),
    CONSTRAINT ck_audit_target_type CHECK (target_type IN ('REVIEW_TASK','DOCUMENT')),
    CONSTRAINT ck_audit_result CHECK (result = 'SUCCESS'),
    CONSTRAINT ck_audit_decision CHECK (decision IS NULL OR decision IN ('APPROVED','REJECTED')),
    CONSTRAINT ck_audit_grant_action CHECK
        (grant_action IS NULL OR grant_action IN ('VIEW','EDIT','GENERATE','REVIEW','EXPORT','MANAGE_GRANTS')),
    CONSTRAINT ck_audit_previous_active CHECK (previous_active IS NULL OR previous_active IN (0,1)),
    CONSTRAINT ck_audit_new_active CHECK (new_active IS NULL OR new_active IN (0,1)),
    CONSTRAINT ck_audit_typed_context CHECK (
        (action = 'REVIEW_DECISION' AND target_type = 'REVIEW_TASK'
            AND version_id IS NOT NULL AND review_task_id IS NOT NULL AND decision IS NOT NULL
            AND target_id = review_task_id
            AND account_id IS NULL AND grant_action IS NULL AND previous_active IS NULL AND new_active IS NULL)
        OR
        (action = 'DOCUMENT_GRANT_CHANGED' AND target_type = 'DOCUMENT'
            AND target_id = document_id
            AND account_id IS NOT NULL AND grant_action IS NOT NULL AND new_active IS NOT NULL
            AND version_id IS NULL AND review_task_id IS NULL AND decision IS NULL)
    ),
    CONSTRAINT fk_audit_actor FOREIGN KEY (actor_id)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_audit_document FOREIGN KEY (document_id)
        REFERENCES DOCUMENT(id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_audit_version_document FOREIGN KEY (document_id,version_id)
        REFERENCES DOCUMENT_VERSION(document_id,id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_audit_review_version FOREIGN KEY (review_task_id,version_id)
        REFERENCES REVIEW_TASK(id,version_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_audit_grant_account FOREIGN KEY (account_id)
        REFERENCES USER_ACCOUNT(id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- ReviewAudit.Event in PR #26 has no requestId: persist SQL NULL, never invent correlation.
-- Add a reviewed context handoff before claiming HTTP request-to-audit correlation is complete.
-- Append-only guard also protects data when a schema-level DML grant includes UPDATE/DELETE.
CREATE TRIGGER trg_audit_event_no_update BEFORE UPDATE ON AUDIT_EVENT
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Audit events are append-only';

CREATE TRIGGER trg_audit_event_no_delete BEFORE DELETE ON AUDIT_EVENT
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Audit events are append-only';
