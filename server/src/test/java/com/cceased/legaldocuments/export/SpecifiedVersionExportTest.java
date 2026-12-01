package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Access;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Decision;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.ExportTarget;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.export.D01ExportVersions.Target;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class SpecifiedVersionExportTest {
    private static final UUID USER = new UUID(0, 1);
    private static final UUID DOCUMENT = new UUID(0, 2);
    private static final UUID OTHER_DOCUMENT = new UUID(0, 3);
    private static final UUID V1 = new UUID(0, 4);
    private static final UUID V2 = new UUID(0, 5);
    private static final UUID TEMPLATE = new UUID(0, 6);

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void exportOnlyCanWriteTheExactApprovedVersion(int versionNumber) throws Exception {
        UUID version = versionNumber == 1 ? V1 : V2;
        var allowed = current(access(true, Grant.EXPORT), target(version, true, version));
        var fixture = new Fixture(version, allowed, allowed, input(DOCUMENT, version));

        assertEquals(Decision.ALLOW, fixture.export());
        assertEquals(List.of("state1", "input", "state2", "write"), fixture.calls);
        String document = readDocumentText(fixture.bytes.toByteArray());
        assertTrue(document.contains(versionNumber == 1 ? "first fixture" : "second fixture"));
        assertFalse(document.contains(versionNumber == 1 ? "second fixture" : "first fixture"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("initialDenials")
    void initialDenialDoesNotReadBodyOrWrite(String scenario, SpecifiedVersionExport.Current first, Decision expected)
            throws IOException {
        var fixture = new Fixture(V2, first, first, input(DOCUMENT, V2));

        assertEquals(expected, fixture.export());
        assertEquals(List.of("state1"), fixture.calls);
        assertEquals(0, fixture.bytes.size());
        assertTrue(fixture.events.snapshots().isEmpty());
    }

    private static Stream<Arguments> initialDenials() {
        var exporter = access(true, Grant.EXPORT);
        var viewerExporter = access(true, Grant.VIEW, Grant.EXPORT);
        var approvedV2 = target(V2, true, V2);
        var borrowedDecision = target(V2, true, V1);
        var draftV2 = target(V2, false, V2);
        return Stream.of(
                Arguments.of("invalid session before target lookup result", current(access(false, Grant.EXPORT), null),
                        Decision.UNAUTHENTICATED),
                Arguments.of("missing target", current(exporter, null), Decision.NOT_FOUND),
                Arguments.of("foreign document",
                        current(exporter, new ExportTarget(OTHER_DOCUMENT, V2, true, V2)), Decision.NOT_FOUND),
                Arguments.of("different requested version", current(exporter, target(V1, true, V1)), Decision.NOT_FOUND),
                Arguments.of("no document rights", current(access(true), approvedV2), Decision.NOT_FOUND),
                Arguments.of("view only", current(access(true, Grant.VIEW), draftV2), Decision.ACTION_FORBIDDEN),
                Arguments.of("export only with draft v2", current(exporter, draftV2), Decision.NOT_FOUND),
                Arguments.of("view and export with draft v2", current(viewerExporter, draftV2), Decision.ILLEGAL_STATE),
                Arguments.of("export only with v1 approval for v2",
                        current(exporter, borrowedDecision), Decision.NOT_FOUND),
                Arguments.of("view and export with v1 approval for v2",
                        current(viewerExporter, borrowedDecision), Decision.ILLEGAL_STATE),
                Arguments.of("approved state without a decision",
                        current(viewerExporter, target(V2, true, null)), Decision.ILLEGAL_STATE));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("writeDenials")
    void checksFreshStateAtWriteAndDoesNotEmitPreparedBytes(
            String scenario, SpecifiedVersionExport.Current latest, Decision expected) throws IOException {
        var first = current(access(true, Grant.VIEW, Grant.EXPORT), target(V2, true, V2));
        var fixture = new Fixture(V2, first, latest, input(DOCUMENT, V2));

        assertEquals(expected, fixture.export());
        assertEquals(List.of("state1", "input", "state2"), fixture.calls);
        assertEquals(0, fixture.bytes.size());
        assertEquals(ExportEvent.Failure.WRITE_DENIED, fixture.events.snapshots().getFirst().failure());
    }

    private static Stream<Arguments> writeDenials() {
        var approved = target(V2, true, V2);
        return Stream.of(
                Arguments.of("export revoked with view remaining",
                        current(access(true, Grant.VIEW), approved), Decision.ACTION_FORBIDDEN),
                Arguments.of("all grants revoked", current(access(true), approved), Decision.NOT_FOUND),
                Arguments.of("session invalidated", current(access(false, Grant.VIEW, Grant.EXPORT), approved),
                        Decision.UNAUTHENTICATED),
                Arguments.of("same-version approval no longer present",
                        current(access(true, Grant.VIEW, Grant.EXPORT), target(V2, true, V1)), Decision.ILLEGAL_STATE),
                Arguments.of("target no longer present", current(access(true, Grant.EXPORT), null), Decision.NOT_FOUND));
    }

    @Test
    void unavailableOrMismatchedContentFailsWithoutSendingBytesOrDisclosingIdentifiers() {
        var allowed = current(access(true, Grant.EXPORT), target(V2, true, V2));
        for (var content : new SpecifiedVersionExport.RenderInput[]{null, input(OTHER_DOCUMENT, V2), input(DOCUMENT, V1)}) {
            var fixture = new Fixture(V2, allowed, allowed, content);

            IOException failure = assertThrows(IOException.class, fixture::export);
            assertFalse(failure.toString().contains(DOCUMENT.toString()));
            assertFalse(failure.toString().contains("fixture"));
            assertEquals(List.of("state1", "input"), fixture.calls);
            assertEquals(0, fixture.bytes.size());
            assertEquals(ExportEvent.Failure.INPUT_UNAVAILABLE, fixture.events.snapshots().getFirst().failure());
        }
    }

    @Test
    void renderFailureNeverInvokesWriteOrReturnsPreparedBytes() {
        var allowed = current(access(true, Grant.EXPORT), target(V2, true, V2));
        var invalidLayout = new DocxRenderer.Layout("Fictional", List.of(new DocxRenderer.Section("missing", "Missing")));
        var content = new SpecifiedVersionExport.RenderInput(DOCUMENT, 2, invalidLayout, input(DOCUMENT, V2).content());
        var fixture = new Fixture(V2, allowed, allowed, content);

        assertThrows(IOException.class, fixture::export);
        assertEquals(List.of("state1", "input"), fixture.calls);
        assertEquals(0, fixture.bytes.size());
        assertEquals(ExportEvent.Failure.RENDER_FAILED, fixture.events.snapshots().getFirst().failure());
    }

    @Test
    void changedTemplateBindingFailsTheFinalCheckWithoutRereadingBodyOrWriting() {
        var access = access(true, Grant.EXPORT);
        var approved = target(V2, true, V2);
        var latest = new SpecifiedVersionExport.Current(access, new Target(approved, 2, UUID.randomUUID()));
        var fixture = new Fixture(V2, current(access, approved), latest, input(DOCUMENT, V2));

        assertThrows(IOException.class, fixture::export);
        assertEquals(List.of("state1", "input", "state2"), fixture.calls);
        assertEquals(0, fixture.bytes.size());
        assertEquals(ExportEvent.Failure.WRITE_CHECK_FAILED, fixture.events.snapshots().getFirst().failure());
    }

    @Test
    void recordsAnOutputFailureAsAnAttemptAndKeepsTheDocumentDigest() {
        var allowed = current(access(true, Grant.EXPORT), target(V2, true, V2));
        var fixture = new Fixture(V2, allowed, allowed, input(DOCUMENT, V2));
        var export = new SpecifiedVersionExport(fixture, fixture.events, Clock.systemUTC());
        UUID requestId = UUID.randomUUID();

        assertThrows(IOException.class, () -> export.write(DOCUMENT, V2, requestId, (number, bytes) -> {
            throw new IOException("Synthetic stream failure");
        }));

        ExportEvent event = fixture.events.snapshots().getFirst();
        assertEquals(requestId, event.requestId());
        assertEquals(V2, event.versionId());
        assertEquals(ExportEvent.Status.WRITE_FAILED, event.status());
        assertEquals(ExportEvent.Failure.OUTPUT_FAILED, event.failure());
        assertEquals(64, event.docxDigest().length());
        assertNotNull(event.writtenAt());
    }

    private static Access access(boolean active, Grant... grants) {
        return new Access(USER, DOCUMENT, true, active, false, false, Set.of(grants));
    }

    private static SpecifiedVersionExport.Current current(Access access, ExportTarget target) {
        return new SpecifiedVersionExport.Current(access, target == null ? null :
                new Target(target, V1.equals(target.versionId()) ? 1 : 2, TEMPLATE));
    }

    private static ExportTarget target(UUID version, boolean approved, UUID decisionVersion) {
        return new ExportTarget(DOCUMENT, version, approved, decisionVersion);
    }

    private static SpecifiedVersionExport.RenderInput input(UUID document, UUID version) {
        return new SpecifiedVersionExport.RenderInput(document, version.equals(V1) ? 1 : 2,
                new DocxRenderer.Layout("Fictional", List.of(new DocxRenderer.Section("facts", "Facts"))),
                new DocxRenderer.VersionContent(version.toString(),
                        Map.of("facts", version.equals(V1) ? "first fixture" : "second fixture")));
    }

    private static String readDocumentText(byte[] bytes) throws Exception {
        try (var zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    var factory = DocumentBuilderFactory.newInstance();
                    factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(zip.readAllBytes()))
                            .getDocumentElement().getTextContent();
                }
            }
        }
        throw new AssertionError("DOCX document part missing");
    }

    private static final class Fixture implements SpecifiedVersionExport.Source {
        private final UUID version;
        private final SpecifiedVersionExport.Current first;
        private final SpecifiedVersionExport.Current latest;
        private final SpecifiedVersionExport.RenderInput input;
        private final List<String> calls = new ArrayList<>();
        private final InMemoryExportEvents events = new InMemoryExportEvents();
        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        private int stateReads;

        Fixture(UUID version, SpecifiedVersionExport.Current first, SpecifiedVersionExport.Current latest,
                SpecifiedVersionExport.RenderInput input) {
            this.version = version;
            this.first = first;
            this.latest = latest;
            this.input = input;
        }

        Decision export() throws IOException {
            return new SpecifiedVersionExport(this, events, Clock.systemUTC())
                    .write(DOCUMENT, version, UUID.randomUUID(), (number, file) -> {
                calls.add("write");
                bytes.write(file);
            });
        }

        @Override
        public <T> T read(UUID documentId, UUID versionId, SpecifiedVersionExport.Read<T> read) throws IOException {
            return read.apply(readCurrent(documentId, versionId), () -> readInput(documentId, versionId));
        }

        private SpecifiedVersionExport.Current readCurrent(UUID documentId, UUID versionId) {
            assertEquals(DOCUMENT, documentId);
            assertEquals(version, versionId);
            calls.add("state" + ++stateReads);
            return stateReads == 1 ? first : latest;
        }

        private SpecifiedVersionExport.RenderInput readInput(UUID documentId, UUID versionId) {
            assertEquals(DOCUMENT, documentId);
            assertEquals(version, versionId);
            calls.add("input");
            return input;
        }
    }
}
