package com.cceased.legaldocuments.review;

import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.document.DocumentVersionStatus;
import com.cceased.legaldocuments.document.DraftPatchParser;
import com.cceased.legaldocuments.document.JdbcDocumentStore;
import com.cceased.legaldocuments.document.SyntheticDatabase;
import com.cceased.legaldocuments.export.JdbcD01ExportVersions;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;

import static org.junit.jupiter.api.Assertions.*;

class JdbcReviewServiceTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    @Test
    void assignedEligibleReviewerApprovesAndRecordsDecisionStateAndAudit() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            var audit = new CapturingAudit();
            var service = db.reviewService(audit);

            var result = service.decide(setup.reviewerToken, setup.taskId, 5,
                    ReviewDecisionValue.APPROVED, "fictional approval");

            assertEquals(setup.taskId, result.reviewTaskId());
            assertEquals(DocumentVersionStatus.APPROVED, result.status());
            assertEquals(6, result.revision());
            var task = service.readTask(setup.reviewerToken, setup.taskId);
            assertEquals(ReviewTaskStatus.DECIDED, task.taskStatus());
            assertEquals(DocumentVersionStatus.APPROVED, task.versionStatus());
            assertEquals(ReviewDecisionValue.APPROVED, task.decision().decision());
            assertEquals("fictional approval", task.decision().opinion());
            assertEquals(setup.reviewer, task.decision().decidedBy());
            assertEquals(1, audit.events.size());
            assertEquals("APPROVED", audit.events.get(0).decision());
            assertEquals("SUCCESS", audit.events.get(0).outcome());
            assertFalse(audit.events.get(0).toString().contains("fictional"));
            assertEquals(1, count(db, "REVIEW_DECISION"));
            assertEquals("fictional review body", db.draftService().readVersion(setup.reviewerToken,
                    setup.documentId, setup.versionId).factText());
        }
    }

    @Test
    void unassignedReviewerIsForbiddenEvenWithRoleAndGrants() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            UUID other = db.newUser("synthetic-other-reviewer");
            db.assignRole(other, SyntheticDatabase.REVIEWER_ROLE);
            db.grant(setup.documentId, other, "VIEW");
            db.grant(setup.documentId, other, "REVIEW");
            String otherToken = db.loginAs("synthetic-other-reviewer");

            var service = db.reviewService(new CapturingAudit());
            assertEquals(DocumentCommandException.Code.ACTION_FORBIDDEN,
                    assertThrows(DocumentCommandException.class, () -> service.decide(otherToken,
                            setup.taskId, 5, ReviewDecisionValue.APPROVED, null)).code());
            assertEquals(0, count(db, "REVIEW_DECISION"));
            assertEquals(ReviewTaskStatus.OPEN, taskStatus(db, setup.taskId));
        }
    }

    @Test
    void missingReviewGrantAndDisabledAccountAreRejected() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            var service = db.reviewService(new CapturingAudit());
            disableGrant(db, setup.documentId, setup.reviewer, "REVIEW");
            assertEquals(DocumentCommandException.Code.ACTION_FORBIDDEN,
                    assertThrows(DocumentCommandException.class, () -> service.decide(setup.reviewerToken,
                            setup.taskId, 5, ReviewDecisionValue.APPROVED, null)).code());
            assertEquals(0, count(db, "REVIEW_DECISION"));

            enableGrant(db, setup.documentId, setup.reviewer, "REVIEW");
            db.sessions.setAccountEnabled(setup.reviewer, false);
            assertEquals(DocumentCommandException.Code.UNAUTHENTICATED,
                    assertThrows(DocumentCommandException.class, () -> service.decide(setup.reviewerToken,
                            setup.taskId, 5, ReviewDecisionValue.APPROVED, null)).code());
            assertEquals(0, count(db, "REVIEW_DECISION"));
        }
    }

    @Test
    void rejectionRequiresANonBlankOpinionAndWritesNothingOtherwise() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            var service = db.reviewService(new CapturingAudit());
            for (String opinion : new String[]{null, "", "   "}) {
                assertEquals(DocumentCommandException.Code.REJECTION_REASON_REQUIRED,
                        assertThrows(DocumentCommandException.class, () -> service.decide(setup.reviewerToken,
                                setup.taskId, 5, ReviewDecisionValue.REJECTED, opinion)).code());
            }
            assertEquals(0, count(db, "REVIEW_DECISION"));
            assertEquals(ReviewTaskStatus.OPEN, taskStatus(db, setup.taskId));
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, versionState(db, setup.versionId).status());
            assertEquals(5, versionState(db, setup.versionId).revision());
        }
    }

    @Test
    void staleRevisionAndDuplicateDecisionAreRejected() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            var service = db.reviewService(new CapturingAudit());
            assertEquals(DocumentCommandException.Code.REVISION_CONFLICT,
                    assertThrows(DocumentCommandException.class, () -> service.decide(setup.reviewerToken,
                            setup.taskId, 4, ReviewDecisionValue.APPROVED, null)).code());
            assertEquals(0, count(db, "REVIEW_DECISION"));

            service.decide(setup.reviewerToken, setup.taskId, 5, ReviewDecisionValue.APPROVED, null);
            assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                    assertThrows(DocumentCommandException.class, () -> service.decide(setup.reviewerToken,
                            setup.taskId, 6, ReviewDecisionValue.REJECTED, "fictional late rejection")).code());
            assertEquals(1, count(db, "REVIEW_DECISION"));
            assertEquals(DocumentVersionStatus.APPROVED, versionState(db, setup.versionId).status());
        }
    }

    @Test
    void rejectionPersistsTheOpinionAndVersionStateAtomically() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            var audit = new CapturingAudit();
            var service = db.reviewService(audit);
            var result = service.decide(setup.reviewerToken, setup.taskId, 5,
                    ReviewDecisionValue.REJECTED, "fictional reason to revise facts");

            assertEquals(DocumentVersionStatus.REJECTED, result.status());
            assertEquals(6, result.revision());
            var task = service.readTask(setup.reviewerToken, setup.taskId);
            assertEquals(ReviewDecisionValue.REJECTED, task.decision().decision());
            assertEquals("fictional reason to revise facts", task.decision().opinion());
            assertEquals(1, audit.events.size());
            assertEquals("REJECTED", audit.events.get(0).decision());
            assertEquals(1, count(db, "REVIEW_DECISION"));
        }
    }

    @Test
    void auditFailureRollsBackDecisionTaskAndVersionState() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            var audit = new CapturingAudit();
            audit.fail = true;
            var service = db.reviewService(audit);

            assertEquals(DocumentCommandException.Code.INTERNAL_ERROR,
                    assertThrows(DocumentCommandException.class, () -> service.decide(setup.reviewerToken,
                            setup.taskId, 5, ReviewDecisionValue.APPROVED, null)).code());
            assertEquals(0, count(db, "REVIEW_DECISION"));
            assertEquals(ReviewTaskStatus.OPEN, taskStatus(db, setup.taskId));
            var state = versionState(db, setup.versionId);
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, state.status());
            assertEquals(5, state.revision());
            assertTrue(audit.events.isEmpty());
        }
    }

    @Test
    void reviewerWithoutAnyDocumentVisibilityGetsNotFound() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            UUID outsider = db.newUser("synthetic-reviewer-outsider");
            db.assignRole(outsider, SyntheticDatabase.REVIEWER_ROLE);
            String outsiderToken = db.loginAs("synthetic-reviewer-outsider");
            var service = db.reviewService(new CapturingAudit());
            assertEquals(DocumentCommandException.Code.NOT_FOUND,
                    assertThrows(DocumentCommandException.class, () -> service.decide(outsiderToken,
                            setup.taskId, 5, ReviewDecisionValue.APPROVED, null)).code());
            assertEquals(0, count(db, "REVIEW_DECISION"));
        }
    }

    @Test
    void concurrentDecisionsProduceAtMostOneEffectiveDecision() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var setup = setup(db, ReviewTaskStatus.OPEN);
            var audit = new CapturingAudit();
            var service = db.reviewService(audit);
            List<Object> results = runTogether(
                    () -> service.decide(setup.reviewerToken, setup.taskId, 5,
                            ReviewDecisionValue.APPROVED, "fictional approval"),
                    () -> service.decide(setup.reviewerToken, setup.taskId, 5,
                            ReviewDecisionValue.REJECTED, "fictional rejection"));

            List<JdbcReviewService.DecisionResult> successes = results.stream()
                    .filter(JdbcReviewService.DecisionResult.class::isInstance)
                    .map(JdbcReviewService.DecisionResult.class::cast).toList();
            assertEquals(1, successes.size());
            assertEquals(1, results.stream().filter(DocumentCommandException.class::isInstance).count());
            assertEquals(1, count(db, "REVIEW_DECISION"));
            assertEquals(1, audit.events.size());
            var state = versionState(db, setup.versionId);
            assertEquals(successes.get(0).status(), state.status());
            assertEquals(6, state.revision());
            assertEquals(ReviewTaskStatus.DECIDED, taskStatus(db, setup.taskId));
        }
    }

    @Test
    void submitForReviewMovesAConfirmedSnapshotToPendingReviewWithOneTask() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID template = UUID.randomUUID();
            db.publishedTemplates.add(template);
            var draft = db.draftService();
            String creator = db.login();
            var created = draft.createDocument(creator, template);
            UUID reviewer = db.newUser("synthetic-reviewer");
            db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
            db.grant(created.documentId(), reviewer, "VIEW");
            db.grant(created.documentId(), reviewer, "REVIEW");

            draft.saveDraft(creator, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional confirmed facts\"}"));
            var confirmed = draft.confirm(creator, created.documentId(), created.versionId(), 1);

            var review = db.reviewService(new CapturingAudit());
            var opened = review.submitForReview(creator, created.documentId(), created.versionId(),
                    confirmed.revision(), confirmed.snapshotId(), reviewer);
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, opened.status());
            assertEquals(3, opened.revision());
            assertEquals(1, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.PENDING_REVIEW,
                    draft.readVersion(creator, created.documentId(), created.versionId()).status());

            assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                    assertThrows(DocumentCommandException.class, () -> review.submitForReview(creator,
                            created.documentId(), created.versionId(), opened.revision(),
                            confirmed.snapshotId(), reviewer)).code());
            assertEquals(DocumentCommandException.Code.REVISION_CONFLICT,
                    assertThrows(DocumentCommandException.class, () -> review.submitForReview(creator,
                            created.documentId(), created.versionId(), confirmed.revision(),
                            confirmed.snapshotId(), reviewer)).code());
            assertEquals(1, count(db, "REVIEW_TASK"));
        }
    }

    @Test
    void submitForReviewRejectsAnIneligibleReviewerOrAStaleSnapshot() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID template = UUID.randomUUID();
            db.publishedTemplates.add(template);
            var draft = db.draftService();
            String creator = db.login();
            var created = draft.createDocument(creator, template);

            UUID reviewer = db.newUser("synthetic-reviewer");
            db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
            db.grant(created.documentId(), reviewer, "VIEW");

            draft.saveDraft(creator, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional confirmed facts\"}"));
            var confirmed = draft.confirm(creator, created.documentId(), created.versionId(), 1);

            var review = db.reviewService(new CapturingAudit());
            assertEquals(DocumentCommandException.Code.REVIEWER_INELIGIBLE,
                    assertThrows(DocumentCommandException.class, () -> review.submitForReview(creator,
                            created.documentId(), created.versionId(), confirmed.revision(), confirmed.snapshotId(),
                            reviewer)).code());
            assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                    assertThrows(DocumentCommandException.class, () -> review.submitForReview(creator,
                            created.documentId(), created.versionId(), confirmed.revision(), UUID.randomUUID(),
                            db.user)).code());
            assertEquals(0, count(db, "REVIEW_TASK"));
        }
    }

    @Test
    void submitForReviewRejectsADisabledDeroledOrRevokedReviewerWithoutWriting() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = confirmedFixture(db);
            var review = db.reviewService(new CapturingAudit());

            disableGrant(db, fixture.documentId(), fixture.reviewer(), "REVIEW");
            assertIneligible(() -> review.submitForReview(fixture.creatorToken(), fixture.documentId(),
                    fixture.versionId(), fixture.revision(), fixture.snapshotId(), fixture.reviewer()));
            enableGrant(db, fixture.documentId(), fixture.reviewer(), "REVIEW");

            db.execute("DELETE FROM USER_ROLE WHERE user_id='" + fixture.reviewer() + "'");
            assertIneligible(() -> review.submitForReview(fixture.creatorToken(), fixture.documentId(),
                    fixture.versionId(), fixture.revision(), fixture.snapshotId(), fixture.reviewer()));

            db.assignRole(fixture.reviewer(), SyntheticDatabase.REVIEWER_ROLE);
            db.sessions.setAccountEnabled(fixture.reviewer(), false);
            assertIneligible(() -> review.submitForReview(fixture.creatorToken(), fixture.documentId(),
                    fixture.versionId(), fixture.revision(), fixture.snapshotId(), fixture.reviewer()));

            assertEquals(0, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.CONFIRMED,
                    versionState(db, fixture.versionId()).status());
        }
    }

    @Test
    void concurrentSubmissionsCreateAtMostOneTaskAndOneStateTransition() throws Exception {
        try (var db = new SyntheticDatabase()) {
            var fixture = confirmedFixture(db);
            var review = db.reviewService(new CapturingAudit());

            List<Object> results = runTogether(
                    () -> review.submitForReview(fixture.creatorToken(), fixture.documentId(),
                            fixture.versionId(), fixture.revision(), fixture.snapshotId(), fixture.reviewer()),
                    () -> review.submitForReview(fixture.creatorToken(), fixture.documentId(),
                            fixture.versionId(), fixture.revision(), fixture.snapshotId(), fixture.reviewer()));

            assertEquals(1, results.stream()
                    .filter(JdbcReviewService.OpenedReviewTask.class::isInstance).count());
            assertEquals(1, results.stream()
                    .filter(DocumentCommandException.class::isInstance).count());
            assertEquals(1, count(db, "REVIEW_TASK"));
            var state = versionState(db, fixture.versionId());
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, state.status());
            assertEquals(fixture.revision() + 1, state.revision());
        }
    }

    @Test
    void guardedGenerationHandoffRejectsStaleResultsAndClearsTheMatchingPointer() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID document = db.newDocument();
            UUID snapshot = UUID.randomUUID();
            UUID attempt = UUID.randomUUID();
            UUID version = db.insertVersion(new SyntheticDatabase.VersionSpec(document, 1,
                    DocumentVersionStatus.CONFIRMED, 4, UUID.randomUUID(), null, snapshot, attempt,
                    "fictional generated body", "[{\"code\":\"fictional_field\"}]", null));
            UUID reviewer = eligibleReviewer(db, document);
            var review = db.reviewService(new CapturingAudit());

            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                assertEquals(DocumentCommandException.Code.REVISION_CONFLICT,
                        assertThrows(DocumentCommandException.class, () -> review.openReviewTask(connection,
                                new JdbcReviewService.GenerationHandoff(document, version, snapshot, attempt,
                                        3, reviewer))).code());
                assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                        assertThrows(DocumentCommandException.class, () -> review.openReviewTask(connection,
                                new JdbcReviewService.GenerationHandoff(document, version, UUID.randomUUID(),
                                        attempt, 4, reviewer))).code());
                assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                        assertThrows(DocumentCommandException.class, () -> review.openReviewTask(connection,
                                new JdbcReviewService.GenerationHandoff(document, version, snapshot,
                                        UUID.randomUUID(), 4, reviewer))).code());
                connection.rollback();
            }
            assertEquals(0, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.CONFIRMED, versionState(db, version).status());
            assertEquals(attempt, activeGenerationTask(db, version));

            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                var opened = review.openReviewTask(connection,
                        new JdbcReviewService.GenerationHandoff(document, version, snapshot, attempt, 4, reviewer));
                assertEquals(DocumentVersionStatus.PENDING_REVIEW, opened.status());
                assertEquals(5, opened.revision());
                connection.rollback();
            }
            assertEquals(0, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.CONFIRMED, versionState(db, version).status());
            assertEquals(attempt, activeGenerationTask(db, version));

            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                review.openReviewTask(connection,
                        new JdbcReviewService.GenerationHandoff(document, version, snapshot, attempt, 4, reviewer));
                connection.commit();
            }
            assertEquals(1, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, versionState(db, version).status());
            assertEquals(5, versionState(db, version).revision());
            assertNull(activeGenerationTask(db, version));
        }
    }

    @Test
    @SuppressWarnings("removal")
    void legacyHandoffRefusesAnUnidentifiedActiveGenerationAttempt() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID document = db.newDocument();
            UUID version = db.insertVersion(new SyntheticDatabase.VersionSpec(document, 1,
                    DocumentVersionStatus.CONFIRMED, 4, UUID.randomUUID(), null, UUID.randomUUID(),
                    UUID.randomUUID(), "fictional generated body", null, null));
            UUID reviewer = eligibleReviewer(db, document);
            var review = db.reviewService(new CapturingAudit());

            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                        assertThrows(DocumentCommandException.class,
                                () -> review.openReviewTask(connection, document, version, reviewer)).code());
                connection.rollback();
            }
            assertEquals(0, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.CONFIRMED, versionState(db, version).status());
        }
    }

    @Test
    @SuppressWarnings("removal")
    void generationHandoffPrimitiveCommitsAndRollsBackWithItsCaller() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID document = db.newDocument();
            UUID version = db.insertVersion(SyntheticDatabase.version(document, 1,
                    DocumentVersionStatus.CONFIRMED, 4));
            UUID reviewer = db.newUser("synthetic-reviewer");
            db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
            db.grant(document, reviewer, "VIEW");
            db.grant(document, reviewer, "REVIEW");
            var review = db.reviewService(new CapturingAudit());

            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                var opened = review.openReviewTask(connection, document, version, reviewer);
                assertEquals(DocumentVersionStatus.PENDING_REVIEW, opened.status());
                assertEquals(5, opened.revision());
                connection.rollback();
            }
            assertEquals(0, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.CONFIRMED, versionState(db, version).status());
            assertEquals(4, versionState(db, version).revision());

            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                review.openReviewTask(connection, document, version, reviewer);
                connection.commit();
            }
            assertEquals(1, count(db, "REVIEW_TASK"));
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, versionState(db, version).status());
            assertEquals(5, versionState(db, version).revision());

            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                assertEquals(DocumentCommandException.Code.ILLEGAL_STATE,
                        assertThrows(DocumentCommandException.class,
                                () -> review.openReviewTask(connection, document, version, reviewer)).code());
                connection.rollback();
            }
            assertEquals(1, count(db, "REVIEW_TASK"));
        }
    }

    @Test
    void generationHandoffFreezesTheSameVersionBodyUsedByReviewAndExport() throws Exception {
        try (var db = new SyntheticDatabase()) {
            db.createPublicationSchema();
            UUID template = db.insertTemplateVersion("PUBLISHED", "D01", db.user);
            UUID document = db.newDocument();
            UUID snapshot = UUID.randomUUID();
            UUID attempt = UUID.randomUUID();
            UUID version = db.insertVersion(new SyntheticDatabase.VersionSpec(document, 1,
                    DocumentVersionStatus.CONFIRMED, 4, template, null, snapshot, attempt,
                    "fictional input facts", null, null));
            UUID reviewer = eligibleReviewer(db, document);
            String reviewerToken = db.loginAs("synthetic-reviewer");
            var mapper = new D01ReviewBodyMapper(new JdbcTemplatePublicationStore());
            var review = new JdbcReviewService(db::open, db.sessions, db.roles,
                    new CapturingAudit(), db.clock, mapper);

            ArrayNode generated = (ArrayNode) JSON.readTree("["
                    + "{\"code\":\"plaintiffName\",\"value\":\"虚构原告张三\","
                    + "\"source\":{\"kind\":\"MANUAL\"}},"
                    + "{\"code\":\"defendantName\",\"value\":\"虚构被告李四\","
                    + "\"source\":{\"kind\":\"MANUAL\"}},"
                    + "{\"code\":\"claimAmount\",\"value\":\"100 元\",\"source\":{\"kind\":\"MANUAL\"}},"
                    + "{\"code\":\"facts\",\"value\":\"虚构生成事实\","
                    + "\"source\":{\"kind\":\"INPUT\",\"startUtf16\":0,\"endUtf16\":6}},"
                    + "{\"code\":\"evidence\",\"value\":\"虚构借条一份\","
                    + "\"source\":{\"kind\":\"UNKNOWN\"}}]");

            JdbcReviewService.OpenedReviewTask opened;
            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                // 陈's transaction: fix the generated body without changing status/revision/snapshot.
                new JdbcDocumentStore().writeGeneratedContent(connection, version,
                        "虚构生成事实正文", generated, null);
                opened = review.openReviewTask(connection, new JdbcReviewService.GenerationHandoff(
                        document, version, snapshot, attempt, 4, reviewer));
                connection.commit();
            }

            assertEquals(DocumentVersionStatus.PENDING_REVIEW, opened.status());
            assertEquals(5, opened.revision());
            assertEquals(DocumentVersionStatus.PENDING_REVIEW, versionState(db, version).status());
            assertEquals(5, versionState(db, version).revision());
            assertNull(activeGenerationTask(db, version));

            JdbcReviewBodyStore.FrozenReviewBody frozen;
            try (Connection connection = db.open()) {
                frozen = new JdbcReviewBodyStore().findByVersion(connection, document, version).orElseThrow();
            }
            assertEquals(document, frozen.documentId());
            assertEquals(version, frozen.versionId());
            assertEquals(template, frozen.templateVersionId());
            assertEquals(opened.reviewTaskId(), frozen.reviewTaskId());
            assertEquals(4, frozen.sourceRevision());
            assertEquals(List.of("title", "parties", "claims", "facts", "evidence", "signature"),
                    List.copyOf(frozen.sections().keySet()));
            assertEquals("民事起诉状", frozen.sections().get("title"));
            assertEquals("虚构原告张三；虚构被告李四", frozen.sections().get("parties"));
            assertEquals("100 元", frozen.sections().get("claims"));
            assertEquals("虚构生成事实", frozen.sections().get("facts"));
            assertEquals("虚构借条一份", frozen.sections().get("evidence"));
            assertEquals("", frozen.sections().get("signature"));

            // The reviewer preview reads the same frozen row, not a re-assembled version body.
            assertEquals(frozen.sections(),
                    review.readReviewBody(reviewerToken, opened.reviewTaskId()).sections());

            var decision = review.decide(reviewerToken, opened.reviewTaskId(), 5,
                    ReviewDecisionValue.APPROVED, "虚构生成审核通过");
            assertEquals(DocumentVersionStatus.APPROVED, decision.status());
            assertEquals(6, decision.revision());

            // DOCX export reads the same (documentId, versionId) row and same template binding.
            var adapter = new JdbcD01ExportVersions((connection, templateVersionId) ->
                    new JdbcTemplatePublicationStore().find(connection, templateVersionId)
                            .map(publication -> new JdbcD01ExportVersions.PublishedTemplate(
                                    publication.configuration().documentType(),
                                    publication.configuration().sections())),
                    new JdbcReviewBodyStore());
            try (Connection connection = db.open()) {
                connection.setAutoCommit(false);
                var content = adapter.readApprovedContent(connection, document, version);
                connection.rollback();
                assertEquals(document, content.documentId());
                assertEquals(version, content.versionId());
                assertEquals(template, content.templateVersionId());
                assertEquals(frozen.sections(), content.sections());
            }
        }
    }

    private record ConfirmedFixture(String creatorToken, UUID documentId, UUID versionId,
                                    long revision, UUID snapshotId, UUID reviewer) {
    }

    private static ConfirmedFixture confirmedFixture(SyntheticDatabase db) throws Exception {
        UUID template = UUID.randomUUID();
        db.publishedTemplates.add(template);
        var draft = db.draftService();
        String creator = db.login();
        var created = draft.createDocument(creator, template);
        draft.saveDraft(creator, created.documentId(), created.versionId(),
                DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional confirmed facts\"}"));
        var confirmed = draft.confirm(creator, created.documentId(), created.versionId(), 1);
        UUID reviewer = eligibleReviewer(db, created.documentId());
        return new ConfirmedFixture(creator, created.documentId(), created.versionId(),
                confirmed.revision(), confirmed.snapshotId(), reviewer);
    }

    private static UUID eligibleReviewer(SyntheticDatabase db, UUID documentId) throws SQLException {
        UUID reviewer = db.newUser("synthetic-reviewer");
        db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
        db.grant(documentId, reviewer, "VIEW");
        db.grant(documentId, reviewer, "REVIEW");
        return reviewer;
    }

    private static void assertIneligible(org.junit.jupiter.api.function.Executable action) {
        assertEquals(DocumentCommandException.Code.REVIEWER_INELIGIBLE,
                assertThrows(DocumentCommandException.class, action).code());
    }

    private static UUID activeGenerationTask(SyntheticDatabase db, UUID versionId) throws SQLException {
        try (Connection connection = db.open(); PreparedStatement statement = connection.prepareStatement(
                "SELECT active_generation_task_id FROM DOCUMENT_VERSION WHERE id=?")) {
            statement.setString(1, versionId.toString());
            try (ResultSet result = statement.executeQuery()) {
                assertTrue(result.next());
                String value = result.getString(1);
                return value == null ? null : UUID.fromString(value);
            }
        }
    }

    private record Setup(SyntheticDatabase db, UUID documentId, UUID versionId, UUID reviewer,
                         String reviewerToken, UUID taskId) {
    }

    private static Setup setup(SyntheticDatabase db, ReviewTaskStatus taskStatus) throws Exception {
        UUID document = db.newDocument();
        UUID version = db.insertVersion(new SyntheticDatabase.VersionSpec(document, 1,
                DocumentVersionStatus.PENDING_REVIEW, 5, UUID.randomUUID(), null, null, null,
                "fictional review body", "[{\"code\":\"fictional_field\"}]", null));
        UUID reviewer = db.newUser("synthetic-reviewer");
        db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
        db.grant(document, reviewer, "VIEW");
        db.grant(document, reviewer, "REVIEW");
        String token = db.loginAs("synthetic-reviewer");
        UUID task = db.insertTask(version, reviewer, taskStatus);
        return new Setup(db, document, version, reviewer, token, task);
    }

    private record State(DocumentVersionStatus status, long revision) {
    }

    private static State versionState(SyntheticDatabase db, UUID versionId) throws SQLException {
        try (Connection connection = db.open(); PreparedStatement statement = connection.prepareStatement(
                "SELECT status,revision FROM DOCUMENT_VERSION WHERE id=?")) {
            statement.setString(1, versionId.toString());
            try (ResultSet result = statement.executeQuery()) {
                assertTrue(result.next());
                return new State(DocumentVersionStatus.valueOf(result.getString(1)), result.getLong(2));
            }
        }
    }

    private static ReviewTaskStatus taskStatus(SyntheticDatabase db, UUID taskId) throws SQLException {
        try (Connection connection = db.open(); PreparedStatement statement = connection.prepareStatement(
                "SELECT status FROM REVIEW_TASK WHERE id=?")) {
            statement.setString(1, taskId.toString());
            try (ResultSet result = statement.executeQuery()) {
                assertTrue(result.next());
                return ReviewTaskStatus.valueOf(result.getString(1));
            }
        }
    }

    private static void disableGrant(SyntheticDatabase db, UUID documentId, UUID userId, String action)
            throws SQLException {
        db.execute("UPDATE DOCUMENT_GRANT SET active=FALSE WHERE document_id='" + documentId
                + "' AND user_id='" + userId + "' AND action='" + action + "'");
    }

    private static void enableGrant(SyntheticDatabase db, UUID documentId, UUID userId, String action)
            throws SQLException {
        db.execute("UPDATE DOCUMENT_GRANT SET active=TRUE WHERE document_id='" + documentId
                + "' AND user_id='" + userId + "' AND action='" + action + "'");
    }

    private static int count(SyntheticDatabase db, String table) throws SQLException {
        return db.count(table);
    }

    private static final class CapturingAudit implements ReviewAudit {
        private final List<Event> events = new ArrayList<>();
        private boolean fail;

        @Override
        public void record(Connection connection, Event event) throws SQLException {
            if (fail) {
                throw new SQLException("synthetic audit failure");
            }
            events.add(event);
        }
    }

    private static List<Object> runTogether(Callable<Object> first, Callable<Object> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (Callable<Object> work : List.of(first, second)) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        return work.call();
                    } catch (DocumentCommandException failure) {
                        return failure;
                    }
                }));
            }
            start.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get(20, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
