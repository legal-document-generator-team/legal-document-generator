package com.cceased.legaldocuments.export;

import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Access;
import com.cceased.legaldocuments.auth.DocumentAuthorizationPolicy.Grant;
import com.cceased.legaldocuments.auth.JdbcDocumentAuthorization;
import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.document.D01CourtContent;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.export.D01ExportVersions.ApprovedContentException;
import com.cceased.legaldocuments.export.D01ExportVersions.ContentFailure;
import com.cceased.legaldocuments.export.D01ExportVersions.Target;
import com.cceased.legaldocuments.template.TemplatePublicationStore;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.UUID;
import tools.jackson.databind.json.JsonMapper;

/** Request-bound D01 source using a fresh account/document transaction for each decision. */
final class JdbcD01ExportSource implements SpecifiedVersionExport.Source {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final JdbcSessionService.Connections connections;
    private final JdbcDocumentAuthorization authorization;
    private final D01ExportVersions versions;
    private final TemplatePublicationStore publications;
    private final String token;

    JdbcD01ExportSource(JdbcSessionService.Connections connections, JdbcDocumentAuthorization authorization,
                        D01ExportVersions versions, TemplatePublicationStore publications, String token) {
        this.connections = connections;
        this.authorization = authorization;
        this.versions = versions;
        this.publications = publications;
        this.token = token;
    }

    @Override
    public <T> T read(UUID documentId, UUID versionId, SpecifiedVersionExport.Read<T> read) throws IOException {
        try (Connection connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                Access access = authorization.readCurrentExportAccess(connection, token, documentId);
                var target = canSeeTarget(access) ? versions.readTarget(connection, documentId, versionId) : null;
                T result = read.apply(new SpecifiedVersionExport.Current(access, target),
                        () -> readInput(connection, documentId, versionId, target));
                connection.commit();
                return result;
            } catch (SQLException | IOException | RuntimeException failure) {
                try {
                    connection.rollback();
                } catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        } catch (SQLException failure) {
            throw new IOException("Could not read current export state", failure);
        }
    }

    private static boolean canSeeTarget(Access access) {
        return access != null && access.authenticated()
                && (access.grants().contains(Grant.VIEW) || access.grants().contains(Grant.EXPORT));
    }

    private SpecifiedVersionExport.RenderInput readInput(Connection connection, UUID documentId, UUID versionId,
                                                         Target target) throws IOException {
        try {
            var content = versions.readApprovedContent(connection, documentId, versionId);
            if (content == null) {
                throw new ApprovedContentException(ContentFailure.BODY_NOT_FOUND);
            }
            if (!documentId.equals(content.documentId()) || !versionId.equals(content.versionId())
                    || target.versionNo() != content.versionNo()
                    || !target.templateVersionId().equals(content.templateVersionId())) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
            var publication = publications.find(connection, target.templateVersionId())
                    .orElseThrow(() -> new ApprovedContentException(ContentFailure.VERSION_MISMATCH));
            var template = publication.configuration();
            if (!target.templateVersionId().equals(publication.templateVersionId())
                    || !TemplateConfiguration.supportsDocumentType(template.documentType())
                    || !new HashSet<>(template.sections()).equals(content.sections().keySet())) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
            var layout = new DocxRenderer.Layout(template.layout().title(), template.sections().stream()
                    .map(key -> new DocxRenderer.Section(key, template.layout().headings().get(key)))
                    .toList(), true);
            var courtForm = template.layout().courtForm();
            var structured = courtForm == null ? null : JSON.valueToTree(content.structured());
            if (courtForm != null && !D01CourtContent.matchesFrozen(template, structured)) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
            if (courtForm == null && content.structured().values().stream().anyMatch(value -> !value.isString())) {
                throw new ApprovedContentException(ContentFailure.VERSION_MISMATCH);
            }
            return new SpecifiedVersionExport.RenderInput(content.documentId(), content.versionNo(), layout,
                    new DocxRenderer.VersionContent(content.versionId().toString(), content.sections()),
                    courtForm, structured, template.documentType(), template.layout().contractDocxSha256(),
                    Boolean.TRUE.equals(template.layout().originalContract()));
        } catch (SQLException | ApprovedContentException failure) {
            throw new IOException("Could not read approved export content", failure);
        }
    }
}
