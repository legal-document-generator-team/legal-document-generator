package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = {"legal.auth.enabled", "legal.d01.flow.enabled",
        "legal.documents.permanent-delete.enabled"}, havingValue = "true")
final class JdbcDocumentPurge {
    private final JdbcSessionService.Connections connections;
    private final JdbcSessionService sessions;

    JdbcDocumentPurge(JdbcSessionService.Connections connections, JdbcSessionService sessions) {
        this.connections = connections;
        this.sessions = sessions;
    }

    /** A schema-wide app grant would let it forge the private trigger authorization. */
    @PostConstruct
    void requirePrivateGuard() throws SQLException {
        try (var connection = connections.open()) {
            connection.setAutoCommit(false);
            try (var probe = connection.createStatement()) {
                for (String sql : List.of(
                        "SELECT connection_id FROM DOCUMENT_PURGE_GUARD WHERE FALSE",
                        "INSERT INTO DOCUMENT_PURGE_GUARD SELECT 0,'' WHERE FALSE",
                        "UPDATE DOCUMENT_PURGE_GUARD SET document_id='' WHERE FALSE",
                        "DELETE FROM DOCUMENT_PURGE_GUARD WHERE FALSE")) {
                    try {
                        probe.execute(sql);
                    } catch (SQLException denied) {
                        if (denied.getErrorCode() == 1142 || denied.getErrorCode() == 1143) continue;
                        throw denied;
                    }
                    throw new IllegalStateException("The application account must have no purge guard privileges");
                }
            } finally {
                connection.rollback();
            }
        }
    }

    String delete(String token, UUID documentId) {
        try (var connection = connections.open()) {
            connection.setAutoCommit(false);
            try {
                var session = sessions.recordSession(connection, token);
                try (var purge = connection.prepareStatement("CALL purge_document(?,?,?)")) {
                    purge.setString(1, documentId.toString());
                    purge.setString(2, session.principal().userId().toString());
                    purge.setString(3, session.sessionId().toString());
                    String outcome;
                    try (var result = purge.executeQuery()) {
                        if (!result.next()) throw new SQLException("Document purge returned no outcome");
                        outcome = result.getString(1);
                    }
                    if ("DELETED".equals(outcome)) {
                        connection.commit();
                    } else {
                        connection.rollback();
                    }
                    return outcome;
                }
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            }
        } catch (SQLException failure) {
            throw new JdbcSessionService.Unavailable();
        }
    }
}
