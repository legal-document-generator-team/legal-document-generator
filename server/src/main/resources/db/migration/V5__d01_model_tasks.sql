-- D01 task storage candidate. Deploy only in an approved project schema after review.
CREATE TABLE AI_TASK (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    requester_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    reviewer_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    snapshot_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    previous_task_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    kind VARCHAR(8) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(10) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    idempotency_key VARBINARY(128) NOT NULL,
    request_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_revision BIGINT NOT NULL,
    input_text LONGTEXT NULL,
    model_id VARCHAR(255) COLLATE utf8mb4_bin NOT NULL,
    deployment_id VARBINARY(128) NOT NULL,
    attempt_token CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    failure_code VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
    result_json JSON NULL,
    created_at TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    started_at TIMESTAMP(6) NULL,
    deadline_at TIMESTAMP(6) NULL,
    finished_at TIMESTAMP(6) NULL,
    UNIQUE KEY uq_ai_request(requester_id,kind,idempotency_key),
    UNIQUE KEY uq_ai_version_task(version_id,id),
    KEY ix_ai_active(status,deadline_at,created_at,id),
    KEY ix_ai_budget(deployment_id,started_at),
    CONSTRAINT fk_ai_version FOREIGN KEY(version_id) REFERENCES DOCUMENT_VERSION(id),
    CONSTRAINT fk_ai_requester FOREIGN KEY(requester_id) REFERENCES USER_ACCOUNT(id),
    CONSTRAINT fk_ai_session FOREIGN KEY(session_id) REFERENCES LOGIN_SESSION(id),
    CONSTRAINT fk_ai_reviewer FOREIGN KEY(reviewer_id) REFERENCES USER_ACCOUNT(id),
    CONSTRAINT fk_ai_snapshot FOREIGN KEY(version_id,snapshot_id) REFERENCES CONFIRMED_SNAPSHOT(version_id,id),
    CONSTRAINT fk_ai_previous FOREIGN KEY(version_id,previous_task_id) REFERENCES AI_TASK(version_id,id),
    CONSTRAINT ck_ai_source CHECK (source_revision>=0),
    CONSTRAINT ck_ai_kind CHECK (
        (kind='GENERATE' AND reviewer_id IS NOT NULL AND snapshot_id IS NOT NULL AND input_text IS NULL)
        OR (kind='EXTRACT' AND reviewer_id IS NULL AND snapshot_id IS NULL AND input_text IS NOT NULL
            AND previous_task_id IS NULL)),
    CONSTRAINT ck_ai_status CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED','TIMED_OUT'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

ALTER TABLE DOCUMENT_VERSION ADD CONSTRAINT fk_document_active_generation
    FOREIGN KEY(id,active_generation_task_id) REFERENCES AI_TASK(version_id,id);

-- Serialize credit reservation for each approved model deployment. No external call or account is configured here.
CREATE TABLE D01_MODEL_BUDGET (
    deployment_id VARBINARY(128) NOT NULL PRIMARY KEY,
    reserved_calls INT NOT NULL DEFAULT 0,
    CONSTRAINT ck_d01_model_budget CHECK (reserved_calls>=0)
) ENGINE=InnoDB;

-- Extend V4's typed, append-only audit while retaining all existing event restrictions.
ALTER TABLE AUDIT_EVENT
    ADD COLUMN ai_task_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD CONSTRAINT fk_audit_ai_task FOREIGN KEY(version_id,ai_task_id) REFERENCES AI_TASK(version_id,id),
    DROP CHECK ck_audit_action,
    DROP CHECK ck_audit_target_type,
    DROP CHECK ck_audit_result,
    DROP CHECK ck_audit_typed_context;

ALTER TABLE AUDIT_EVENT
    ADD CONSTRAINT ck_audit_action CHECK(action IN
        ('REVIEW_DECISION','DOCUMENT_GRANT_CHANGED','TEMPLATE_PUBLISHED','EXPORT_STATE','GENERATION_READY')),
    ADD CONSTRAINT ck_audit_target_type CHECK(target_type IN
        ('REVIEW_TASK','DOCUMENT','TEMPLATE_VERSION','EXPORT_EVENT','AI_TASK')),
    ADD CONSTRAINT ck_audit_result CHECK(result IN ('SUCCESS','FAILURE')),
    ADD CONSTRAINT ck_audit_typed_context CHECK(
        (action='REVIEW_DECISION' AND target_type='REVIEW_TASK' AND result='SUCCESS'
            AND document_id IS NOT NULL AND version_id IS NOT NULL AND review_task_id IS NOT NULL
            AND decision IS NOT NULL AND target_id=review_task_id
            AND account_id IS NULL AND grant_action IS NULL AND previous_active IS NULL AND new_active IS NULL
            AND template_version_id IS NULL AND export_id IS NULL AND export_status IS NULL
            AND docx_digest IS NULL AND failure IS NULL
            AND configuration_digest IS NULL AND evidence_reference IS NULL)
        OR (action='DOCUMENT_GRANT_CHANGED' AND target_type='DOCUMENT' AND result='SUCCESS'
            AND document_id IS NOT NULL AND target_id=document_id AND account_id IS NOT NULL
            AND grant_action IS NOT NULL AND new_active IS NOT NULL
            AND version_id IS NULL AND review_task_id IS NULL AND decision IS NULL
            AND template_version_id IS NULL AND export_id IS NULL AND export_status IS NULL
            AND docx_digest IS NULL AND failure IS NULL
            AND configuration_digest IS NULL AND evidence_reference IS NULL)
        OR (action='TEMPLATE_PUBLISHED' AND target_type='TEMPLATE_VERSION' AND result='SUCCESS'
            AND template_version_id IS NOT NULL AND target_id=template_version_id AND request_id IS NOT NULL
            AND document_id IS NULL AND version_id IS NULL AND review_task_id IS NULL AND decision IS NULL
            AND account_id IS NULL AND grant_action IS NULL AND previous_active IS NULL AND new_active IS NULL
            AND export_id IS NULL AND export_status IS NULL AND docx_digest IS NULL AND failure IS NULL
            AND configuration_digest IS NOT NULL AND CHAR_LENGTH(configuration_digest)=64)
        OR (action='EXPORT_STATE' AND target_type='EXPORT_EVENT' AND export_id IS NOT NULL
            AND target_id=export_id AND version_id IS NOT NULL AND request_id IS NOT NULL
            AND review_task_id IS NULL AND decision IS NULL AND account_id IS NULL AND grant_action IS NULL
            AND previous_active IS NULL AND new_active IS NULL AND template_version_id IS NULL
            AND export_status IS NOT NULL AND (
                (export_status='REQUESTED' AND result='SUCCESS' AND docx_digest IS NULL AND failure IS NULL)
                OR (export_status='GENERATION_FAILED' AND result='FAILURE' AND docx_digest IS NULL
                    AND failure IS NOT NULL AND failure IN ('INPUT_UNAVAILABLE','RENDER_FAILED'))
                OR (export_status IN ('FILE_READY','WRITE_COMPLETED') AND result='SUCCESS'
                    AND docx_digest IS NOT NULL AND failure IS NULL)
                OR (export_status='WRITE_FAILED' AND result='FAILURE' AND docx_digest IS NOT NULL
                    AND failure IS NOT NULL AND failure IN ('WRITE_DENIED','WRITE_CHECK_FAILED','OUTPUT_FAILED')))
            AND configuration_digest IS NULL AND evidence_reference IS NULL)
        OR (action='GENERATION_READY' AND target_type='AI_TASK' AND result='SUCCESS'
            AND document_id IS NOT NULL AND version_id IS NOT NULL AND review_task_id IS NOT NULL
            AND ai_task_id IS NOT NULL AND target_id=ai_task_id AND decision IS NULL
            AND account_id IS NULL AND grant_action IS NULL AND previous_active IS NULL AND new_active IS NULL
            AND template_version_id IS NULL AND export_id IS NULL AND export_status IS NULL
            AND docx_digest IS NULL AND failure IS NULL AND configuration_digest IS NULL
            AND evidence_reference IS NULL)),
    ADD CONSTRAINT ck_audit_ai_context CHECK (
        (action='GENERATION_READY' AND ai_task_id IS NOT NULL)
        OR (action<>'GENERATION_READY' AND ai_task_id IS NULL));
