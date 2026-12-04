-- Optional application display metadata. Existing documents retain their original contents.
ALTER TABLE DOCUMENT ADD COLUMN title VARCHAR(80) NULL;

-- Provenance and retry protection for copying an approved legacy version to a new court draft.
CREATE TABLE D01_COURT_DRAFT_SOURCE (
    creator_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    key_digest CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    source_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    target_template_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    target_document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    target_version_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    PRIMARY KEY (creator_id,key_digest),
    CONSTRAINT uq_d01_court_draft_target UNIQUE (target_document_id),
    CONSTRAINT fk_d01_court_draft_creator FOREIGN KEY (creator_id) REFERENCES USER_ACCOUNT(id),
    CONSTRAINT fk_d01_court_original FOREIGN KEY (source_document_id,source_version_id)
        REFERENCES DOCUMENT_VERSION(document_id,id),
    CONSTRAINT fk_d01_court_target FOREIGN KEY (target_document_id,target_version_id)
        REFERENCES DOCUMENT_VERSION(document_id,id),
    CONSTRAINT fk_d01_court_target_template FOREIGN KEY (target_version_id,target_template_id)
        REFERENCES DOCUMENT_VERSION(id,template_version_id)
) ENGINE=InnoDB;
