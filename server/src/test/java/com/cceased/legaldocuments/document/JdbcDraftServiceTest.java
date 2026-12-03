package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.DocumentVersionStatus;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JdbcDraftServiceTest {
    @Test
    void creationCommitsDocumentFirstVersionAndExactlyFourCreatorGrants() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID template = UUID.randomUUID();
            db.publishedTemplates.add(template);
            var created = db.draftService().createDocument(db.login(), template);

            assertEquals(DocumentVersionStatus.DRAFT, created.status());
            assertEquals(1, created.versionNo());
            assertEquals(0, created.revision());
            assertEquals(1, db.count("DOCUMENT"));
            assertEquals(1, db.count("DOCUMENT_VERSION"));
            assertEquals(4, db.count("DOCUMENT_GRANT"));
            assertEquals(Set.of("VIEW", "EDIT", "GENERATE", "EXPORT"), actions(db, created.documentId()));
        }
    }

    @Test
    void configuredCreatorGetsBothReviewerGrantsAndAuditForTheNewDocumentOnly() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID template = UUID.randomUUID();
            db.publishedTemplates.add(template);
            db.createPublicationSchema();
            UUID reviewer = db.newUser("synthetic-default-reviewer");
            db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
            UUID other = db.newUser("synthetic-other-creator");
            db.assignRole(other, SyntheticDatabase.INPUT_ROLE);
            var service = db.draftService(new JdbcDraftService.DefaultReviewer(db.user, reviewer));
            var configured = service.createDocument(db.login(), template);
            var unconfigured = service.createDocument(db.loginAs("synthetic-other-creator"), template);

            assertEquals(Set.of("VIEW", "REVIEW"), actions(db, configured.documentId(), reviewer));
            assertEquals(Set.of(), actions(db, unconfigured.documentId(), reviewer));
            try (var connection = db.open(); var statement = connection.prepareStatement("""
                    SELECT COUNT(*) FROM AUDIT_EVENT
                    WHERE document_id=? AND actor_id=? AND account_id=? AND action='DOCUMENT_GRANT_CHANGED'
                          AND previous_active IS NULL AND new_active
                    """)) {
                statement.setString(1, configured.documentId().toString());
                statement.setString(2, db.user.toString());
                statement.setString(3, reviewer.toString());
                try (var rows = statement.executeQuery()) {
                    assertTrue(rows.next());
                    assertEquals(2, rows.getInt(1));
                }
            }
        }
    }

    @Test
    void creationRequiresAPublishedTemplateAndAnInputRole() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var service = db.draftService();
            assertEquals(DocumentCommandException.Code.TEMPLATE_NOT_APPLICABLE,
                    assertThrows(DocumentCommandException.class,
                            () -> service.createDocument(db.login(), UUID.randomUUID())).code());
            assertEquals(0, db.count("DOCUMENT"));

            UUID template = UUID.randomUUID();
            db.publishedTemplates.add(template);
            db.newUser("synthetic-without-role");
            assertEquals(DocumentCommandException.Code.ACTION_FORBIDDEN,
                    assertThrows(DocumentCommandException.class,
                            () -> service.createDocument(db.loginAs("synthetic-without-role"), template)).code());
            assertEquals(0, db.count("DOCUMENT"));
            assertEquals(0, db.count("DOCUMENT_GRANT"));
        }
    }

    @Test
    void creationRollsBackDocumentVersionAndGrantsWhenGrantInsertFails() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID template = UUID.randomUUID();
            db.publishedTemplates.add(template);
            db.execute("ALTER TABLE DOCUMENT_GRANT ADD CONSTRAINT ck_fixture_no_export CHECK (action <> 'EXPORT')");

            assertThrows(DocumentCommandException.class, () -> db.draftService().createDocument(db.login(), template));
            assertEquals(0, db.count("DOCUMENT"));
            assertEquals(0, db.count("DOCUMENT_VERSION"));
            assertEquals(0, db.count("DOCUMENT_GRANT"));

            db.execute("ALTER TABLE DOCUMENT_GRANT DROP CONSTRAINT ck_fixture_no_export");
            var created = db.draftService().createDocument(db.login(), template);
            assertEquals(4, db.count("DOCUMENT_GRANT"));
            assertEquals(Set.of("VIEW", "EDIT", "GENERATE", "EXPORT"), actions(db, created.documentId()));
        }
    }

    @Test
    void omittedFieldsKeepValuesAndExplicitNullClearsOnlyThatField() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();

            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional facts\"}"));
            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":1,\"elements\":"
                            + "[{\"code\":\"fictional_old_1\"},{\"code\":\"fictional_old_2\"}]}"));

            var view = service.readVersion(token, created.documentId(), created.versionId());
            assertEquals("fictional facts", view.factText());
            assertEquals(2, view.elements().size());
            assertEquals(DocumentVersionStatus.DRAFT, view.status());

            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":2,\"factText\":null}"));
            view = service.readVersion(token, created.documentId(), created.versionId());
            assertNull(view.factText());
            assertEquals(2, view.elements().size());
        }
    }

    @Test
    void elementsReplaceTheWholeCollectionAndNullOrEmptyAreDistinct() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();

            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"elements\":"
                            + "[{\"code\":\"fictional_old_1\"},{\"code\":\"fictional_old_2\"}]}"));
            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":1,\"elements\":[{\"code\":\"fictional_new\"}]}"));
            var view = service.readVersion(token, created.documentId(), created.versionId());
            assertEquals(1, view.elements().size());
            assertEquals("fictional_new", view.elements().get(0).get("code").stringValue());

            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":2,\"elements\":null}"));
            assertNull(service.readVersion(token, created.documentId(), created.versionId()).elements());
            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":3,\"elements\":[]}"));
            assertEquals(0, service.readVersion(token, created.documentId(), created.versionId()).elements().size());
        }
    }

    @Test
    void sameContentSaveIncrementsRevisionAndKeepsConfirmationAndPointer() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();
            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional facts\"}"));
            var confirmed = service.confirm(token, created.documentId(), created.versionId(), 1);
            assertEquals(DocumentVersionStatus.CONFIRMED, confirmed.status());
            assertEquals(2, confirmed.revision());

            var same = service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":2,\"factText\":\"fictional facts\"}"));
            assertFalse(same.contentChanged());
            assertEquals(DocumentVersionStatus.CONFIRMED, same.status());
            assertEquals(3, same.revision());

            var view = service.readVersion(token, created.documentId(), created.versionId());
            assertEquals(DocumentVersionStatus.CONFIRMED, view.status());
            assertEquals(confirmed.snapshotId(), view.currentSnapshotId());
            assertEquals("fictional facts", service.readCurrentSnapshot(token, created.documentId(),
                    created.versionId()).factText());
        }
    }

    @Test
    void contentChangeInvalidatesTheCurrentPointerButKeepsHistoricalSnapshot() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();
            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional original\"}"));
            var confirmed = service.confirm(token, created.documentId(), created.versionId(), 1);

            var changed = service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":2,\"factText\":\"fictional changed\"}"));
            assertTrue(changed.contentChanged());
            assertEquals(DocumentVersionStatus.DRAFT, changed.status());
            assertEquals(3, changed.revision());

            var view = service.readVersion(token, created.documentId(), created.versionId());
            assertNull(view.currentSnapshotId());
            assertEquals(DocumentVersionStatus.DRAFT, view.status());
            assertEquals(1, db.count("CONFIRMED_SNAPSHOT"));
            assertEquals("fictional original",
                    service.readSnapshot(token, created.documentId(), created.versionId(), confirmed.snapshotId())
                            .factText());
            assertEquals(DocumentCommandException.Code.NOT_FOUND,
                    assertThrows(DocumentCommandException.class, () -> service.readCurrentSnapshot(token,
                            created.documentId(), created.versionId())).code());
        }
    }

    @Test
    void staleRevisionIsRejectedWithoutChangingStoredContent() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();
            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional first\"}"));

            assertEquals(DocumentCommandException.Code.REVISION_CONFLICT,
                    assertThrows(DocumentCommandException.class, () -> service.saveDraft(token,
                            created.documentId(), created.versionId(),
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional stale\"}")))
                            .code());
            var view = service.readVersion(token, created.documentId(), created.versionId());
            assertEquals("fictional first", view.factText());
            assertEquals(1, view.revision());
        }
    }

    @Test
    void manualBodyIsOnlyAcceptedForADraftDerivedFromATerminalVersion() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();

            assertEquals(DocumentCommandException.Code.INVALID_REQUEST,
                    assertThrows(DocumentCommandException.class, () -> service.saveDraft(token,
                            created.documentId(), created.versionId(),
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"manualBody\":\"fictional body\"}")))
                            .code());
            assertEquals(DocumentCommandException.Code.INVALID_REQUEST,
                    assertThrows(DocumentCommandException.class, () -> service.saveDraft(token,
                            created.documentId(), created.versionId(),
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"manualBody\":null}")))
                            .code());

            UUID parent = db.insertVersion(new SyntheticDatabase.VersionSpec(created.documentId(), 2,
                    DocumentVersionStatus.APPROVED, 4, UUID.randomUUID(), null, null, null, "fictional facts", null, null));
            UUID child = db.insertVersion(new SyntheticDatabase.VersionSpec(created.documentId(), 3,
                    DocumentVersionStatus.DRAFT, 0, UUID.randomUUID(), parent, null, null, null, null, null));
            var saved = service.saveDraft(token, created.documentId(), child,
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"manualBody\":\"fictional manual body\"}"));
            assertEquals(1, saved.revision());
            assertEquals("fictional manual body",
                    service.readVersion(token, created.documentId(), child).body());

            UUID draftParent = db.insertVersion(new SyntheticDatabase.VersionSpec(created.documentId(), 4,
                    DocumentVersionStatus.DRAFT, 0, UUID.randomUUID(), null, null, null, null, null, null));
            UUID otherChild = db.insertVersion(new SyntheticDatabase.VersionSpec(created.documentId(), 5,
                    DocumentVersionStatus.DRAFT, 0, UUID.randomUUID(), draftParent, null, null, null, null, null));
            assertEquals(DocumentCommandException.Code.INVALID_REQUEST,
                    assertThrows(DocumentCommandException.class, () -> service.saveDraft(token,
                            created.documentId(), otherChild,
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"manualBody\":\"fictional body\"}")))
                            .code());
        }
    }

    @Test
    void readsRequireCurrentViewAndExactVersionOwnership() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var first = create(db);
            var second = create(db);
            var service = db.draftService();
            assertEquals(DocumentCommandException.Code.NOT_FOUND,
                    assertThrows(DocumentCommandException.class, () -> service.readVersion(db.login(),
                            second.documentId(), first.versionId())).code());

            UUID outsider = db.newUser("synthetic-outsider");
            String outsiderToken = db.loginAs("synthetic-outsider");
            assertEquals(DocumentCommandException.Code.NOT_FOUND,
                    assertThrows(DocumentCommandException.class, () -> service.readVersion(outsiderToken,
                            first.documentId(), first.versionId())).code());
            db.grant(first.documentId(), outsider, "VIEW");
            assertEquals(first.versionId(),
                    service.readVersion(outsiderToken, first.documentId(), first.versionId()).versionId());
        }
    }

    @Test
    void terminalAndActiveGenerationVersionsCannotBeSaved() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();
            UUID terminal = db.insertVersion(SyntheticDatabase.version(created.documentId(), 2,
                    DocumentVersionStatus.APPROVED, 5));
            assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                    assertThrows(DocumentCommandException.class, () -> service.saveDraft(token,
                            created.documentId(), terminal,
                            DraftPatchParser.parse("{\"expectedRevision\":5,\"factText\":\"fictional\"}"))).code());

            UUID active = db.insertVersion(new SyntheticDatabase.VersionSpec(created.documentId(), 3,
                    DocumentVersionStatus.DRAFT, 0, UUID.randomUUID(), null, null, UUID.randomUUID(),
                    null, null, null));
            assertEquals(DocumentCommandException.Code.ACTIVE_TASK_EXISTS,
                    assertThrows(DocumentCommandException.class, () -> service.saveDraft(token,
                            created.documentId(), active,
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional\"}"))).code());
        }
    }

    @Test
    void confirmationRequiresDraftRevisionTemplateContentAndABecomesIllegalOnceConfirmed() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();

            db.contentValid = false;
            assertEquals(DocumentCommandException.Code.VALIDATION_FAILED,
                    assertThrows(DocumentCommandException.class,
                            () -> service.confirm(token, created.documentId(), created.versionId(), 0)).code());
            assertEquals(0, db.count("CONFIRMED_SNAPSHOT"));
            assertEquals(DocumentVersionStatus.DRAFT,
                    service.readVersion(token, created.documentId(), created.versionId()).status());

            db.contentValid = true;
            assertEquals(DocumentCommandException.Code.REVISION_CONFLICT,
                    assertThrows(DocumentCommandException.class,
                            () -> service.confirm(token, created.documentId(), created.versionId(), 1)).code());

            var confirmed = service.confirm(token, created.documentId(), created.versionId(), 0);
            assertEquals(DocumentVersionStatus.CONFIRMED, confirmed.status());
            assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                    assertThrows(DocumentCommandException.class, () -> service.confirm(token,
                            created.documentId(), created.versionId(), confirmed.revision())).code());
        }
    }

    @Test
    void snapshotInsertFailureRollsBackStatusRevisionAndPointer() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();
            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional facts\"}"));
            db.execute("DROP TABLE CONFIRMED_SNAPSHOT");

            assertEquals(DocumentCommandException.Code.INTERNAL_ERROR,
                    assertThrows(DocumentCommandException.class,
                            () -> service.confirm(token, created.documentId(), created.versionId(), 1)).code());
            var view = service.readVersion(token, created.documentId(), created.versionId());
            assertEquals(DocumentVersionStatus.DRAFT, view.status());
            assertEquals(1, view.revision());
            assertNull(view.currentSnapshotId());
        }
    }

    @Test
    void confirmationSnapshotsStayAppendOnlyAcrossLaterContentChanges() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();

            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional original\"}"));
            var first = service.confirm(token, created.documentId(), created.versionId(), 1);

            service.saveDraft(token, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":2,\"factText\":\"fictional revised\"}"));
            var second = service.confirm(token, created.documentId(), created.versionId(), 3);

            assertNotEquals(first.snapshotId(), second.snapshotId());
            assertEquals(2, db.count("CONFIRMED_SNAPSHOT"));

            var firstSnapshot = service.readSnapshot(token, created.documentId(), created.versionId(),
                    first.snapshotId());
            assertEquals("fictional original", firstSnapshot.factText());
            assertEquals(1, firstSnapshot.sourceRevision());

            var secondSnapshot = service.readSnapshot(token, created.documentId(), created.versionId(),
                    second.snapshotId());
            assertEquals("fictional revised", secondSnapshot.factText());
            assertEquals(3, secondSnapshot.sourceRevision());
            assertEquals(second.snapshotId(),
                    service.readVersion(token, created.documentId(), created.versionId()).currentSnapshotId());
        }
    }

    @Test
    void manualBodyParentMustBelongToTheSameDocument() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var created = create(db);
            var service = db.draftService();
            String token = db.login();

            UUID otherDocument = db.newDocument();
            UUID foreignParent = db.insertVersion(new SyntheticDatabase.VersionSpec(otherDocument, 1,
                    DocumentVersionStatus.APPROVED, 4, UUID.randomUUID(), null, null, null,
                    "fictional foreign facts", null, null));
            UUID child = db.insertVersion(new SyntheticDatabase.VersionSpec(created.documentId(), 2,
                    DocumentVersionStatus.DRAFT, 0, UUID.randomUUID(), foreignParent, null, null,
                    null, null, null));

            assertEquals(DocumentCommandException.Code.INVALID_REQUEST,
                    assertThrows(DocumentCommandException.class, () -> service.saveDraft(token,
                            created.documentId(), child,
                            DraftPatchParser.parse("{\"expectedRevision\":0,"
                                    + "\"manualBody\":\"fictional manual body\"}"))).code());
        }
    }

    private static JdbcDraftService.CreatedDocument create(SyntheticDatabase db) {
        UUID template = UUID.randomUUID();
        db.publishedTemplates.add(template);
        return db.draftService().createDocument(db.login(), template);
    }

    private static Set<String> actions(SyntheticDatabase db, UUID documentId) throws SQLException {
        return actions(db, documentId, null);
    }

    private static Set<String> actions(SyntheticDatabase db, UUID documentId, UUID userId) throws SQLException {
        Set<String> actions = new HashSet<>();
        String query = "SELECT action FROM DOCUMENT_GRANT WHERE document_id=?" + (userId == null ? "" : " AND user_id=?");
        try (Connection connection = db.open(); PreparedStatement statement = connection.prepareStatement(query)) {
            statement.setString(1, documentId.toString());
            if (userId != null) statement.setString(2, userId.toString());
            try (var result = statement.executeQuery()) {
                while (result.next()) {
                    actions.add(result.getString(1));
                }
            }
        }
        return actions;
    }
}
