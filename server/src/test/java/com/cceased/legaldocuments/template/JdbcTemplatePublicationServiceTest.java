package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.document.SyntheticDatabase;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationService.ApprovalEvidence;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationService.ApprovalPolicy;
import com.cceased.legaldocuments.template.TemplatePublicationService.PublishRequest;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

import static com.cceased.legaldocuments.document.DocumentCommandException.Code.*;
import static com.cceased.legaldocuments.template.JdbcTemplatePublicationService.configurationDigest;
import static org.junit.jupiter.api.Assertions.*;

class JdbcTemplatePublicationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-01T10:11:12.123456789Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    @Test
    void keepsPublicationClosedWithoutAnApprovedPolicyAndStillReadsInternalHistory() throws Exception {
        try (var database = new SyntheticDatabase()) {
            var boundary = new Boundary(database);
            var published = new Publication(UUID.randomUUID(), config(1), database.user, NOW);
            boundary.history = List.of(published);
            database.assignRole(database.user, SyntheticDatabase.REVIEWER_ROLE);
            UUID documentId = database.newDocument();
            for (String action : List.of("VIEW", "REVIEW", "EXPORT", "MANAGE_GRANTS")) {
                database.grant(documentId, database.user, action);
            }
            var service = JdbcTemplatePublicationService.withoutApprovalPolicy(
                    database::open, database.sessions, boundary, CLOCK);
            var request = new PublishRequest(UUID.randomUUID(), config(2));

            assertCode(UNAUTHENTICATED, () -> service.publish("X".repeat(43), request));
            assertCode(ACTION_FORBIDDEN, () -> service.publish(database.login(), request));
            assertEquals(List.of(published), service.listHistory("D01", "Case-Sensitive"));
            assertEquals(0, boundary.committedMarkers());
        }
    }

    @Test
    void checksPublicationScopeBeforeReadingEvidenceForOtherTypesOrTemplates() throws Exception {
        try (var database = new SyntheticDatabase()) {
            var boundary = new Boundary(database);
            boundary.qualified = true;
            var service = boundary.service();
            var allowed = config(1);
            String token = database.login();
            for (var other : List.of(
                    new TemplateConfiguration(allowed.templateId(), "D02", 1, allowed.source(),
                            allowed.applicability(), allowed.fields(), allowed.sections(), allowed.layout()),
                    new TemplateConfiguration("case-sensitive", "D01", 1, allowed.source(),
                            allowed.applicability(), allowed.fields(), allowed.sections(), allowed.layout()))) {
                UUID id = UUID.randomUUID();
                boundary.approval = approval(id, other);
                assertCode(ACTION_FORBIDDEN, () -> service.publish(token, new PublishRequest(id, other)));
            }
            assertEquals(0, boundary.evidenceReads);
            assertEquals(0, boundary.committedMarkers());
        }
    }

    @Test
    void rejectsAnUnavailableRegistryAndIndependentlyChecksEvidenceTypeAndTemplateId() throws Exception {
        try (var database = new SyntheticDatabase()) {
            var boundary = new Boundary(database);
            boundary.qualified = true;
            var request = new PublishRequest(UUID.randomUUID(), config(1));
            String token = database.login();
            var service = boundary.service();

            boundary.approvalReadFailure = true;
            assertCode(INTERNAL_ERROR, () -> service.publish(token, request));
            boundary.approvalReadFailure = false;
            var approved = approval(request.templateVersionId(), request.configuration());
            for (var evidence : List.of(
                    new ApprovalEvidence(approved.templateVersionId(), "D02", approved.templateId(),
                            approved.versionNo(), approved.configurationDigest(), approved.configurationReference(),
                            approved.approvedBy(), approved.approvedAt(), approved.professionalReviewReference()),
                    new ApprovalEvidence(approved.templateVersionId(), approved.documentType(), "case-sensitive",
                            approved.versionNo(), approved.configurationDigest(), approved.configurationReference(),
                            approved.approvedBy(), approved.approvedAt(), approved.professionalReviewReference()))) {
                boundary.approval = evidence;
                assertCode(ILLEGAL_STATE, () -> service.publish(token, request));
            }
            assertEquals("ApprovalEvidence[redacted]", approved.toString());
            assertEquals(0, boundary.committedMarkers());
        }
    }

    @Test
    void requiresCurrentSessionExplicitScopeAndAnApprovalForTheExactVersionAndConfiguration() throws Exception {
        try (var database = new SyntheticDatabase()) {
            var boundary = new Boundary(database);
            var service = boundary.service();
            var request = new PublishRequest(UUID.randomUUID(), config(1));
            String token = database.login();

            assertCode(UNAUTHENTICATED, () -> service.publish("X".repeat(43), request));
            assertCode(ACTION_FORBIDDEN, () -> service.publish(token, request));
            boundary.qualified = true;
            assertCode(ILLEGAL_STATE, () -> service.publish(token, request));
            boundary.approval = approval(UUID.randomUUID(), request.configuration());
            assertCode(ILLEGAL_STATE, () -> service.publish(token, request));
            boundary.approval = approval(request.templateVersionId(), config(2));
            assertCode(ILLEGAL_STATE, () -> service.publish(token, request));
            var altered = new TemplateConfiguration("Case-Sensitive", "D01", 1, "changed source", "synthetic only",
                    List.of(), List.of("first", "second"), request.configuration().layout());
            boundary.approval = approval(request.templateVersionId(), altered);
            assertCode(ILLEGAL_STATE, () -> service.publish(token, request));
            assertEquals(0, boundary.committedMarkers());

            boundary.approval = approval(request.templateVersionId(), request.configuration());
            UUID requestId = UUID.randomUUID();
            var published = service.publish(token, request, requestId);
            assertEquals(request.templateVersionId(), published.templateVersionId());
            assertEquals(request.configuration(), published.configuration());
            assertEquals(database.user, published.publishedBy());
            assertEquals(Instant.parse("2026-12-01T10:11:12.123456Z"), published.publishedAt());
            assertEquals(requestId, boundary.requestId);
            assertEquals(1, boundary.committedMarkers());

            database.sessions.logout(token);
            assertCode(UNAUTHENTICATED, () -> service.publish(token, request));
            assertEquals(1, boundary.committedMarkers());
        }
    }

    @Test
    void requiresCompleteLayoutAndBoundsTheUtf8TemplateIdentifierForPublication() throws Exception {
        try (var database = new SyntheticDatabase()) {
            var boundary = new Boundary(database);
            var service = boundary.service();
            var legacy = new TemplateConfiguration("legacy", "D01", 1, "source", "synthetic", List.of(), List.of());
            assertCode(INVALID_REQUEST, () -> service.publish("unused", new PublishRequest(UUID.randomUUID(), legacy)));
            assertCode(INVALID_REQUEST, () -> service.find("D13", "legacy", 1));
            assertCode(INVALID_REQUEST, () -> service.find("D01", "案".repeat(86), 1));
            assertCode(INVALID_REQUEST, () -> service.find("D01", " legacy", 1));
            assertCode(INVALID_REQUEST, () -> service.find("D01", "legacy", 0));
            assertCode(INVALID_REQUEST, () -> service.find(null));
            assertTrue(service.find("D01", "案".repeat(85), 1).isEmpty());
            assertEquals(0, boundary.committedMarkers());
        }
    }

    @Test
    void mapsConflictsAndRollsBackPartialWritesIfAuditCannotBeAppended() throws Exception {
        try (var database = new SyntheticDatabase()) {
            var boundary = new Boundary(database);
            var request = new PublishRequest(UUID.randomUUID(), config(1));
            boundary.qualified = true;
            boundary.approval = approval(request.templateVersionId(), request.configuration());
            String token = database.login();
            var service = boundary.service();

            boundary.conflict = true;
            assertCode(ILLEGAL_STATE, () -> service.publish(token, request));
            assertEquals(0, boundary.committedMarkers());
            boundary.conflict = false;
            boundary.auditFailure = true;
            assertCode(INTERNAL_ERROR, () -> service.publish(token, request));
            assertEquals(0, boundary.committedMarkers());
        }
    }

    @Test
    void readsHistoricalPublicationsByExactKeysAndSortsHistory() throws Exception {
        try (var database = new SyntheticDatabase()) {
            var boundary = new Boundary(database);
            var first = new Publication(UUID.randomUUID(), config(1), database.user, NOW);
            var later = new Publication(UUID.randomUUID(), config(7), database.user, NOW);
            boundary.history = List.of(later, first);
            var service = boundary.service();

            assertEquals(first, service.find(first.templateVersionId()).orElseThrow());
            assertEquals(first, service.find("D01", "Case-Sensitive", 1).orElseThrow());
            assertEquals(later, service.find("D01", "Case-Sensitive", 7).orElseThrow());
            assertTrue(service.find("D01", "case-sensitive", 1).isEmpty());
            assertTrue(service.find("D02", "Case-Sensitive", 1).isEmpty());
            assertTrue(service.find(UUID.randomUUID()).isEmpty());
            assertEquals(List.of(first, later), service.listHistory("D01", "Case-Sensitive"));
            assertTrue(service.listHistory("D01", "missing").isEmpty());
            boundary.readFailure = true;
            assertCode(INTERNAL_ERROR, () -> service.find(first.templateVersionId()));
        }
    }

    @Test
    void digestPreservesOrderedSectionsAndIgnoresHeadingObjectOrder() {
        var original = config(1);
        Map<String, String> headings = new LinkedHashMap<>();
        headings.put("second", "Second");
        headings.put("first", "First");
        var reorderedMap = new TemplateConfiguration(original.templateId(), "D01", 1, "fixture", "synthetic only",
                List.of(), original.sections(), new TemplateConfiguration.Layout("Fixture", headings));
        var reorderedSections = new TemplateConfiguration(original.templateId(), "D01", 1, "fixture",
                "synthetic only", List.of(), List.of("second", "first"), original.layout());

        assertEquals(configurationDigest(original), configurationDigest(reorderedMap));
        assertNotEquals(configurationDigest(original), configurationDigest(reorderedSections));
        assertTrue(configurationDigest(original).matches("[0-9a-f]{64}"));
    }

    private static void assertCode(DocumentCommandException.Code code, Runnable call) {
        assertEquals(code, assertThrows(DocumentCommandException.class, call::run).code());
    }

    private static TemplateConfiguration config(int versionNo) {
        return new TemplateConfiguration("Case-Sensitive", "D01", versionNo, "fixture", "synthetic only", List.of(),
                List.of("first", "second"), new TemplateConfiguration.Layout("Fixture",
                Map.of("first", "First", "second", "Second")));
    }

    private static ApprovalEvidence approval(UUID id, TemplateConfiguration config) {
        return new ApprovalEvidence(id, config.documentType(), config.templateId(), config.versionNo(),
                configurationDigest(config), "fixture-revision/path", UUID.randomUUID(), NOW, "fixture-evidence");
    }

    /** Controlled port responses. The H2 marker exists only to observe the use case transaction boundary. */
    private static final class Boundary implements TemplatePublicationStore, ApprovalPolicy {
        final SyntheticDatabase database;
        boolean qualified;
        boolean conflict;
        boolean auditFailure;
        boolean readFailure;
        boolean approvalReadFailure;
        int evidenceReads;
        ApprovalEvidence approval;
        Connection approvalConnection;
        UUID requestId;
        List<Publication> history = List.of();

        Boundary(SyntheticDatabase database) throws SQLException {
            this.database = database;
            try (var connection = database.open(); var statement = connection.createStatement()) {
                statement.execute("CREATE TABLE PUBLICATION_MARKER (id CHAR(36) PRIMARY KEY)");
            }
        }

        JdbcTemplatePublicationService service() {
            return new JdbcTemplatePublicationService(database::open, database.sessions, this, this, CLOCK);
        }

        @Override
        public boolean mayPublish(Connection connection, JdbcSessionService.Principal principal, String type, String id)
                throws SQLException {
            assertFalse(connection.getAutoCommit());
            assertEquals(database.user, principal.userId());
            approvalConnection = connection;
            return qualified && type.equals("D01") && id.equals("Case-Sensitive");
        }

        @Override
        public Optional<ApprovalEvidence> findApproval(Connection connection, UUID id) throws SQLException {
            assertSame(approvalConnection, connection);
            evidenceReads++;
            if (approvalReadFailure) {
                throw new SQLException("Synthetic evidence registry failure");
            }
            return Optional.ofNullable(approval);
        }

        @Override
        public void append(Connection connection, Publication publication, UUID requestId)
                throws SQLException, PublicationConflictException {
            assertSame(approvalConnection, connection);
            this.requestId = requestId;
            if (conflict) {
                throw new PublicationConflictException();
            }
            try (var statement = connection.prepareStatement("INSERT INTO PUBLICATION_MARKER VALUES (?)")) {
                statement.setString(1, publication.templateVersionId().toString());
                statement.executeUpdate();
            }
            if (auditFailure) {
                throw new SQLException("Synthetic audit failure");
            }
        }

        @Override
        public Optional<Publication> find(Connection connection, UUID id) throws SQLException {
            if (readFailure) {
                throw new SQLException("Synthetic read failure");
            }
            return history.stream().filter(publication -> publication.templateVersionId().equals(id)).findFirst();
        }

        @Override
        public Optional<Publication> find(Connection connection, String type, String id, int versionNo) {
            return listHistory(connection, type, id).stream()
                    .filter(publication -> publication.configuration().versionNo() == versionNo).findFirst();
        }

        @Override
        public List<Publication> listHistory(Connection connection, String type, String id) {
            return history.stream().filter(publication -> type.equals(publication.configuration().documentType())
                    && id.equals(publication.configuration().templateId())).toList();
        }

        int committedMarkers() throws SQLException {
            try (var connection = database.open(); var statement = connection.createStatement();
                 var rows = statement.executeQuery("SELECT COUNT(*) FROM PUBLICATION_MARKER")) {
                rows.next();
                return rows.getInt(1);
            }
        }
    }
}
