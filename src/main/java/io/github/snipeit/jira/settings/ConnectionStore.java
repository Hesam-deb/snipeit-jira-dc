package io.github.snipeit.jira.settings;

import com.atlassian.jira.security.secrets.JiraSecretStorage;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.snipeit.jira.client.SnipeItConnection;
import io.github.snipeit.jira.ApiException;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import java.util.Optional;

/** Keeps the connection in Jira's encrypted secret storage. */
@Named
public class ConnectionStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    // Unchanged since 0.2.5, so upgrades keep their connection.
    private static final String SECRET_ID = "io.github.snipeit.snipeit-jira-dc.connection.v2";

    private final JiraSecretStorage secrets;

    @Inject
    public ConnectionStore(@ComponentImport JiraSecretStorage secrets) {
        this.secrets = secrets;
    }

    public Optional<SnipeItConnection> load() {
        return secrets.get(SECRET_ID).map(stored -> {
            try {
                JsonNode value = JSON.readTree(stored);
                return SnipeItConnection.of(value.path("baseUrl").asText(), value.path("apiToken").asText());
            } catch (JsonProcessingException e) {
                throw new IllegalStateException("The saved Snipe-IT connection is unreadable; save it again");
            }
        });
    }

    /** A blank token keeps the saved one, but only for the same address, so it cannot be sent to another server. */
    public SnipeItConnection withSavedToken(String baseUrl, String apiToken) {
        if (apiToken != null && !apiToken.isBlank()) return SnipeItConnection.of(baseUrl, apiToken);
        SnipeItConnection saved = load().orElseThrow(() -> ApiException.badRequest("Enter an API token"));
        SnipeItConnection updated = SnipeItConnection.of(baseUrl, saved.apiToken());
        if (!updated.baseUri().equals(saved.baseUri())) {
            throw ApiException.badRequest("Enter the API token again when changing the address");
        }
        return updated;
    }

    public void save(SnipeItConnection connection) {
        String value = JSON.createObjectNode()
                .put("baseUrl", connection.baseUri().toString())
                .put("apiToken", connection.apiToken())
                .toString();
        secrets.put(SECRET_ID, value);
        // put() is silently ignored while secret storage is disabled.
        if (!secrets.get(SECRET_ID).equals(Optional.of(value))) {
            throw ApiException.conflict("Jira did not store the connection. Check that Jira secret storage is enabled.");
        }
    }
}
