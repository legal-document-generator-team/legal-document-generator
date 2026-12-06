package com.cceased.legaldocuments.template;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import com.cceased.legaldocuments.auth.SessionConfiguration;
import com.cceased.legaldocuments.export.ContractDocx;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Clock;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/** Local, explicit deployment commands. No web routes or Flyway actions. */
public final class ProjectOperations {
    private ProjectOperations() {}

    public static int run(String[] args, Map<String, String> environment, PrintStream out, PrintStream err) {
        if (!(args.length == 1 && args[0].equals("--project-operation=check-database"))
                && !(args.length == 3 && args[0].equals("--project-operation=publish"))) {
            err.println("Invalid project operation.");
            return 2;
        }
        try {
            DriverManager.setLoginTimeout(5);
            var connections = SessionConfiguration.legalConnections(environment.get("LEGAL_DB_URL"),
                    environment.get("LEGAL_DB_USER"), environment.get("LEGAL_DB_PASSWORD"));
            if (args.length == 1) {
                try (var connection = connections.open()) {
                    if (!connection.isValid(5)) throw new SQLException("Database connection unavailable");
                }
                out.println("Project database connection verified.");
            } else {
                publish(UUID.fromString(args[1]), UUID.fromString(args[2]), environment, connections, out, err);
            }
            return 0;
        } catch (IOException | SQLException | RuntimeException failure) {
            err.println("Project operation failed. Check the protected configuration, privileges and evidence.");
            return 1;
        }
    }

    static void publish(UUID version, UUID requestId, Map<String, String> environment,
                        JdbcSessionService.Connections connections, PrintStream out, PrintStream err) throws IOException {
        var registration = D01PublicationRegistration.loadForProject(
                Path.of(required(environment, "PROJECT_RELEASE_ROOT"), version.toString(), "registration.json"),
                version);
        var request = registration.request(version);
        var configuration = request.configuration();
        var courtForm = configuration.layout().courtForm();
        String assetDigest = courtForm == null ? null : courtForm.sha256();
        if (assetDigest != null) {
            Path asset = Path.of(required(environment, "PROJECT_COURT_ASSETS"), assetDigest + ".docx");
            if (!assetDigest.equals(digest(asset))) throw new IOException("Court resource does not match");
        }
        if (configuration.layout().contractDocxSha256() != null) {
            ContractDocx.verify(configuration);
            assetDigest = configuration.layout().contractDocxSha256();
        }
        Clock clock = Clock.systemUTC();
        var sessions = new JdbcSessionService(connections, clock);
        var service = new JdbcTemplatePublicationService(connections, sessions,
                new JdbcTemplatePublicationStore(registration), registration, clock);
        char[] password = required(environment, "PROJECT_PUBLISHER_PASSWORD").toCharArray();
        JdbcSessionService.Login login;
        try {
            login = sessions.login(required(environment, "PROJECT_PUBLISHER_LOGIN"), password);
        } finally {
            Arrays.fill(password, '\0');
        }
        try {
            service.publish(login.accessToken(), request, requestId);
            out.println("Published version=" + version + " requestId=" + requestId
                    + " configurationSha256=" + JdbcTemplatePublicationService.configurationDigest(configuration)
                    + (assetDigest == null ? "" : " assetSha256=" + assetDigest));
        } finally {
            try {
                sessions.logout(login.accessToken());
            } catch (JdbcSessionService.Unavailable | JdbcSessionService.Rejected failure) {
                err.println("Publication session cleanup could not be confirmed. requestId=" + requestId);
            }
        }
    }

    private static String required(Map<String, String> environment, String key) {
        String value = environment.get(key);
        if (value == null || value.isBlank()) throw new IllegalStateException("Required configuration is missing");
        return value;
    }

    private static String digest(Path asset) throws IOException {
        try (var input = Files.newInputStream(asset)) {
            byte[] bytes = input.readNBytes(8 * 1024 * 1024 + 1);
            if (bytes.length > 8 * 1024 * 1024) throw new IOException("Court resource exceeds size limit");
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is unavailable", unavailable);
        }
    }
}
