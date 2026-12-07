-- A non-null revision distinguishes a compact-form copy from an approved legacy reference.
ALTER TABLE D01_COURT_DRAFT_SOURCE ADD COLUMN source_revision BIGINT NULL;
