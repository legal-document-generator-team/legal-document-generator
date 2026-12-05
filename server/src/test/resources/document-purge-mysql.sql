-- Execute without --force on a disposable empty V9 verification schema.
CREATE TEMPORARY TABLE purge_assertion (passed TINYINT NOT NULL CHECK (passed=1));
INSERT INTO purge_assertion VALUES (DATABASE() LIKE 'legal_document_purge_verify_%' AND @@port=13307);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT)=0);
SET @owner=UUID(), @manager=UUID(), @viewer=UUID(), @stranger=UUID(), @template=UUID();
SET @os=UUID(), @ms=UUID(), @vs=UUID(), @ss=UUID();
INSERT INTO USER_ACCOUNT(id,login_name,password_hash,status) VALUES
    (@owner,'purge-fixture-owner','fixture','ENABLED'),(@manager,'purge-fixture-manager','fixture','ENABLED'),
    (@viewer,'purge-fixture-viewer','fixture','ENABLED'),(@stranger,'purge-fixture-stranger','fixture','ENABLED');
INSERT INTO LOGIN_SESSION(id,user_id,token_hash) VALUES
    (@os,@owner,SHA2(@os,256)),(@ms,@manager,SHA2(@ms,256)),
    (@vs,@viewer,SHA2(@vs,256)),(@ss,@stranger,SHA2(@ss,256));
INSERT INTO TEMPLATE(id,document_type) VALUES ('purge-fixture','D01');
INSERT INTO TEMPLATE_VERSION(id,template_id,version_no,status,source,applicability,fields_json,sections_json,
                             layout_json,published_by,published_at)
VALUES (@template,'purge-fixture',1,'PUBLISHED','Fixture','Fixture',JSON_ARRAY(),JSON_ARRAY(),JSON_OBJECT(),@owner,NOW(6));

SET @source=UUID(), @target=UUID(), @pending=UUID(), @confirmed=UUID(), @rejected=UUID(), @keep=UUID();
SET @sv=UUID(), @tv=UUID(), @pv=UUID(), @cv=UUID(), @rv=UUID(), @kv=UUID(), @revision=UUID();
INSERT INTO DOCUMENT(id,created_by,title) VALUES (@source,@owner,'Fixture source'),(@target,@owner,'Fixture derivative'),
    (@pending,@owner,'Fixture pending'),(@confirmed,@owner,'Fixture confirmed'),(@rejected,@owner,'Fixture rejected'),
    (@keep,@owner,'Fixture unrelated');
INSERT INTO DOCUMENT_VERSION(id,document_id,version_no,template_version_id,status) VALUES
    (@sv,@source,1,@template,'APPROVED'),(@tv,@target,1,@template,'DRAFT'),
    (@pv,@pending,1,@template,'PENDING_REVIEW'),(@cv,@confirmed,1,@template,'CONFIRMED'),
    (@rv,@rejected,1,@template,'REJECTED'),(@kv,@keep,1,@template,'DRAFT');
INSERT INTO DOCUMENT_VERSION(id,document_id,version_no,template_version_id,status,parent_version_id)
    VALUES (@revision,@source,2,@template,'DRAFT',@sv);
INSERT INTO D01_COURT_DRAFT_SOURCE VALUES (@owner,SHA2('purge-fixture',256),@source,@sv,@template,@target,@tv);
INSERT INTO DOCUMENT_GRANT(document_id,user_id,action,active,granted_by)
VALUES (@source,@viewer,'VIEW',TRUE,@owner),(@source,@manager,'MANAGE_GRANTS',TRUE,@owner);

SET @snap=UUID(), @ai=UUID(), @retry=UUID();
INSERT INTO CONFIRMED_SNAPSHOT(id,version_id,source_revision,template_version_id,content_digest,confirmer_id,confirmed_at)
VALUES (@snap,@cv,0,@template,SHA2('fixture',256),@owner,NOW(6));
UPDATE DOCUMENT_VERSION SET current_snapshot_id=@snap WHERE id=@cv;
INSERT INTO AI_TASK(id,version_id,requester_id,session_id,snapshot_id,kind,status,idempotency_key,request_digest,
                    source_revision,model_id,deployment_id,deadline_at)
VALUES (@ai,@cv,@owner,@os,@snap,'PREVIEW','RUNNING','fixture-ai',SHA2('fixture',256),
        0,'fixture','fixture',TIMESTAMPADD(MINUTE,5,NOW(6)));
INSERT INTO AI_TASK(id,version_id,requester_id,session_id,snapshot_id,previous_task_id,kind,status,idempotency_key,
                    request_digest,source_revision,model_id,deployment_id)
VALUES (@retry,@cv,@owner,@os,@snap,@ai,'PREVIEW','QUEUED','fixture-retry',SHA2('fixture',256),0,'fixture','fixture');
UPDATE DOCUMENT_VERSION SET active_generation_task_id=@ai WHERE id=@cv;
SET @pr=UUID(), @ar=UUID(), @rr=UUID(), @event=UUID(), @request=UUID();
INSERT INTO REVIEW_TASK(id,version_id,reviewer_id,status) VALUES (@pr,@pv,@manager,'OPEN'),
    (@ar,@sv,@manager,'DECIDED'),(@rr,@rv,@manager,'DECIDED');
INSERT INTO REVIEW_DECISION(id,review_task_id,decision,opinion,decided_by,decided_at)
VALUES (UUID(),@ar,'APPROVED',NULL,@manager,NOW(6)),(UUID(),@rr,'REJECTED','Fixture',@manager,NOW(6));
INSERT INTO REVIEW_BODY(id,document_id,version_id,review_task_id,template_version_id,source_revision,
                        sections_json,content_digest,created_at)
VALUES (UUID(),@pending,@pv,@pr,@template,0,JSON_ARRAY(),SHA2('fixture',256),NOW(6)),
       (UUID(),@source,@sv,@ar,@template,0,JSON_ARRAY(),SHA2('fixture',256),NOW(6));
INSERT INTO EXPORT_EVENT(id,version_id,actor_id,request_id,status,docx_digest,requested_at,written_at)
VALUES (@event,@sv,@owner,@request,'WRITE_COMPLETED',SHA2('fixture',256),NOW(6),NOW(6));
INSERT INTO AUDIT_EVENT(id,actor_id,action,target_type,target_id,result,request_id,occurred_at,
                        document_id,version_id,export_id,export_status,docx_digest)
VALUES (UUID(),@owner,'EXPORT_STATE','EXPORT_EVENT',@event,'SUCCESS',@request,NOW(6),
        @source,@sv,@event,'WRITE_COMPLETED',SHA2('fixture',256));

START TRANSACTION;
CALL purge_document(@source,@viewer,@vs);
CALL purge_document(@source,@stranger,@ss);
CALL purge_document(@source,@owner,@vs);
CALL purge_document(@source,@manager,@ms);
CALL purge_document(@confirmed,@owner,@os);
COMMIT;
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT)=6);

-- Force a failure after dependent rows have been removed, then verify the caller's rollback.
DELIMITER $$
CREATE TRIGGER purge_fixture_force_rollback BEFORE DELETE ON DOCUMENT FOR EACH ROW
BEGIN
    IF OLD.title='Fixture pending' THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='Fixture rollback';
    END IF;
END$$
CREATE PROCEDURE purge_fixture_expect_rollback()
BEGIN
    DECLARE EXIT HANDLER FOR SQLSTATE '45000'
    BEGIN
        ROLLBACK;
        SELECT 'ROLLED_BACK' AS outcome;
    END;
    START TRANSACTION;
    CALL purge_document(@pending,@owner,@os);
    COMMIT;
END$$
DELIMITER ;
CALL purge_fixture_expect_rollback();
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM REVIEW_BODY WHERE document_id=@pending)=1);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM REVIEW_TASK WHERE id=@pr)=1);
DROP TRIGGER purge_fixture_force_rollback;
DROP PROCEDURE purge_fixture_expect_rollback;

UPDATE AI_TASK SET status='TIMED_OUT' WHERE id=@ai;
START TRANSACTION;
CALL purge_document(@target,@owner,@os);
COMMIT;
DO RELEASE_ALL_LOCKS();
START TRANSACTION;
CALL purge_document(@source,@manager,@ms);
COMMIT;
DO RELEASE_ALL_LOCKS();
START TRANSACTION;
CALL purge_document(@pending,@owner,@os);
COMMIT;
DO RELEASE_ALL_LOCKS();
START TRANSACTION;
CALL purge_document(@confirmed,@owner,@os);
COMMIT;
DO RELEASE_ALL_LOCKS();
START TRANSACTION;
CALL purge_document(@rejected,@owner,@os);
COMMIT;
DO RELEASE_ALL_LOCKS();
CALL purge_document(@source,@owner,@os);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT WHERE id=@keep)=1);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT)=1);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT_VERSION WHERE id=@kv)=1);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT_VERSION)=1);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM USER_ACCOUNT)=4);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM TEMPLATE_VERSION)=1);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT_PURGE_GUARD)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM DOCUMENT_GRANT)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM REVIEW_TASK)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM REVIEW_DECISION)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM REVIEW_BODY)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM AI_TASK)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM CONFIRMED_SNAPSHOT)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM D01_COURT_DRAFT_SOURCE)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM EXPORT_EVENT)=0);
INSERT INTO purge_assertion VALUES ((SELECT COUNT(*) FROM AUDIT_EVENT)=0);
SELECT 'PURGE_ASSERTIONS_PASSED' AS outcome;
