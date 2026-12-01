-- Frozen T14/T16-D01 v1.0. Forward-only candidate: deployment requires scoped approval.
-- Before deployment, reject any DOCUMENT_VERSION whose template UUID has no genuine
-- published mapping. Never fabricate publication rows or clean old fixture data to pass.

CREATE TABLE TEMPLATE (
    id VARBINARY(255) NOT NULL PRIMARY KEY,
    document_type CHAR(3) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    CONSTRAINT ck_template_type CHECK (document_type IN
        ('D01','D02','D03','D04','D05','D06','D07','D08','D09','D10','D11','D12'))
) ENGINE=InnoDB;

CREATE TABLE TEMPLATE_VERSION (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    template_id VARBINARY(255) NOT NULL,
    version_no INT NOT NULL,
    status VARCHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source TEXT NOT NULL,
    applicability TEXT NOT NULL,
    fields_json JSON NOT NULL,
    sections_json JSON NOT NULL,
    layout_json JSON NOT NULL,
    published_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    published_at TIMESTAMP(6) NOT NULL,
    CONSTRAINT uq_template_publication UNIQUE(template_id,version_no),
    CONSTRAINT ck_template_version_number CHECK(version_no>0),
    CONSTRAINT ck_template_published CHECK(status='PUBLISHED'),
    CONSTRAINT ck_template_fields CHECK(JSON_TYPE(fields_json)='ARRAY'),
    CONSTRAINT ck_template_sections CHECK(JSON_TYPE(sections_json)='ARRAY'),
    CONSTRAINT ck_template_layout CHECK(JSON_TYPE(layout_json)='OBJECT'),
    CONSTRAINT fk_template_version_template FOREIGN KEY(template_id) REFERENCES TEMPLATE(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_template_publisher FOREIGN KEY(published_by) REFERENCES USER_ACCOUNT(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

ALTER TABLE DOCUMENT_VERSION ADD CONSTRAINT fk_document_published_template
    FOREIGN KEY(template_version_id) REFERENCES TEMPLATE_VERSION(id)
    ON DELETE RESTRICT ON UPDATE RESTRICT;

CREATE TABLE EXPORT_EVENT (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL PRIMARY KEY,
    version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    actor_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    docx_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    requested_at TIMESTAMP(6) NOT NULL,
    written_at TIMESTAMP(6) NULL,
    failure VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NULL,
    CONSTRAINT uq_export_request UNIQUE(request_id),
    CONSTRAINT uq_export_audit_identity UNIQUE(id,version_id,actor_id,request_id),
    KEY ix_export_version_time(version_id,requested_at,id),
    CONSTRAINT fk_export_version FOREIGN KEY(version_id) REFERENCES DOCUMENT_VERSION(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT fk_export_actor FOREIGN KEY(actor_id) REFERENCES USER_ACCOUNT(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    CONSTRAINT ck_export_digest CHECK(docx_digest IS NULL OR
        (CHAR_LENGTH(docx_digest)=64 AND REGEXP_LIKE(docx_digest,'^[0-9a-f]{64}$','c'))),
    CONSTRAINT ck_export_state CHECK(
        (status='REQUESTED' AND docx_digest IS NULL AND written_at IS NULL AND failure IS NULL)
        OR (status='GENERATION_FAILED' AND docx_digest IS NULL AND written_at IS NULL
            AND failure IS NOT NULL AND failure IN ('INPUT_UNAVAILABLE','RENDER_FAILED'))
        OR (status='FILE_READY' AND docx_digest IS NOT NULL AND written_at IS NULL AND failure IS NULL)
        OR (status='WRITE_COMPLETED' AND docx_digest IS NOT NULL AND written_at IS NOT NULL AND failure IS NULL)
        OR (status='WRITE_FAILED' AND docx_digest IS NOT NULL AND failure IS NOT NULL
            AND ((failure='OUTPUT_FAILED' AND written_at IS NOT NULL)
                OR (failure IN ('WRITE_DENIED','WRITE_CHECK_FAILED') AND written_at IS NULL))))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- Extend V3 in place, retaining its rows, foreign keys and append-only guards.
ALTER TABLE AUDIT_EVENT
    DROP CHECK ck_audit_action,
    DROP CHECK ck_audit_target_type,
    DROP CHECK ck_audit_result,
    DROP CHECK ck_audit_typed_context,
    DROP FOREIGN KEY fk_audit_document,
    DROP FOREIGN KEY fk_audit_version_document,
    MODIFY document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD template_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD export_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD export_status VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD docx_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD failure VARCHAR(24) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD configuration_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD evidence_reference VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD CONSTRAINT fk_audit_publication FOREIGN KEY(template_version_id) REFERENCES TEMPLATE_VERSION(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    ADD CONSTRAINT fk_audit_export FOREIGN KEY(export_id,version_id,actor_id,request_id)
        REFERENCES EXPORT_EVENT(id,version_id,actor_id,request_id)
        ON DELETE RESTRICT ON UPDATE RESTRICT,
    ADD CONSTRAINT ck_audit_action CHECK(action IN
        ('REVIEW_DECISION','DOCUMENT_GRANT_CHANGED','TEMPLATE_PUBLISHED','EXPORT_STATE')),
    ADD CONSTRAINT ck_audit_target_type CHECK(target_type IN
        ('REVIEW_TASK','DOCUMENT','TEMPLATE_VERSION','EXPORT_EVENT')),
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
            AND configuration_digest IS NULL AND evidence_reference IS NULL)),
    ADD CONSTRAINT ck_audit_publication_digest CHECK(configuration_digest IS NULL OR
        (CHAR_LENGTH(configuration_digest)=64 AND REGEXP_LIKE(configuration_digest,'^[0-9a-f]{64}$','c'))),
    ADD CONSTRAINT ck_audit_export_digest CHECK(docx_digest IS NULL OR
        (CHAR_LENGTH(docx_digest)=64 AND REGEXP_LIKE(docx_digest,'^[0-9a-f]{64}$','c')));

-- MySQL 8.4 rejects reusing a constraint name dropped earlier in the same ALTER TABLE.
-- Restore the two V3 foreign keys in separate statements, after document_id became nullable.
ALTER TABLE AUDIT_EVENT
    ADD CONSTRAINT fk_audit_document FOREIGN KEY(document_id) REFERENCES DOCUMENT(id)
        ON DELETE RESTRICT ON UPDATE RESTRICT;

ALTER TABLE AUDIT_EVENT
    ADD CONSTRAINT fk_audit_version_document FOREIGN KEY(document_id,version_id)
        REFERENCES DOCUMENT_VERSION(document_id,id) ON DELETE RESTRICT ON UPDATE RESTRICT;

CREATE TRIGGER trg_template_fixed_update BEFORE UPDATE ON TEMPLATE FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Template identity is immutable';
CREATE TRIGGER trg_template_fixed_delete BEFORE DELETE ON TEMPLATE FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Template identity is immutable';
CREATE TRIGGER trg_publication_no_update BEFORE UPDATE ON TEMPLATE_VERSION FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Publications are append-only';
CREATE TRIGGER trg_publication_no_delete BEFORE DELETE ON TEMPLATE_VERSION FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Publications are append-only';
CREATE TRIGGER trg_export_no_delete BEFORE DELETE ON EXPORT_EVENT FOR EACH ROW
    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Export attempts cannot be deleted';

DELIMITER //
CREATE TRIGGER trg_export_transition BEFORE UPDATE ON EXPORT_EVENT FOR EACH ROW
BEGIN
    IF NOT (NEW.id <=> OLD.id) OR NOT (NEW.version_id <=> OLD.version_id)
        OR NOT (NEW.actor_id <=> OLD.actor_id) OR NOT (NEW.request_id <=> OLD.request_id)
        OR NOT (NEW.requested_at <=> OLD.requested_at)
        OR NOT ((OLD.status='REQUESTED' AND NEW.status IN ('GENERATION_FAILED','FILE_READY'))
            OR (OLD.status='FILE_READY' AND NEW.status IN ('WRITE_COMPLETED','WRITE_FAILED')))
        OR (OLD.status='FILE_READY' AND NOT (NEW.docx_digest <=> OLD.docx_digest)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Invalid export transition';
    END IF;
END//
DELIMITER ;
