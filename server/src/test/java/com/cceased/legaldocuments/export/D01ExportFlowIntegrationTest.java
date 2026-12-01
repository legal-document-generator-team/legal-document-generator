package com.cceased.legaldocuments.export;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.cceased.legaldocuments.document.DraftPatchParser;
import com.cceased.legaldocuments.document.SyntheticDatabase;
import com.cceased.legaldocuments.review.ReviewDecisionValue;
import com.cceased.legaldocuments.template.TemplateConfigLoader;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.io.InputStream;
import java.sql.Connection;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * End-to-end component flow on the real services and H2 fixture:
 * create -> save draft -> confirm snapshot -> submit review -> approve -> specified-version export.
 *
 * <p>This is the first real "200 path" shape for the adapter: the body that is approved is the
 * same immutable confirmed snapshot that {@link JdbcD01ExportVersions} reads. It is component
 * evidence only; the same flow still has to be run against the shared MySQL instance by 马.</p>
 */
class D01ExportFlowIntegrationTest {
    private static final TemplateConfiguration OFFICIAL = loadOfficial();
    private static final List<String> SECTIONS = OFFICIAL.sections();

    @Test
    void approvedVersionExportsTheExactConfirmedSnapshot() throws Exception {
        try (var db = new SyntheticDatabase()) {
            UUID templateId = publishedTemplate(db);
            String authorToken = db.login();

            var created = db.draftService().createDocument(authorToken, templateId);
            var saved = db.draftService().saveDraft(authorToken, created.documentId(), created.versionId(),
                    DraftPatchParser.parse("{\"expectedRevision\":" + created.revision()
                            + ",\"elements\":" + elements("manual") + "}"));
            var confirmed = db.draftService().confirm(authorToken, created.documentId(), created.versionId(),
                    saved.revision());
            assertEquals("CONFIRMED", confirmed.status().name());

            UUID reviewer = db.newUser("synthetic-reviewer");
            db.assignRole(reviewer, SyntheticDatabase.REVIEWER_ROLE);
            db.grant(created.documentId(), reviewer, "VIEW");
            db.grant(created.documentId(), reviewer, "REVIEW");
            String reviewerToken = db.loginAs("synthetic-reviewer");

            var review = db.reviewService((connection, event) -> { });
            var opened = review.submitForReview(authorToken, created.documentId(), created.versionId(),
                    confirmed.revision(), confirmed.snapshotId(), reviewer);
            var decided = review.decide(reviewerToken, opened.reviewTaskId(), opened.revision(),
                    ReviewDecisionValue.APPROVED, "fictional approval");
            assertEquals("APPROVED", decided.status().name());

            var adapter = new JdbcD01ExportVersions(publications(templateId));
            try (Connection connection = db.open()) {
                var target = adapter.readTarget(connection, created.documentId(), created.versionId());
                assertNotNull(target);
                assertTrue(target.authorization().approved());
                assertEquals(created.versionId(), target.authorization().approvedDecisionVersionId());
                assertEquals(created.versionNo(), target.versionNo());
                assertEquals(templateId, target.templateVersionId());

                var content = adapter.readApprovedContent(connection, created.documentId(), created.versionId());
                assertEquals(created.documentId(), content.documentId());
                assertEquals(created.versionId(), content.versionId());
                assertEquals(templateId, content.templateVersionId());
                assertEquals(SECTIONS.size(), content.sections().size());
                assertEquals("manual-facts", content.sections().get("facts"));
                assertEquals("manual-signature", content.sections().get("signature"));
            }
        }
    }

    private static UUID publishedTemplate(SyntheticDatabase db) {
        UUID templateId = UUID.randomUUID();
        db.publishedTemplates.add(templateId);
        return templateId;
    }

    private static TemplatePublicationStore publications(UUID templateId) {
        Map<String, String> headings = new LinkedHashMap<>();
        SECTIONS.forEach(section -> headings.put(section, section));
        TemplateConfiguration configuration = new TemplateConfiguration(OFFICIAL.templateId(), OFFICIAL.documentType(),
                OFFICIAL.versionNo(), OFFICIAL.source(), OFFICIAL.applicability(), OFFICIAL.fields(), SECTIONS,
                new TemplateConfiguration.Layout("D01 title", headings));
        Publication publication = new Publication(templateId, configuration, UUID.randomUUID(),
                Instant.parse("2026-01-01T00:00:00Z"));
        return new TemplatePublicationStore() {
            @Override
            public void append(Connection connection, Publication value, UUID requestId) {
                throw new UnsupportedOperationException("read-only fixture");
            }

            @Override
            public Optional<Publication> find(Connection connection, UUID id) {
                return templateId.equals(id) ? Optional.of(publication) : Optional.empty();
            }

            @Override
            public Optional<Publication> find(Connection connection, String documentType, String id, int versionNo) {
                throw new UnsupportedOperationException("read-only fixture");
            }

            @Override
            public List<Publication> listHistory(Connection connection, String documentType, String id) {
                throw new UnsupportedOperationException("read-only fixture");
            }
        };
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
        try (InputStream input = D01ExportFlowIntegrationTest.class
                .getResourceAsStream("/templates/D01-civil-complaint-v1.json")) {
            assertNotNull(input, "authoritative D01 sample must be on the classpath");
            return new TemplateConfigLoader().load(input);
        } catch (Exception failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }
}
