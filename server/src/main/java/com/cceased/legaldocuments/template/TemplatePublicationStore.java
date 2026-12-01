package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.template.TemplatePublications.Publication;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistent publication boundary. All methods use the caller's connection and transaction. */
public interface TemplatePublicationStore {
    /**
     * Append the immutable publication and its audit entry atomically. Obtain the exact approved
     * evidence by publication UUID from the same trusted registration used by the publication use case.
     * Include the evidence reference and verified configuration digest in the publication audit.
     */
    void append(Connection connection, Publication publication, UUID requestId)
            throws SQLException, PublicationConflictException;

    Optional<Publication> find(Connection connection, UUID templateVersionId) throws SQLException;
    Optional<Publication> find(Connection connection, String documentType, String templateId, int versionNo)
            throws SQLException;
    List<Publication> listHistory(Connection connection, String documentType, String templateId)
            throws SQLException;

    final class PublicationConflictException extends Exception {
        public PublicationConflictException() {
            super("Template publication conflicts with an existing record");
        }
    }
}
