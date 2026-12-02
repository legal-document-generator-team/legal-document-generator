-- T07-D01: freeze the same-version review body at submission.
-- Follows shared V5__d01_model_tasks.sql; this file does not replace or edit V5.
-- Write with REVIEW_TASK in one application transaction. Historical rows are not backfilled.

CREATE TABLE REVIEW_BODY (
    id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    review_task_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    template_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_revision BIGINT NOT NULL,
    sections_json LONGTEXT NOT NULL,
    content_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    created_at TIMESTAMP(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uq_review_body_task UNIQUE (review_task_id),
    CONSTRAINT ck_review_body_revision CHECK (source_revision >= 0),
    CONSTRAINT ck_review_body_sections CHECK
        (JSON_VALID(sections_json) AND JSON_TYPE(sections_json) = 'ARRAY'),
    CONSTRAINT fk_review_body_version FOREIGN KEY (document_id,version_id)
        REFERENCES DOCUMENT_VERSION(document_id,id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_review_body_template FOREIGN KEY (version_id,template_version_id)
        REFERENCES DOCUMENT_VERSION(id,template_version_id) ON UPDATE RESTRICT ON DELETE RESTRICT,
    CONSTRAINT fk_review_body_task FOREIGN KEY (review_task_id,version_id)
        REFERENCES REVIEW_TASK(id,version_id) ON UPDATE RESTRICT ON DELETE RESTRICT
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin;

-- The reviewer-visible body is fixed at submission; later edits must create a new version.
CREATE TRIGGER trg_review_body_no_update BEFORE UPDATE ON REVIEW_BODY
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Review bodies are append-only';

CREATE TRIGGER trg_review_body_no_delete BEFORE DELETE ON REVIEW_BODY
    FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Review bodies are append-only';
