package io.github.snipeit.jira.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.settings.ConnectionStore;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import javax.net.ssl.SSLException;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** The only class that talks to Snipe-IT. Paths are relative to {@code /api/v1/}. */
@Named
public class SnipeItClient {
    public static final int PAGE_SIZE = 50;
    private static final int MAX_RESPONSE_BYTES = 4 * 1024 * 1024;
    private static final ObjectMapper JSON = new ObjectMapper();

    private final ConnectionStore connections;
    private static final Duration EDITION_KNOWN_FOR = Duration.ofMinutes(10);

    /** Which Snipe-IT answered at an address, and when. */
    private record Edition(URI baseUri, boolean customized, long checkedAt) {
    }

    private volatile Edition edition;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    @Inject
    public SnipeItClient(ConnectionStore connections) {
        this.connections = connections;
    }

    public static String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value.trim(), StandardCharsets.UTF_8);
    }

    /** Offset of the page after this one, or -1 when it was the last. */
    public static int nextOffset(JsonNode page, int offset) {
        int next = offset + page.path("rows").size();
        return next > offset && next < page.path("total").asLong() ? next : -1;
    }

    public URI baseUri() {
        return connection().baseUri();
    }

    public JsonNode get(String path) {
        return requireFound(exchange(connection(), "GET", path, null));
    }

    /** Whether this is the customized Snipe-IT, which prints handover forms and workshop labels. */
    public boolean isCustomized() {
        URI baseUri = baseUri();
        Edition known = edition;
        if (known == null || !known.baseUri().equals(baseUri) || System.nanoTime() - known.checkedAt() > EDITION_KNOWN_FOR.toNanos()) {
            known = new Edition(baseUri, askWhetherCustomized(), System.nanoTime());
            edition = known;
        }
        return known.customized();
    }

    private boolean askWhetherCustomized() {
        try {
            return getExtra("maintenances/form-options").path("payload").path("sent_via").isArray();
        } catch (SnipeItException e) {
            throw e; // No usable answer, so nothing is known.
        } catch (ApiException e) {
            return false; // A normal Snipe-IT looks for a maintenance with that name and finds none.
        }
    }

    /** For what only the customized Snipe-IT has. */
    public JsonNode getExtra(String path) {
        return requireFound(json(requireExtra(request(connection(), "GET", path, null))));
    }

    private static Reply requireExtra(Reply reply) {
        if (reply.status() == 404) {
            throw ApiException.notFound("This needs the customized Snipe-IT, which prints forms and labels.");
        }
        return reply;
    }

    private static JsonNode requireFound(JsonNode body) {
        // Snipe-IT answers HTTP 200 for items that do not exist or are not visible to the API user.
        if (isError(body)) throw ApiException.notFound("Snipe-IT: " + reason(body));
        return body;
    }

    public JsonNode list(String path, int offset) {
        return requireRows(get(path + (path.contains("?") ? "&" : "?") + "limit=" + PAGE_SIZE + "&offset=" + offset));
    }

    /** Sends a change and returns what was changed. Snipe-IT's own reason is passed on when it refuses. */
    public JsonNode send(String method, String path, ObjectNode body) {
        JsonNode answer = exchange(connection(), method, path, body);
        if (isError(answer)) throw ApiException.badRequest("Snipe-IT refused the change: " + reason(answer));
        if (!"success".equals(answer.path("status").asText())) {
            throw new SnipeItException("Snipe-IT did not confirm the change");
        }
        return answer.path("payload");
    }

    /** Sends a request that is answered with a PDF. */
    public byte[] pdf(String path, ObjectNode body) {
        Reply reply = requireExtra(request(connection(), "POST", path, body));
        if (new String(reply.body(), 0, Math.min(4, reply.body().length), StandardCharsets.US_ASCII).equals("%PDF")) return reply.body();
        throw ApiException.badRequest("Snipe-IT could not print the form: " + reason(json(reply)));
    }

    /** Checks a connection before it is saved. */
    public void verify(SnipeItConnection connection) {
        JsonNode body = exchange(connection, "GET", "hardware?limit=1", null);
        if (isError(body)) throw new SnipeItException("Snipe-IT rejected the request. Check the API user's permissions.");
        requireRows(body);
        edition = null; // Saving the connection again also notices an upgraded Snipe-IT.
    }

    private SnipeItConnection connection() {
        return connections.load().orElseThrow(() -> ApiException.conflict("The Snipe-IT connection is not configured"));
    }

    private record Reply(int status, byte[] body) {
    }

    private JsonNode exchange(SnipeItConnection connection, String method, String path, ObjectNode body) {
        return json(request(connection, method, path, body));
    }

    private static JsonNode json(Reply reply) {
        int status = reply.status();
        // 422 carries validation messages in the same shape as a refused change.
        if (status != 422 && (status < 200 || status > 299)) throw new SnipeItException(describe(status));
        try {
            JsonNode root = JSON.readTree(reply.body());
            if (root == null || !root.isObject()) throw new SnipeItException("Snipe-IT returned an invalid response");
            if (status == 422) ((ObjectNode) root).put("status", "error");
            return plainText(root);
        } catch (IOException e) {
            throw new SnipeItException(describe(e), e);
        }
    }

    private Reply request(SnipeItConnection connection, String method, String path, ObjectNode body) {
        HttpRequest request = HttpRequest.newBuilder(connection.baseUri().resolve("api/v1/" + path))
                .timeout(Duration.ofSeconds(15))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + connection.apiToken())
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        try {
            HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream stream = response.body()) {
                byte[] bytes = stream.readNBytes(MAX_RESPONSE_BYTES + 1);
                if (bytes.length > MAX_RESPONSE_BYTES) throw new SnipeItException("The Snipe-IT response is too large");
                return new Reply(response.statusCode(), bytes);
            }
        } catch (IOException e) {
            throw new SnipeItException(describe(e), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SnipeItException("The Snipe-IT request was interrupted", e);
        }
    }

    /**
     * Snipe-IT HTML-escapes every string and renders notes from Markdown to HTML. Undo both here so the
     * rest of the plugin works with plain text and never writes escaped values back.
     */
    private static JsonNode plainText(JsonNode node) {
        if (node instanceof ObjectNode object) {
            object.properties().forEach(entry -> entry.setValue(plainText(entry.getValue())));
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) array.set(i, plainText(array.get(i)));
        } else if (node.isTextual()) {
            return TextNode.valueOf(node.textValue().replaceAll("<[^>]*>", "")
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                    .replace("&#039;", "'").replace("&amp;", "&"));
        }
        return node;
    }

    private static JsonNode requireRows(JsonNode page) {
        if (!page.path("rows").isArray() || !page.path("total").isIntegralNumber()) {
            throw new SnipeItException("Snipe-IT returned an invalid list. Check that the address serves the Snipe-IT API.");
        }
        return page;
    }

    private static boolean isError(JsonNode body) {
        // Assets have a "status" object of their own; only a text value is an API outcome.
        return "error".equals(body.path("status").textValue());
    }

    private static String reason(JsonNode body) {
        List<String> reasons = new ArrayList<>();
        JsonNode messages = body.hasNonNull("messages") ? body.path("messages") : body.path("message");
        collectText(messages, reasons);
        String text = String.join(" ", reasons);
        return text.isBlank() ? "no reason given" : text.substring(0, Math.min(text.length(), 300));
    }

    private static void collectText(JsonNode node, List<String> into) {
        if (node.isTextual()) into.add(node.textValue());
        else node.forEach(child -> collectText(child, into));
    }

    private static String describe(int status) {
        String advice = switch (status) {
            case 401 -> "Check that the API token is valid and has not expired.";
            case 403 -> "Check the API user's permissions.";
            case 404 -> "The item does not exist, or the site address is wrong.";
            case 429 -> "Too many requests. Wait a minute and try again.";
            default -> status >= 300 && status < 400
                    ? "The server redirected the request. Enter the final site address."
                    : "Check Snipe-IT and its reverse proxy.";
        };
        return "Snipe-IT returned HTTP " + status + ". " + advice;
    }

    private static String describe(IOException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof UnknownHostException || cause instanceof UnresolvedAddressException) {
                return "Jira could not resolve the Snipe-IT hostname. Check DNS on the Jira server.";
            }
        }
        if (error instanceof SSLException) return "TLS with Snipe-IT failed. Check its certificate and Jira's Java truststore.";
        if (error instanceof HttpTimeoutException) return "The Snipe-IT connection timed out. Check network access from the Jira server.";
        if (error instanceof ConnectException) return "Jira could not connect to Snipe-IT. Check the address, port and firewall.";
        if (error instanceof JsonProcessingException) return "Snipe-IT did not return JSON. Check that the address is not a login or proxy page.";
        return "Jira could not read the Snipe-IT response.";
    }
}
