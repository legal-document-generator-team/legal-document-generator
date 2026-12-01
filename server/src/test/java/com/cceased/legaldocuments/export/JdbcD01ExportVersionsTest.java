package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.SyntheticDatabase;
import com.cceased.legaldocuments.document.SyntheticDatabase.VersionSpec;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.io.IOException;
import java.io.InputStream;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * X01-X05 contract evidence for the formal D01 export adapter (frozen contract §4/§7).
 *
 * <p>Uses the authoritative six-section D01 sample
 * {@code templates/D01-civil-complaint-v1.json} and the existing H2 {@link SyntheticDatabase}.
 * Content is fictional. Text equality between a snapshot and a version row is only a fixture
 * characteristic; the adapter never treats it as proof of origin. Real MySQL acceptance is not
 * claimed here.</p>
 */
class JdbcD01ExportVersionsTest {
    private static final TemplateConfiguration OFFICIAL = loadOfficial();
    private static final List<String> SECTIONS = OFFICIAL.sections();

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
            fixture.attachMatchingSnapshot(v2, "v2");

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
            fixture.attachMatchingSnapshot(v1, "original-v1");
            UUID v2 = fixture.version(2, DocumentVersionStatus.APPROVED, "approved-v2");
            fixture.decide(v2, ReviewDecisionValue.APPROVED);
            fixture.attachMatchingSnapshot(v2, "approved-v2");

            var content1 = fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, v1);
            assertEquals(fixture.documentId, content1.documentId());
            assertEquals(v1, content1.versionId());
            assertEquals(1, content1.versionNo());
            assertEquals(fixture.templateId, content1.templateVersionId());
            assertEquals(SECTIONS.size(), content1.sections().size());
            assertEquals(new java.util.LinkedHashSet<>(SECTIONS), content1.sections().keySet());
            assertEquals("original-v1-facts", content1.sections().get("facts"));

            var content2 = fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, v2);
            assertEquals("approved-v2-facts", content2.sections().get("facts"));
        }
    }

    @Test
    void x03WrongDocumentWrongVersionWrongTypeAndMissingBodyFailClosed() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID v1 = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.decide(v1, ReviewDecisionValue.APPROVED);
            fixture.attachMatchingSnapshot(v1, "v1");

            UUID otherDocument = db.newDocument();
            assertNull(fixture.adapter.readTarget(fixture.connection(), otherDocument, v1));
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.BODY_NOT_FOUND,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), otherDocument, v1));

            UUID absentVersion = UUID.randomUUID();
            assertNull(fixture.adapter.readTarget(fixture.connection(), fixture.documentId, absentVersion));
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.BODY_NOT_FOUND,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId,
                            absentVersion));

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
    void x03MissingBodyWithoutContentFailsAsBodyNotFound() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = db.insertVersion(new VersionSpec(fixture.documentId, 1,
                    DocumentVersionStatus.APPROVED, 6, fixture.templateId, null, null, null, null, null, null));
            fixture.decide(version, ReviewDecisionValue.APPROVED);
            UUID snapshotId = db.insertSnapshot(version, fixture.templateId, 5, null, null, null, db.user);
            fixture.setState(version, snapshotId);

            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.BODY_NOT_FOUND,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version));
        }
    }

    @Test
    void x03MissingSameVersionDecisionAndWrongAssociationFailClosed() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID v1 = fixture.version(1, DocumentVersionStatus.APPROVED, "v1");
            fixture.attachMatchingSnapshot(v1, "v1");
            UUID v2 = fixture.version(2, DocumentVersionStatus.APPROVED, "v2");
            fixture.attachMatchingSnapshot(v2, "v2");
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
                    elements("v1"), null, db.user);
            fixture.setState(version, snapshotId);

            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version));

            UUID lossy = db.insertVersion(new VersionSpec(fixture.documentId, 2, DocumentVersionStatus.APPROVED,
                    6, fixture.templateId, null, null, null, null, "[{\"code\":\"x\"}]", null));
            fixture.decide(lossy, ReviewDecisionValue.APPROVED);
            UUID lossySnapshot = db.insertSnapshot(lossy, fixture.templateId, 5, null,
                    "[{\"code\":\"x\"}]", null, db.user);
            fixture.setState(lossy, lossySnapshot);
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
            fixture.attachMatchingSnapshot(version, "v1");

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
            fixture.decide(version, ReviewDecisionValue.APPROVED);
            fixture.attachMatchingSnapshot(version, "manual-body");

            var content = fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version);
            assertEquals("manual-body-facts", content.sections().get("facts"));
            assertEquals("manual-body-signature", content.sections().get("signature"));
        }
    }

    @Test
    void x05UnexplainedGenerationResultIsRefused() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID version = fixture.version(1, DocumentVersionStatus.APPROVED, "generated-result");
            fixture.decide(version, ReviewDecisionValue.APPROVED);
            // The pointer holds the generation *input* snapshot, whose body differs. Without a
            // persisted generation-origin marker the adapter refuses instead of substituting it.
            UUID inputSnapshot = db.insertSnapshot(version, fixture.templateId, 5, null,
                    elements("input"), null, db.user);
            fixture.setState(version, inputSnapshot);

            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, version));
        }
    }

    @Test
    void x05ActiveGenerationAndUnprovenSnapshotOriginAreRefused() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = new Fixture(db);
            UUID active = db.insertVersion(new VersionSpec(fixture.documentId, 1, DocumentVersionStatus.APPROVED,
                    6, fixture.templateId, null, null, UUID.randomUUID(), null, elements("active"), null));
            fixture.decide(active, ReviewDecisionValue.APPROVED);
            UUID activeSnapshot = db.insertSnapshot(active, fixture.templateId, 5, null,
                    elements("active"), null, db.user);
            fixture.setState(active, activeSnapshot);
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, active));

            UUID noSnapshot = fixture.version(2, DocumentVersionStatus.APPROVED, "no-snapshot");
            fixture.decide(noSnapshot, ReviewDecisionValue.APPROVED);
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, noSnapshot));

            UUID dangling = fixture.version(3, DocumentVersionStatus.APPROVED, "dangling");
            fixture.decide(dangling, ReviewDecisionValue.APPROVED);
            fixture.setState(dangling, UUID.randomUUID());
            assertThrowsApproved(JdbcD01ExportVersions.ContentFailure.VERSION_MISMATCH,
                    () -> fixture.adapter.readApprovedContent(fixture.connection(), fixture.documentId, dangling));
        }
    }

    private static void assertThrowsApproved(JdbcD01ExportVersions.ContentFailure expected,
                                             org.junit.jupiter.api.function.Executable call) {
        var failure = assertThrows(D01ExportVersions.ApprovedContentException.class, call);
        assertEquals(expected, failure.failure());
    }

    private static String elements(String label) {
        StringBuilder json = new StringBuilder("[");
        for (int index = 0; index < SECTIONS.size(); index++) {
            if (index > 0) {
                json.append(',');
            }
            json.append("{\"section\":\"").append(SECTIONS.get(index))
                    .append("\",\"value\":\"").append(label).append('-').append(SECTIONS.get(index))
                    .append("\"}");
        }
        return json.append(']').toString();
    }

    private static TemplateConfiguration loadOfficial() {
        try (InputStream input = JdbcD01ExportVersionsTest.class
                .getResourceAsStream("/templates/D01-civil-complaint-v1.json")) {
            assertNotNull(input, "authoritative D01 sample must be on the classpath");
            return new TemplateConfigLoader().load(input);
        } catch (IOException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static TemplateConfiguration publishable(String documentType, List<String> sections) {
        Map<String, String> headings = new LinkedHashMap<>();
        sections.forEach(section -> headings.put(section, section));
        TemplateConfiguration.Layout layout = new TemplateConfiguration.Layout("D01 title", headings);
        if (OFFICIAL.documentType().equals(documentType) && OFFICIAL.sections().equals(sections)) {
            return new TemplateConfiguration(OFFICIAL.templateId(), documentType, OFFICIAL.versionNo(),
                    OFFICIAL.source(), OFFICIAL.applicability(), OFFICIAL.fields(), sections, layout);
        }
        return new TemplateConfiguration("d02-sample", documentType, 1, "SRS", "applicable",
                List.of(new TemplateConfiguration.Field("plaintiff", true)), sections, layout);
    }

    private static final class Fixture {
        private final SyntheticDatabase db;
        private final UUID documentId;
        private final UUID templateId;
        private final Map<UUID, Publication> templates = new java.util.HashMap<>();
        private final JdbcD01ExportVersions adapter;

        private Fixture(SyntheticDatabase db) throws SQLException {
            this.db = db;
            this.documentId = db.newDocument();
            this.templateId = templateVersion("D01", SECTIONS);
            this.adapter = new JdbcD01ExportVersions(new TemplatePublicationStore() {
                @Override
                public void append(Connection connection, Publication publication, UUID requestId) {
                    throw new UnsupportedOperationException("not used by read adapter");
                }

                @Override
                public Optional<Publication> find(Connection connection, UUID id) {
                    return Optional.ofNullable(templates.get(id));
                }

                @Override
                public Optional<Publication> find(Connection connection, String documentType, String id,
                                                  int versionNo) {
                    throw new UnsupportedOperationException("not used by read adapter");
                }

                @Override
                public List<Publication> listHistory(Connection connection, String documentType, String id) {
                    throw new UnsupportedOperationException("not used by read adapter");
                }
            });
        }

        private UUID templateVersion(String documentType, List<String> sections) {
            UUID id = UUID.randomUUID();
            templates.put(id, new Publication(id, publishable(documentType, sections), db.user,
                    Instant.parse("2026-01-01T00:00:00Z")));
            return id;
        }

        private UUID version(int versionNo, DocumentVersionStatus status, String label) throws SQLException {
            return version(versionNo, status, label, templateId);
        }

        private UUID version(int versionNo, DocumentVersionStatus status, String label, UUID templateVersionId)
                throws SQLException {
            return db.insertVersion(new VersionSpec(documentId, versionNo, status, 6, templateVersionId,
                    null, null, null, null, elements(label), null));
        }

        private void attachMatchingSnapshot(UUID versionId, String label) throws SQLException {
            UUID snapshotId = db.insertSnapshot(versionId, templateId, 5, null, elements(label), null, db.user);
            setState(versionId, snapshotId);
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
