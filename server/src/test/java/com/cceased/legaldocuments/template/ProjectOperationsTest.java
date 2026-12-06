package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.document.DocumentCommandException;
import com.cceased.legaldocuments.document.SyntheticDatabase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.*;

class ProjectOperationsTest {
    @Test
    void rejectsUnverifiedConnectionWithoutLeakingConfiguration() {
        var output = new ByteArrayOutputStream();
        try (var stream = new PrintStream(output)) {
            int result = ProjectOperations.run(new String[]{"--project-operation=check-database"},
                    Map.of("LEGAL_DB_URL", "jdbc:mysql://localhost/synthetic?sslMode=REQUIRED",
                            "LEGAL_DB_USER", "synthetic-user", "LEGAL_DB_PASSWORD", SyntheticDatabase.PASSWORD),
                    stream, stream);
            assertEquals(1, result);
        }
        assertFalse(output.toString().contains("jdbc:"));
        assertFalse(output.toString().contains(SyntheticDatabase.PASSWORD));
    }

    @ParameterizedTest
    @ValueSource(strings = {"D09", "D10"})
    void formalContractPublicationRequiresItsOwnDocxAndWritesD37Evidence(String type, @TempDir Path directory)
            throws Exception {
        var mapper = JsonMapper.builder().build();
        String otherType = type.equals("D09") ? "D10" : "D09";
        try (var database = new SyntheticDatabase();
             var outputBytes = new ByteArrayOutputStream();
             var output = new PrintStream(outputBytes);
             var sample = getClass().getResourceAsStream("/contract-samples/" + type + ".json");
             var config = getClass().getResourceAsStream("/templates/" + type + "-formal-v2.json");
             var otherConfig = getClass().getResourceAsStream("/templates/" + otherType + "-formal-v2.json")) {
            database.createPublicationSchema();
            var expected = mapper.readTree(sample);
            var template = (ObjectNode) mapper.readTree(config);
            String otherDigest = mapper.readTree(otherConfig).path("layout").path("contractDocxSha256").asString();
            UUID version = UUID.fromString(expected.path("templateVersionId").asString());
            UUID requestId = UUID.randomUUID();
            String reference = type.equals("D09") ? "D-37/T31-D09" : "D-37/T24-D10";
            var registration = mapper.createObjectNode()
                    .put("templateVersionId", version.toString())
                    .put("publisherAccountId", database.user.toString())
                    .put("approvedBy", database.user.toString())
                    .put("approvedAt", Instant.EPOCH.toString())
                    .put("configurationReference", "synthetic-test-config")
                    .put("projectApprovalReference", reference);
            registration.set("configuration", template);
            var layout = (ObjectNode) template.path("layout");
            Path file = Files.createDirectory(directory.resolve(version.toString())).resolve("registration.json");
            var environment = Map.of("PROJECT_RELEASE_ROOT", directory.toString(),
                    "PROJECT_PUBLISHER_LOGIN", "synthetic-user",
                    "PROJECT_PUBLISHER_PASSWORD", SyntheticDatabase.PASSWORD);
            layout.put("contractDocxSha256", otherDigest);
            var wrongAsset = new TemplateConfigLoader().load(
                    new java.io.ByteArrayInputStream(mapper.writeValueAsBytes(template)));
            registration.put("configurationDigest", JdbcTemplatePublicationService.configurationDigest(wrongAsset));
            Files.write(file, mapper.writeValueAsBytes(registration));
            assertThrows(IOException.class, () -> ProjectOperations.publish(version, requestId, environment,
                    database::open, output, output));
            assertEquals(0, database.count("TEMPLATE_VERSION"));
            assertEquals(0, database.count("AUDIT_EVENT"));

            String resourceDigest = expected.path("resourceSha256").asString();
            String configurationDigest = expected.path("configurationDigest").asString();
            layout.put("contractDocxSha256", resourceDigest);
            registration.put("configurationDigest", configurationDigest);
            Files.write(file, mapper.writeValueAsBytes(registration));
            ProjectOperations.publish(version, requestId, environment, database::open, output, output);
            assertTrue(outputBytes.toString().contains("assetSha256=" + resourceDigest));
            try (var connection = database.open();
                 var query = connection.prepareStatement("""
                         SELECT request_id, actor_id, configuration_digest, evidence_reference
                         FROM AUDIT_EVENT WHERE target_id=? AND action='TEMPLATE_PUBLISHED'
                         """)) {
                query.setString(1, version.toString());
                try (var row = query.executeQuery()) {
                    assertTrue(row.next());
                    assertEquals(requestId.toString(), row.getString(1));
                    assertEquals(database.user.toString(), row.getString(2));
                    assertEquals(configurationDigest, row.getString(3));
                    assertEquals("PROJECT_APPROVAL:" + reference, row.getString(4));
                    assertFalse(row.next());
                }
            }
        }
    }

    @Test
    void publishesMvpTypesWithProjectEvidenceAndPreservesProfessionalEvidenceForOtherTypes(@TempDir Path directory) throws Exception {
        var environment = Map.of("PROJECT_RELEASE_ROOT", directory.toString(),
                "PROJECT_PUBLISHER_LOGIN", "synthetic-user", "PROJECT_PUBLISHER_PASSWORD", SyntheticDatabase.PASSWORD);
        try (var database = new SyntheticDatabase(); var output = new PrintStream(new ByteArrayOutputStream())) {
            database.createPublicationSchema();
            for (String type : List.of("D01", "D09", "D10", "D02")) {
                UUID version = UUID.randomUUID();
                UUID requestId = UUID.randomUUID();
                var config = new TemplateConfiguration("synthetic-" + type, type, 1, "synthetic", "synthetic",
                        List.of(), List.of("facts"), new TemplateConfiguration.Layout("Test", Map.of("facts", "Facts")));
                String digest = JdbcTemplatePublicationService.configurationDigest(config);
                var mapper = JsonMapper.builder().build();
                var registration = mapper.createObjectNode()
                        .put("templateVersionId", version.toString()).put("publisherAccountId", database.user.toString())
                        .put("approvedBy", database.user.toString()).put("approvedAt", Instant.EPOCH.toString())
                        .put("configurationDigest", digest).put("configurationReference", "synthetic-reference")
                        .put("projectApprovalReference", "synthetic-decision");
                registration.set("configuration", mapper.valueToTree(config));
                Path file = Files.createDirectory(directory.resolve(version.toString())).resolve("registration.json");
                Files.write(file, mapper.writeValueAsBytes(registration));
                int previousVersions = database.count("TEMPLATE_VERSION");
                int previousAudits = database.count("AUDIT_EVENT");

                String evidence = "PROJECT_APPROVAL:synthetic-decision";
                if (type.equals("D02")) {
                    assertThrows(IllegalStateException.class, () -> ProjectOperations.publish(version, requestId,
                            environment, database::open, output, output));
                    registration.remove("projectApprovalReference");
                    evidence = "synthetic-review";
                    registration.put("professionalReviewReference", evidence);
                    Files.write(file, mapper.writeValueAsBytes(registration));
                }
                if (!type.equals("D01")) {
                    assertThrows(IllegalStateException.class, () -> D01PublicationRegistration.load(file, version));
                }

                registration.put("configurationDigest", "0".repeat(64));
                Files.write(file, mapper.writeValueAsBytes(registration));
                assertThrows(IllegalStateException.class, () -> ProjectOperations.publish(version, requestId,
                        environment, database::open, output, output));

                registration.put("configurationDigest", digest);
                registration.put("publisherAccountId", UUID.randomUUID().toString());
                Files.write(file, mapper.writeValueAsBytes(registration));
                var forbidden = assertThrows(DocumentCommandException.class, () -> ProjectOperations.publish(
                        version, requestId, environment, database::open, output, output));
                assertEquals(DocumentCommandException.Code.ACTION_FORBIDDEN, forbidden.code());
                assertEquals(previousVersions, database.count("TEMPLATE_VERSION"));
                assertEquals(previousAudits, database.count("AUDIT_EVENT"));

                registration.put("publisherAccountId", database.user.toString());
                Files.write(file, mapper.writeValueAsBytes(registration));
                ProjectOperations.publish(version, requestId, environment, database::open, output, output);
                try (var connection = database.open(); var query = connection.prepareStatement(
                        "SELECT actor_id, request_id, configuration_digest, evidence_reference FROM AUDIT_EVENT "
                                + "WHERE target_id = ? AND action = 'TEMPLATE_PUBLISHED'")) {
                    query.setString(1, version.toString());
                    try (var row = query.executeQuery()) {
                        assertTrue(row.next());
                        assertEquals(database.user.toString(), row.getString("actor_id"));
                        assertEquals(requestId.toString(), row.getString("request_id"));
                        assertEquals(digest, row.getString("configuration_digest"));
                        assertEquals(evidence, row.getString("evidence_reference"));
                        assertFalse(row.next());
                    }
                }
            }
            try (var connection = database.open(); var statement = connection.createStatement();
                 var row = statement.executeQuery("SELECT count(*) FROM LOGIN_SESSION WHERE revoked_at IS NULL")) {
                assertTrue(row.next());
                assertEquals(0, row.getInt(1));
            }
        }
    }
}
