-- MVP-3: retain the existing generation path and allow reviewer-free preview tasks.
ALTER TABLE AI_TASK
    DROP CHECK ck_ai_kind,
    ADD CONSTRAINT ck_ai_kind CHECK (
        (kind='GENERATE' AND reviewer_id IS NOT NULL AND snapshot_id IS NOT NULL AND input_text IS NULL)
        OR (kind='PREVIEW' AND reviewer_id IS NULL AND snapshot_id IS NOT NULL AND input_text IS NULL)
        OR (kind='EXTRACT' AND reviewer_id IS NULL AND snapshot_id IS NULL AND input_text IS NOT NULL
            AND previous_task_id IS NULL)
    );

ALTER TABLE DOCUMENT_VERSION ADD COLUMN draft_sections_json JSON NULL,
    ADD CONSTRAINT ck_version_draft_sections CHECK
        (draft_sections_json IS NULL OR JSON_TYPE(draft_sections_json) = 'OBJECT');
