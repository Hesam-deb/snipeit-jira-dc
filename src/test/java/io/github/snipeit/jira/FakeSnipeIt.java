package io.github.snipeit.jira;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import io.github.snipeit.jira.client.SnipeItClient;
import io.github.snipeit.jira.client.SnipeItConnection;
import io.github.snipeit.jira.settings.ConnectionStore;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A local HTTP server that answers by path prefix, so tests cover the real client. */
public final class FakeSnipeIt implements AutoCloseable {
    private static final String API = "/inventory/api/v1/";

    public final List<String> requests = new ArrayList<>();
    public final List<JsonNode> bodies = new ArrayList<>();
    public final ConnectionStore connections = new ConnectionStore(Fixtures.secrets());
    public final SnipeItClient client = new SnipeItClient(connections);
    public String authorization;
    private final Map<String, Object[]> answers = new LinkedHashMap<>();
    private final HttpServer server;

    public FakeSnipeIt() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext(API, exchange -> {
            String request = exchange.getRequestMethod() + " " + exchange.getRequestURI().toString().substring(API.length());
            requests.add(request);
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] sent = exchange.getRequestBody().readAllBytes();
            if (sent.length > 0) bodies.add(new ObjectMapper().readTree(sent));
            Object[] answer = answers.entrySet().stream().filter(entry -> request.startsWith(entry.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(new Object[]{404, "{}"});
            byte[] body = answer[1].toString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders((int) answer[0], body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        connections.save(connection());
    }

    public SnipeItConnection connection() {
        return SnipeItConnection.of("http://127.0.0.1:" + server.getAddress().getPort() + "/inventory", "secret-token");
    }

    /** The first matching prefix wins, e.g. {@code "GET hardware/42"}. */
    public FakeSnipeIt on(String requestPrefix, int status, String json) {
        answers.put(requestPrefix, new Object[]{status, json});
        return this;
    }

    public FakeSnipeIt on(String requestPrefix, String json) {
        return on(requestPrefix, 200, json);
    }

    public static String page(int total, String... rows) {
        return "{\"total\":" + total + ",\"rows\":[" + String.join(",", rows) + "]}";
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
