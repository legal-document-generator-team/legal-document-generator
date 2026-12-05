-- Transaction ownership stays with the authenticated JDBC caller.
-- Only the routine definer has write access to DOCUMENT_PURGE_GUARD.
CREATE TABLE DOCUMENT_PURGE_GUARD (
    connection_id BIGINT UNSIGNED PRIMARY KEY,
    document_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL
) ENGINE=InnoDB;

DELIMITER $$
DROP TRIGGER trg_audit_event_no_delete$$
CREATE TRIGGER trg_audit_event_no_delete BEFORE DELETE ON AUDIT_EVENT FOR EACH ROW
BEGIN
    IF NOT EXISTS (SELECT 1 FROM DOCUMENT_PURGE_GUARD
        WHERE connection_id=CONNECTION_ID() AND document_id=OLD.document_id) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business history is immutable outside permanent deletion';
    END IF;
END$$

DROP TRIGGER trg_confirmed_snapshot_no_delete$$
CREATE TRIGGER trg_confirmed_snapshot_no_delete BEFORE DELETE ON CONFIRMED_SNAPSHOT FOR EACH ROW
BEGIN
    IF NOT EXISTS (SELECT 1 FROM DOCUMENT_PURGE_GUARD
        WHERE connection_id=CONNECTION_ID() AND document_id=(SELECT document_id FROM DOCUMENT_VERSION WHERE id=OLD.version_id)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business history is immutable outside permanent deletion';
    END IF;
END$$

DROP TRIGGER trg_review_body_no_delete$$
CREATE TRIGGER trg_review_body_no_delete BEFORE DELETE ON REVIEW_BODY FOR EACH ROW
BEGIN
    IF NOT EXISTS (SELECT 1 FROM DOCUMENT_PURGE_GUARD
        WHERE connection_id=CONNECTION_ID() AND document_id=OLD.document_id) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business history is immutable outside permanent deletion';
    END IF;
END$$

DROP TRIGGER trg_export_no_delete$$
CREATE TRIGGER trg_export_no_delete BEFORE DELETE ON EXPORT_EVENT FOR EACH ROW
BEGIN
    IF NOT EXISTS (SELECT 1 FROM DOCUMENT_PURGE_GUARD
        WHERE connection_id=CONNECTION_ID() AND document_id=(SELECT document_id FROM DOCUMENT_VERSION WHERE id=OLD.version_id)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Business history is immutable outside permanent deletion';
    END IF;
END$$

CREATE PROCEDURE purge_document(
    IN target CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    IN actor CHAR(36) CHARACTER SET ascii COLLATE ascii_bin,
    IN session_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin
)
SQL SECURITY DEFINER
document_purge_scope: BEGIN
    DECLARE owner_id CHAR(36);
    DECLARE has_view BOOLEAN DEFAULT FALSE;
    DECLARE has_manage BOOLEAN DEFAULT FALSE;
    DECLARE lock_name VARCHAR(64);
    DECLARE acquired INT DEFAULT 0;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        IF acquired = 1 THEN DO RELEASE_LOCK(lock_name); END IF;
        RESIGNAL;
    END;

    IF NOT EXISTS (
        SELECT 1 FROM LOGIN_SESSION s JOIN USER_ACCOUNT u ON u.id=s.user_id
        WHERE s.id=session_id AND u.id=actor AND u.status='ENABLED'
          AND s.revoked_at IS NULL AND (s.expires_at IS NULL OR s.expires_at>CURRENT_TIMESTAMP(6))
    ) THEN
        SELECT 'UNAUTHENTICATED' AS outcome;
        LEAVE document_purge_scope;
    END IF;

    SELECT created_by INTO owner_id FROM DOCUMENT WHERE id=target FOR UPDATE;
    IF owner_id IS NULL THEN
        SELECT 'NOT_FOUND' AS outcome;
        LEAVE document_purge_scope;
    END IF;
    SELECT COALESCE(MAX(action='VIEW'),0), COALESCE(MAX(action='MANAGE_GRANTS'),0)
        INTO has_view,has_manage FROM DOCUMENT_GRANT
        WHERE document_id=target AND user_id=actor AND active FOR UPDATE;
    IF owner_id<>actor AND NOT has_manage THEN
        SELECT IF(has_view,'ACTION_FORBIDDEN','NOT_FOUND') AS outcome;
        LEAVE document_purge_scope;
    END IF;
    IF EXISTS (SELECT 1 FROM D01_COURT_DRAFT_SOURCE WHERE source_document_id=target FOR UPDATE) THEN
        SELECT 'DOCUMENT_HAS_DERIVATIVES' AS outcome;
        LEAVE document_purge_scope;
    END IF;
    IF EXISTS (
        SELECT 1 FROM AI_TASK a JOIN DOCUMENT_VERSION v ON v.id=a.version_id
        WHERE v.document_id=target AND a.status='RUNNING'
          AND (a.deadline_at IS NULL OR a.deadline_at>CURRENT_TIMESTAMP(6)) FOR UPDATE
    ) THEN
        SELECT 'DOCUMENT_BUSY' AS outcome;
        LEAVE document_purge_scope;
    END IF;

    SET lock_name=CONCAT('ldg-export:',LEFT(SHA2(DATABASE(),256),12),':',target);
    SELECT GET_LOCK(lock_name,0) INTO acquired;
    IF acquired IS NULL OR acquired<>1 THEN
        SELECT 'DOCUMENT_BUSY' AS outcome;
        LEAVE document_purge_scope;
    END IF;

    INSERT INTO DOCUMENT_PURGE_GUARD(connection_id,document_id) VALUES (CONNECTION_ID(),target);

    DELETE FROM AUDIT_EVENT WHERE document_id=target;
    DELETE e FROM EXPORT_EVENT e JOIN DOCUMENT_VERSION v ON v.id=e.version_id WHERE v.document_id=target;
    DELETE FROM REVIEW_BODY WHERE document_id=target;
    DELETE d FROM REVIEW_DECISION d JOIN REVIEW_TASK t ON t.id=d.review_task_id
        JOIN DOCUMENT_VERSION v ON v.id=t.version_id WHERE v.document_id=target;
    DELETE t FROM REVIEW_TASK t JOIN DOCUMENT_VERSION v ON v.id=t.version_id WHERE v.document_id=target;
    DELETE FROM D01_COURT_DRAFT_SOURCE WHERE target_document_id=target;

    UPDATE DOCUMENT_VERSION SET current_snapshot_id=NULL,active_generation_task_id=NULL,parent_version_id=NULL
        WHERE document_id=target;
    UPDATE AI_TASK a JOIN DOCUMENT_VERSION v ON v.id=a.version_id
        SET a.previous_task_id=NULL WHERE v.document_id=target AND a.previous_task_id IS NOT NULL;
    DELETE a FROM AI_TASK a JOIN DOCUMENT_VERSION v ON v.id=a.version_id WHERE v.document_id=target;
    DELETE s FROM CONFIRMED_SNAPSHOT s JOIN DOCUMENT_VERSION v ON v.id=s.version_id WHERE v.document_id=target;
    DELETE FROM DOCUMENT_VERSION WHERE document_id=target;
    DELETE FROM DOCUMENT_GRANT WHERE document_id=target;
    DELETE FROM DOCUMENT WHERE id=target;

    DELETE FROM DOCUMENT_PURGE_GUARD WHERE connection_id=CONNECTION_ID();
    -- JDBC closes the connection after commit or rollback, which releases the export lock.
    SELECT 'DELETED' AS outcome;
END$$
DELIMITER ;
