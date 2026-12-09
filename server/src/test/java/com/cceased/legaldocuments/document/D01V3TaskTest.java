package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.document.D01ModelTaskStore.Status;
import com.cceased.legaldocuments.model.D01ModelClient.CourtPhase;
import com.cceased.legaldocuments.review.JdbcReviewService;
import com.cceased.legaldocuments.template.JdbcTemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import static com.cceased.legaldocuments.document.D01FillClientTest.*;
import static org.junit.jupiter.api.Assertions.*;

class D01V3TaskTest {
    private static final Set<String> ADDITIONS = Set.of("ledger", "unusedEntities", "rejections");
    private static final String PRINCIPAL = "claims.principal.amount";
    private static final String MADE_UP = "原文没有出现的999,980元";
    private static final String SOURCE = "📄尚欠本金2,000元。签署日期为2026年12月7日。曾转款人民币1,000元。";

    @Test
    void defaultAndExplicitV1PreserveLegacyBytesAndNeverAskFill() throws Exception {
        for (String mode : java.util.Arrays.asList(null, "v1")) {
            try (var f = new Fixture(D01FieldSpecTest.template(3), mode, 6)) {
                var legacy = D01FactExtraction.run(SOURCE, f.revision, f.template,
                        (phase, input, checkpoint) -> legacyReply(phase, input)).result();
                var task = f.run(D01V3TaskTest::legacyReply, request -> fail("v1 called FILL"));
                assertEquals(Status.SUCCEEDED, task.status());
                assertArrayEquals(JSON.writeValueAsBytes(legacy), JSON.writeValueAsBytes(task.result()));
                assertTrue(ADDITIONS.stream().noneMatch(task.result()::has));
                assertEquals(2, f.reservations());
            }
        }
    }

    @Test
    void v2ContinuesThroughV1EvenWhenV3IsEnabled() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(2), "v3", 6)) {
            var calls = new AtomicInteger();
            var task = f.run((phase, input) -> {
                calls.incrementAndGet();
                return legacyReply(phase, input);
            }, request -> fail("v2 called FILL"));
            assertEquals(Status.SUCCEEDED, task.status());
            assertEquals(2, calls.get());
            assertTrue(ADDITIONS.stream().noneMatch(task.result()::has));
        }
    }

    @Test
    void enabledTaskStoresOnlyTheApprovedLedgerShapeAndItsCompatibilityProjections() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6)) {
            var calls = new AtomicInteger();
            var task = f.run((phase, input) -> fail("v3 called v1"), request -> {
                calls.incrementAndGet();
                return fill(request, false);
            });
            assertEquals(Status.SUCCEEDED, task.status());
            JsonNode result = task.result();
            assertEquals(6, calls.get());
            assertEquals(calls.get(), f.reservations());
            assertTrue(ADDITIONS.stream().allMatch(result::has));
            assertEquals(f.revision, result.path("sourceRevision").asLong());
            assertTrue(result.path("complete").asBoolean());
            assertEquals(Set.of("schemaVersion", "templateVersion", "templateDigest", "asOfDate", "summary", "entries"),
                    Set.copyOf(result.path("ledger").propertyNames()));
            assertEquals(1, result.at("/ledger/schemaVersion").asInt());
            assertEquals("v3", result.at("/ledger/templateVersion").asString());
            assertEquals(D01FieldSpecTest.V3, result.at("/ledger/templateDigest").asString());
            assertEquals("2026-12-07", result.at("/ledger/asOfDate").asString());
            assertInvariant(result);
            var unused = result.path("unusedEntities").valueStream().filter(item ->
                    "AMOUNT".equals(item.path("type").asString()) && "1000.00".equals(item.path("normalized").asString()))
                    .findFirst().orElseThrow();
            assertEquals("CNY", unused.path("currency").asString());
            assertProof(result, unused.path("evidence"), SOURCE);
        }
    }

    @Test
    void fabricatedEvidenceIsRejectedAndSuccessfulRepairChangesOnlyTheAuditedDisposition() throws Exception {
        for (boolean repaired : Set.of(false, true)) {
            try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6)) {
                var task = f.run((phase, input) -> fail("v3 called v1"), request -> {
                    if (!request.repair()) return fill(request, true);
                    if (repaired) return reply(request, answer(PRINCIPAL).put("quote", "2,000元"));
                    return reply(request);
                });
                assertEquals(Status.SUCCEEDED, task.status());
                var result = task.result();
                var audit = result.path("rejections").valueStream().filter(row ->
                        PRINCIPAL.equals(row.path("path").asString()) && "QUOTE_NOT_FOUND".equals(row.path("reasonCode").asString()))
                        .findFirst().orElseThrow();
                assertEquals("GATE", audit.path("stage").asString());
                assertEquals(repaired, audit.path("repaired").asBoolean());
                assertFalse(result.path("rejections").toString().contains(MADE_UP));
                assertFalse(result.path("rejections").toString().contains("尚欠本金"));
                var entry = result.at("/ledger/entries").valueStream().filter(row -> PRINCIPAL.equals(row.path("path").asString()))
                        .findFirst().orElseThrow();
                assertEquals(repaired ? "EXTRACTED" : "ASK", entry.path("state").asString());
                assertInvariant(result);
            }
        }
    }

    @Test
    void incompleteMalformedAndOverBudgetCallsFailWithoutPublishingAnyLedger() throws Exception {
        for (String expected : Set.of("INCOMPLETE_COVERAGE", "RESULT_VALIDATION_FAILED", "MODEL_BUDGET_EXHAUSTED")) {
            int budget = "MODEL_BUDGET_EXHAUSTED".equals(expected) ? 1 : 6;
            try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", budget)) {
                var calls = new AtomicInteger();
                var result = f.run((phase, input) -> fail("v3 called v1"), request -> {
                    calls.incrementAndGet();
                    return "RESULT_VALIDATION_FAILED".equals(expected) ? "{" : "{\"fields\":[]}";
                });
                assertEquals(expected, result.failure());
                assertEquals(Status.FAILED, result.status());
                assertNull(result.result());
                assertTrue(calls.get() <= budget);
                assertEquals(calls.get(), f.reservations());
            }
        }
    }

    @Test
    void deploymentCounterLimitPreventsAnyProviderCall() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6)) {
            try (var connection = f.database.open(); var statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO D01_MODEL_BUDGET VALUES ('synthetic-ledger', 2147483647)");
            }
            var result = f.run((phase, input) -> fail("v3 called v1"), request -> fail("Budget guard bypassed"));
            assertEquals("MODEL_BUDGET_EXHAUSTED", result.failure());
            assertNull(result.result());
            assertEquals(Integer.MAX_VALUE, f.reservations());
        }
    }

    @Test
    void mismatchIsARealTaskFailureBeforeReservingOrCallingTheModel() throws Exception {
        var v3 = D01FieldSpecTest.template(3);
        var different = new TemplateConfiguration(v3.templateId(), v3.documentType(), v3.versionNo(),
                "fictional mismatch", v3.applicability(), v3.fields(), v3.sections(), v3.layout());
        try (var f = new Fixture(different, "v3", 6)) {
            var result = f.run((phase, input) -> fail("Mismatch fell back"), request -> fail("Mismatch called FILL"));
            assertEquals(Status.FAILED, result.status());
            assertEquals("TEMPLATE_DIGEST_MISMATCH", result.failure());
            assertNull(result.result());
            assertEquals(0, f.reservations());
        }
    }

    @Test
    void oldStoredTaskJsonIsStillReadableUnderV3() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6)) {
            var task = f.submit();
            var historical = JSON.readTree("""
                    {"sourceRevision":1,"complete":true,"elements":[],"courtPrefillElements":[],
                     "sourceFacts":[],"coverage":[]}
                    """);
            f.persistCompleted(task.id(), historical);
            assertArrayEquals(JSON.writeValueAsBytes(historical),
                    JSON.writeValueAsBytes(f.worker.read(f.token, task.id()).result()));
        }
    }

    @Test
    void rollbackHidesTheThreeNewKeysOnPreviouslyPersistedV3Results() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v1", 6)) {
            var task = f.submit();
            var legacy = JSON.createObjectNode().put("sourceRevision", f.revision).put("complete", true);
            legacy.putArray("derivedElements");
            legacy.putArray("gaps");
            var v3 = legacy.deepCopy();
            v3.putObject("ledger").put("schemaVersion", 1);
            v3.putArray("unusedEntities");
            v3.putArray("rejections");
            f.persistCompleted(task.id(), v3);
            assertArrayEquals(JSON.writeValueAsBytes(legacy),
                    JSON.writeValueAsBytes(f.worker.read(f.token, task.id()).result()));
            try (var connection = f.database.open()) {
                assertArrayEquals(JSON.writeValueAsBytes(v3),
                        JSON.writeValueAsBytes(new D01ModelTaskStore().read(connection, task.id(), false).result()));
            }
        }
    }

    @Test
    void shadowRunsTheTwoPathsInParallelAndPersistsOnlyTheLegacyBytes() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(3), "shadow", 6)) {
            var v1Entered = new CountDownLatch(1);
            var v3Entered = new CountDownLatch(1);
            var v3Repair = new CountDownLatch(1);
            var legacy = D01FactExtraction.run(SOURCE, f.revision, f.template,
                    (phase, input, checkpoint) -> legacyReply(phase, input)).result();
            var task = f.run((phase, input) -> {
                v1Entered.countDown();
                try {
                    assertTrue(v3Entered.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException failure) {
                    throw new AssertionError(failure);
                }
                return legacyReply(phase, input);
            }, request -> {
                v3Entered.countDown();
                assertTrue(v1Entered.await(10, TimeUnit.SECONDS));
                if (request.repair()) v3Repair.countDown();
                return fill(request, false);
            });
            assertEquals(Status.SUCCEEDED, task.status());
            assertArrayEquals(JSON.writeValueAsBytes(legacy), JSON.writeValueAsBytes(task.result()));
            assertTrue(v3Repair.await(10, TimeUnit.SECONDS));
            assertEquals(8, f.reservations());
        }
    }

    @Test
    void comparisonWithV3VisibleDoesNotChangeTheResult() throws Exception {
        byte[] primary;
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6)) {
            primary = JSON.writeValueAsBytes(f.run((phase, input) -> fail("Expected comparison off"),
                    request -> fill(request, false)).result());
        }
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6, true)) {
            var compared = new CountDownLatch(1);
            var task = f.run((phase, input) -> {
                if (phase == CourtPhase.AUDIT) compared.countDown();
                return legacyReply(phase, input);
            }, request -> {
                assertTrue(compared.await(10, TimeUnit.SECONDS));
                return fill(request, false);
            });
            assertEquals(Status.SUCCEEDED, task.status());
            assertArrayEquals(primary, JSON.writeValueAsBytes(task.result()));
            assertEquals(8, f.reservations());
        }
    }

    @Test
    void conflictingValuesAreVisibleForReviewAndExcludedFromCompatibilityPrefill() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6)) {
            var task = f.run((phase, input) -> fail("v3 called v1"), request ->
                    request.group() == D01FieldSpec.Group.CLAIMS
                            ? reply(request, answer(PRINCIPAL).put("quote", "2,000元"),
                                    answer(PRINCIPAL).put("quote", "1,000元")) : fill(request, false));
            assertEquals(Status.SUCCEEDED, task.status());
            var result = task.result();
            assertInvariant(result);
            var conflict = result.at("/ledger/entries").valueStream()
                    .filter(row -> PRINCIPAL.equals(row.path("path").asString())).findFirst().orElseThrow();
            assertEquals("CONFLICT", conflict.path("state").asString());
            assertEquals(2, conflict.path("candidates").size());
            assertTrue(conflict.path("value").isNull());
            assertFalse(result.path("courtPrefillElements").valueStream()
                    .anyMatch(row -> PRINCIPAL.equals(row.path("code").asString())));
        }
    }

    @Test
    void providerTimeoutPublishesNoPartialLedger() throws Exception {
        try (var f = new Fixture(D01FieldSpecTest.template(3), "v3", 6)) {
            var result = f.run((phase, input) -> fail("v3 called v1"), request -> {
                throw new com.cceased.legaldocuments.model.D01ModelClient.Failure("MODEL_TIMEOUT");
            });
            assertEquals(Status.TIMED_OUT, result.status());
            assertEquals("MODEL_TIMEOUT", result.failure());
            assertNull(result.result());
        }
    }

    static void assertInvariant(JsonNode result) {
        var entries = result.at("/ledger/entries");
        var seen = new HashSet<String>();
        var gaps = new HashSet<String>();
        result.path("gaps").forEach(gap -> gaps.add(gap.path("path").asString()));
        for (var row : entries) {
            assertEquals(Set.of("path", "state", "value", "needsConfirmation", "evidence", "basedOnFacts",
                    "basedOnPaths", "rule", "askKey", "reasonCode", "candidates"), Set.copyOf(row.propertyNames()));
            assertTrue(seen.add(row.path("path").asString()));
            var state = D01V3Ledger.Status.valueOf(row.path("state").asString());
            assertEquals(state == D01V3Ledger.Status.DERIVED || state == D01V3Ledger.Status.DEFAULT,
                    row.path("needsConfirmation").asBoolean());
            String path = row.path("path").asString();
            if (gaps.contains(path) && state == D01V3Ledger.Status.ASK) assertEquals(path, row.path("askKey").asString());
            else assertTrue(row.path("askKey").isNull());
        }
        for (var item : result.path("rejections")) {
            assertEquals(Set.of("path", "stage", "reasonCode", "repaired"), Set.copyOf(item.propertyNames()));
            D01FillClient.Reason.valueOf(item.path("reasonCode").asString());
        }
        result.path("derivedElements").forEach(derived -> {
            String path = derived.path("code").asString();
            var entry = entries.valueStream().filter(row -> path.equals(row.path("path").asString()))
                    .findFirst().orElseThrow();
            var ids = entry.path("basedOnFacts").valueStream().map(id -> "F" + id.asInt()).toList();
            assertEquals(ids, derived.path("basedOn").valueStream().map(JsonNode::asString).toList());
            for (String id : ids) assertTrue(result.path("sourceFacts").valueStream().anyMatch(f -> id.equals(f.path("id").asString())));
        });
    }

    static void assertProof(JsonNode result, JsonNode ref, String source) {
        String id = "F" + ref.path("factId").asInt();
        int start = ref.path("start").asInt(), end = ref.path("end").asInt();
        var span = result.path("sourceFacts").valueStream().filter(row -> id.equals(row.path("id").asString()))
                .findFirst().orElseThrow().at("/evidence/0");
        assertEquals(start, span.path("startUtf16").asInt());
        assertEquals(end, span.path("endUtf16").asInt());
        assertEquals(source.substring(start, end), span.path("quote").asString());
    }

    private static String fill(D01FillClient.Request request, boolean fabricated) {
        if (request.repair()) return reply(request);
        return switch (request.group()) {
            case CLAIMS -> reply(request, answer(PRINCIPAL).put("quote", fabricated ? MADE_UP : "2,000元"));
            case SIGNATURES -> reply(request, answer("signatures.0.date").put("quote", "2026年12月7日"));
            default -> reply(request);
        };
    }

    private static ObjectNode legacyReply(CourtPhase phase, ObjectNode input) {
        var reply = JSON.createObjectNode().set(phase == CourtPhase.MAP ? "mappings" : "facts", JSON.createArrayNode());
        if (phase == CourtPhase.AUDIT) {
            var coverage = reply.putArray("coverage");
            input.path("targetSegmentIds").forEach(segment -> coverage.addObject().put("segmentId", segment.asString())
                    .put("status", "NO_FACTS"));
        }
        return reply;
    }

    private static final class Fixture implements AutoCloseable {
        final SyntheticDatabase database;
        final TemplateConfiguration template;
        final D01ModelTasks worker;
        final String token;
        final UUID document;
        final UUID version;
        final long revision;

        Fixture(TemplateConfiguration template, String mode, int budget) throws Exception {
            this(template, mode, budget, false);
        }

        Fixture(TemplateConfiguration template, String mode, int budget, boolean compareV1) throws Exception {
            this.template = template;
            database = new SyntheticDatabase();
            database.createPublicationSchema();
            database.createModelSchema();
            var publications = new JdbcTemplatePublicationStore();
            UUID templateId = UUID.randomUUID();
            try (var connection = database.open()) {
                connection.setAutoCommit(false);
                publications.append(connection, new Publication(templateId, template, database.user,
                        database.clock.instant()), UUID.randomUUID());
                connection.commit();
            }
            var binding = new D01PublishedTemplate(publications, templateId);
            var drafts = new JdbcDraftService(database::open, database.sessions, database.roles, binding, database.clock);
            var reviews = new JdbcReviewService(database::open, database.sessions, database.roles,
                    (connection, event) -> {}, database.clock);
            var environment = new StandardEnvironment();
            var overrides = new LinkedHashMap<String, Object>(Map.of(
                    "legal.d01.model.enabled", true, "legal.d01.model.endpoint", "https://example.invalid",
                    "legal.d01.model.id", "synthetic", "legal.d01.model.deployment-id", "synthetic-ledger",
                    "legal.d01.model.max-input-characters", 12000, "legal.d01.model.max-output-tokens", 2048,
                    "legal.d01.model.timeout-seconds", 30, "LEGAL_D01_MODEL_API_KEY", "fictional-test-value"));
            if (mode != null) overrides.put("d01.pipeline", mode);
            overrides.put("d01.pipeline.max-calls", budget);
            overrides.put("d01.pipeline.compare-v1", compareV1);
            environment.getPropertySources().addFirst(new MapPropertySource("fictional-ledger", overrides));
            worker = new D01ModelTasks(database::open, database.sessions,
                    new JdbcDocumentAuthorization(database.sessions, database.roles), database.roles,
                    reviews, binding, environment);
            token = database.login();
            var draft = drafts.createDocument(token, templateId);
            document = draft.documentId();
            version = draft.versionId();
            revision = drafts.saveDraft(token, document, version, DraftPatchParser.parse(JSON.createObjectNode()
                    .put("expectedRevision", draft.revision()).put("factText", SOURCE))).revision();
        }

        D01ModelTaskStore.Task submit() {
            return worker.submit(token, new D01ModelTasks.Submission(D01ModelTaskStore.Kind.EXTRACT,
                    document, version, revision, null, null, null, "fictional-ledger-task"));
        }

        D01ModelTaskStore.Task run(D01ModelTasks.CourtCompletion legacy, D01FillClient.Exchange fill) {
            var task = submit();
            worker.runNext((extract, config, input) -> fail("Expected court-form extraction"), legacy, fill);
            return worker.read(token, task.id());
        }

        void persistCompleted(UUID id, JsonNode result) throws Exception {
            try (var connection = database.open();
                 var statement = connection.prepareStatement("UPDATE AI_TASK SET status='SUCCEEDED', result_json=? WHERE id=?")) {
                statement.setString(1, JSON.writeValueAsString(result));
                statement.setString(2, id.toString());
                assertEquals(1, statement.executeUpdate());
            }
        }

        int reservations() throws Exception {
            try (var connection = database.open(); var query = connection.createStatement();
                 var row = query.executeQuery("SELECT reserved_calls FROM D01_MODEL_BUDGET")) {
                return row.next() ? row.getInt(1) : 0;
            }
        }

        @Override public void close() throws Exception { database.close(); }
    }
}
