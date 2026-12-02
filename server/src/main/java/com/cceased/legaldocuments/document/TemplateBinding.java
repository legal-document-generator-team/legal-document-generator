package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Handoff boundary to the template owner (吕 / T14). This slice must not invent a published
 * template or claim legal verification, so production wiring is supplied with the real
 * template catalogue; tests use an explicit controlled double.
 *
 * <p>Creation requires a published, applicable version. Confirmation requires that the saved
 * content satisfies the checks bound to that same template version. Neither call grants
 * document permission, which is checked separately in the same transaction.</p>
 */
public interface TemplateBinding {
    boolean isPublishedAndApplicable(UUID templateVersionId);

    /** Returns safe issue codes for missing or conflicting fields; empty means acceptable. */
    List<String> validateContent(UUID templateVersionId, DraftPatchMerger.DraftContent content);

    default Optional<TemplateConfiguration> find(Connection connection, UUID templateVersionId) throws SQLException {
        return Optional.empty();
    }

    default boolean isPublishedAndApplicable(Connection connection, UUID templateVersionId) throws SQLException {
        return isPublishedAndApplicable(templateVersionId);
    }

    default List<String> validateContent(Connection connection, UUID templateVersionId,
                                          DraftPatchMerger.DraftContent content) throws SQLException {
        return validateContent(templateVersionId, content);
    }
}
