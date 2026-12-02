package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.SyntheticDatabase;
import com.cceased.legaldocuments.document.SyntheticDatabase.VersionSpec;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * X01-X05 mock/contract evidence for the formal D01 export adapter (frozen contract §4/§7).
 * Uses the existing H2 {@link SyntheticDatabase} and fictional structured content only; this is
 * component evidence, not real MySQL acceptance.
 */
class JdbcD01ExportVersionsTest {
    private static final String TITLE = "title";
    private static final String FACTS = "facts";
    private static final List<String> SECTIONS = List.of(TITLE, FACTS);

    @Test
    void x01ReadsOnlyTheSameVersionApproval() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID v1 = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.decide(v1, ReviewDecisionValue.APPROVED);
            UUID v2 = fixture.version(2, DocumentVersionStatus.PENDING_REVIEW, "v2");

            var target1 = fixture.adapter.readTarget(fixture.connection(), fixture.documentId, v1);
            assertNotNull(target1);
            assertTrue(target1.authorization().approved());
            assertEquals(v1, target1.authorization().approvedDecisionVersionId());
            assertEquals(1, target1.versionNo());
            assertEquals(fixture.templateId, target1.templateVersionId());

            var target2 = fixture.adapter.readTarget(fixture.connection(), fixture.documentId, v2);
            assertNotNull(target2);
            assertFalse(target2.authorization().approved());
            assertNull(target2.authorization().approvedDecisionVersionId());
        }
    }

    @Test
    void x01RejectedV2NeverBorrowsV1Approval() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID v1 = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.decide(v1, ReviewDecisionValue.APPROVED);
            UUID v2 = fixture.version(2, DocumentVersionStatus.REJECTED, "v2");
            fixture.decide(v2, ReviewDecisionValue.REJECTED);

            var target2 = fixture.adapter.readTarget(fixture.connection(), fixture.documentId, v2);
            assertNotNull(target2);
            assertFalse(target2.authorization().approved());
            assertNull(target2.authorization().approvedDecisionVersionId());
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, v2));
        }
    }

    @Test
    void x02ReadsTheExactVersionEvenAfterAnotherVersionIsApproved() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID v1 = fixture.version(1, DocumentVersionStatus.APPROVED, "original-v1");
            fixture.decide(v1, ReviewDecisionValue.APPROVED);
            UUID v2 = fixture.version(2, DocumentVersionStatus.APPROVED, "approved-v2");
            fixture.decide(v2, ReviewDecisionValue.APPROVED);

            var content1 = fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, v1);
            assertEquals(fixture.documentId, content1.documentId());
            assertEquals(v1, content1.versionId());
            assertEquals(1, content1.versionNo());
            assertEquals(fixture.templateId, content1.templateVersionId());
            assertEquals("original-v1", content1.sections().get(FACTS));

            var content2 = fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, v2);
            assertEquals("approved-v2", content2.sections().get(FACTS));
        }
    }

    @Test
    void x03WrongDocumentWrongTypeAndMissingBodyFailClosed() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID v1 = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.decide(v1, ReviewDecisionValue.APPROVED);

            UUID otherDocument = db.newDocument();
            assertNull(fixture.adapter.readTarget(fixture.connection(), otherDocument, v1));
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.BODY_NOT_FOUND,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), otherDocument, v1));

            UUID wrongTypeVersion = fixture.version(3, DocumentVersionStatus.APPROVED, "v3",
                    fixture.templateVersion("D02", SECTIONS));
            fixture.decide(wrongTypeVersion, ReviewDecisionValue.APPROVED);
            assertNull(fixture.adapter.readTarget(fixture.connection(), fixture.documentId, wrongTypeVersion));
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId,
                            wrongTypeVersion));
        }
    }

    @Test
    void productionExportRefusesApprovedVersionWithoutFrozenReviewBody() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.decide(version, ReviewDecisionValue.APPROVED);

            var production = fixture.productionAdapter();
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.BODY_NOT_FOUND,
                    () -> production.readApprovedContent(fixture.connection(), fixture.documentId, version));
        }
    }

    @Test
    void x03MissingBodyWithoutContentFailsAsBodyNotFound() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = db.insertVersion(new VersionSpec(fixture.documentId, 1,
                    DocumentVersionStatus.APPROVED, 6, fixture.templateId, null, null, null, null, null, null));
            fixture.decide(version, ReviewDecisionValue.APPROVED);

            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.BODY_NOT_FOUND,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version));
        }
    }

    @Test
    void x03MissingSameVersionDecisionAndWrongAssociationFailClosed() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID v1 = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            UUID v2 = fixture.version(2, DocumentVersionStatus.APPROVED, "v2");
            // The only approval belongs to v2; v1 must not borrow it.
            fixture.decide(v2, ReviewDecisionValue.APPROVED);

            var target1 = fixture.adapter.readTarget(fixture.connection(), fixture.documentId, v1);
            assertNotNull(target1);
            assertTrue(target1.authorization().approved());
            assertNull(target1.authorization().approvedDecisionVersionId());
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, v1));
        }
    }

    @Test
    void x03TemplateBindingMismatchAndLossySectionsFailClosed() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.decide(version, ReviewDecisionValue.APPROVED);
            // Snapshot claims another template row: binding is untrustworthy.
            UUID snapshotId = db.insertSnapshot(version, UUID.randomUUID(), 5, null,
                    elements("snap", "snap"), null, db.user);
            fixture.setState(version, snapshotId);

            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version));

            UUID lossy = db.insertVersion(new VersionSpec(fixture.documentId, 2, DocumentVersionStatus.APPROVED,
                    6, fixture.templateId, null, null, null, null, "[{\"code\":\"x\"}]", null));
            fixture.decide(lossy, ReviewDecisionValue.APPROVED);
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, lossy));
        }
    }

    @Test
    void x03DatabaseFailureIsNotReportedAsMissingResource() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.decide(version, ReviewDecisionValue.APPROVED);

            Connection closed = db.open();
            closed.close();
            assertThrows(SQLException.class,
                    () -> fixture.adapter.readTarget(closed, fixture.documentId, version));
            assertThrows(SQLException.class,
                    () -> fixture.adapter.readApprovedContent(closed, fixture.documentId, version));
        }
    }

    @Test
    void x04TargetProjectionNeverReadsOrProjectsContent() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            // Unmappable structured content would fail readApprovedContent, but must not affect
            // the metadata-only target projections used before and after rendering.
            UUID version = db.insertVersion(new VersionSpec(fixture.documentId, 1, DocumentVersionStatus.APPROVED,
                    6, fixture.templateId, null, null, null, null, "[{\"code\":\"x\"}]", null));
            fixture.decide(version, ReviewDecisionValue.APPROVED);

            var first = fixture.adapter.readTarget(fixture.connection(), fixture.documentId, version);
            var second = fixture.adapter.readTarget(fixture.connection(), fixture.documentId, version);
            assertNotNull(first);
            assertNotNull(second);
            assertEquals(first.authorization().approvedDecisionVersionId(),
                    second.authorization().approvedDecisionVersionId());
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version));
        }
    }

    @Test
    void x05ManualSnapshotPathUsesTheSameReviewedContent() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = fixture.version(1, DocumentVersionStatus.APPROVED, "manual-body");
            UUID snapshotId = db.insertSnapshot(version, fixture.templateId, 5, null,
                    elements("manual-body-title", "manual-body"), null, db.user);
            fixture.setState(version, snapshotId);
            fixture.decide(version, ReviewDecisionValue.APPROVED);

            var content = fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version);
            assertEquals("manual-body-title", content.sections().get(TITLE));
            assertEquals("manual-body", content.sections().get(FACTS));
        }
    }

    @Test
    void x05GenerationInputSnapshotIsNeverSubstitutedForTheReviewedResult() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = fixture.version(1, DocumentVersionStatus.APPROVED, "generated-result");
            // The pointer still holds the confirmation snapshot of the generation *input*.
            UUID inputSnapshot = db.insertSnapshot(version, fixture.templateId, 5, null,
                    elements("input-title", "input-facts"), null, db.user);
            fixture.setState(version, inputSnapshot);
            fixture.decide(version, ReviewDecisionValue.APPROVED);

            var content = fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version);
            assertEquals("generated-result", content.sections().get(FACTS));
            assertNotEquals("input-facts", content.sections().get(FACTS));
        }
    }

    @Test
    void x05SnapshotPointerWithoutRowIsAVersionMismatch() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.setState(version, UUID.randomUUID());
            fixture.decide(version, ReviewDecisionValue.APPROVED);

            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version));
        }
    }

    private static void assertThrowsApproved(JdbcD01ExportVersions.ContentFailure expected,
                                             org.junit.jupiter.api.function.Executable call) {
        var failure = assertThrows(D01ExportVersions.ApprovedContentException.class, call);
        assertEquals(expected, failure.failure());
    }

    private static String elements(String title, String facts) {
        return "[{\"section\":\"" + TITLE + "\",\"value\":\"" + title + "\"},"
                + "{\"section\":\"" + FACTS + "\",\"value\":\"" + facts + "\"}]";
    }

    private static final class Fixture {
        private final SyntheticDatabase db;
        private final UUID documentId;
        private final UUID templateId;
        private final Map<UUID, JdbcD01ExportVersions.PublishedTemplate> templates = new java.util.HashMap<>();
        private final JdbcD01ExportVersions adapter;

        private Fixture(SyntheticDatabase db) throws SQLException {
            this.db = db;
            this.documentId = db.newDocument();
            this.templateId = templateVersion("D01", SECTIONS);
            this.adapter = new JdbcD01ExportVersions(
                    (connection, id) -> Optional.ofNullable(templates.get(id)));
        }

        private JdbcD01ExportVersions productionAdapter() {
            return new JdbcD01ExportVersions(
                    (connection, id) -> Optional.ofNullable(templates.get(id)),
                    new com.cceased.legaldocuments.review.JdbcReviewBodyStore());
        }

        private UUID templateVersion(String documentType, List<String> sections) {
            UUID id = UUID.randomUUID();
            templates.put(id, new JdbcD01ExportVersions.PublishedTemplate(documentType, sections));
            return id;
        }

        private UUID version(int versionNo, DocumentVersionStatus status, String facts) throws SQLException {
            return version(versionNo, status, facts, templateId);
        }

        private UUID version(int versionNo, DocumentVersionStatus status, String facts, UUID templateVersionId)
                throws SQLException {
            return db.insertVersion(new VersionSpec(documentId, versionNo, status, 6, templateVersionId,
                    null, null, null, null, elements(facts + "-title", facts), null));
        }

        private void decide(UUID versionId, ReviewDecisionValue decision) throws SQLException {
            db.insertDecision(versionId, decision, decision == ReviewDecisionValue.REJECTED ? "fictional reason" : null,
                    db.user);
        }

        private void setState(UUID versionId, UUID currentSnapshotId) throws SQLException {
            try (Connection connection = db.open();
                 var statement = connection.prepareStatement(
                         "UPDATE DOCUMENT_VERSION SET current_snapshot_id=? WHERE id=?")) {
                statement.setString(1, currentSnapshotId.toString());
                statement.setString(2, versionId.toString());
                statement.executeUpdate();
            }
        }

        private Connection connection() throws SQLException {
            return db.open();
        }
    }
}
