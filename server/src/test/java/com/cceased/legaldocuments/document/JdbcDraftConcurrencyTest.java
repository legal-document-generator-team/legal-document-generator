package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.DocumentVersionStatus;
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

import static org.junit.jupiter.api.Assertions.*;

class JdbcDraftConcurrencyTest {
    @Test
    void concurrentSavesAtTheSameRevisionProduceAtMostOneWinner() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID template = UUID.randomUUID();
            db.publishedTemplates.add(template);
            var created = db.draftService().createDocument(db.login(), template);
            var service = db.draftService();
            String token = db.login();

            List<Object> results = runTogether(
                    () -> service.saveDraft(token, created.documentId(), created.versionId(),
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional A\"}")),
                    () -> service.saveDraft(token, created.documentId(), created.versionId(),
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional B\"}")));

            assertEquals(1, results.stream().filter(JdbcDraftService.SaveResult.class::isInstance).count());
            var failures = results.stream().filter(DocumentCommandException.class::isInstance)
                    .map(DocumentCommandException.class::cast).toList();
            assertEquals(1, failures.size());
            assertEquals(DocumentCommandException.Code.REVISION_CONFLICT, failures.get(0).code());

            var view = service.readVersion(token, created.documentId(), created.versionId());
            assertEquals(1, view.revision());
            assertTrue("fictional A".equals(view.factText()) || "fictional B".equals(view.factText()));
        }
    }

    @Test
    void concurrentConfirmAndSaveLeaveOneConsistentResult() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID document = db.newDocument();
            db.grant(document, db.user, "VIEW");
            db.grant(document, db.user, "EDIT");
            UUID version = db.insertVersion(new SyntheticDatabase.VersionSpec(document, 1,
                    DocumentVersionStatus.DRAFT, 0, UUID.randomUUID(), null, null, null,
                    "fictional base", null, null));
            var service = db.draftService();
            String token = db.login();

            List<Object> results = runTogether(
                    () -> service.confirm(token, document, version, 0),
                    () -> service.saveDraft(token, document, version,
                            DraftPatchParser.parse("{\"expectedRevision\":0,\"factText\":\"fictional changed\"}")));

            assertEquals(1, results.stream()
                    .filter(result -> result instanceof JdbcDraftService.ConfirmationResult
                            || result instanceof JdbcDraftService.SaveResult).count());
            assertEquals(1, results.stream().filter(DocumentCommandException.class::isInstance).count());

            var view = service.readVersion(token, document, version);
            assertEquals(1, view.revision());
            if (view.status() == DocumentVersionStatus.CONFIRMED) {
                assertNotNull(view.currentSnapshotId());
                assertEquals(1, db.count("CONFIRMED_SNAPSHOT"));
                assertEquals("fictional base", view.factText());
            } else {
                assertEquals(DocumentVersionStatus.DRAFT, view.status());
                assertNull(view.currentSnapshotId());
                assertEquals(0, db.count("CONFIRMED_SNAPSHOT"));
                assertEquals("fictional changed", view.factText());
            }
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
