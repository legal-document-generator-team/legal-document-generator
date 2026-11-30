-- Explicitly approved verification schema only; not a production document migration.
CREATE TABLE DOCUMENT (
 id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY,
 created_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 FOREIGN KEY (created_by) REFERENCES USER_ACCOUNT(id)
) ENGINE=InnoDB;
CREATE TABLE DOCUMENT_GRANT (
 document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 user_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 action VARCHAR(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 active BOOLEAN NOT NULL,
 granted_by CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
 PRIMARY KEY(document_id,user_id,action),
 FOREIGN KEY(document_id) REFERENCES DOCUMENT(id),
 FOREIGN KEY(user_id) REFERENCES USER_ACCOUNT(id),
 FOREIGN KEY(granted_by) REFERENCES USER_ACCOUNT(id)
) ENGINE=InnoDB;
