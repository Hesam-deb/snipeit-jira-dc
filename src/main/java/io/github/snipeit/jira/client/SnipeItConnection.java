package io.github.snipeit.jira.client;

import io.github.snipeit.jira.ApiException;

import java.net.URI;

/** Server address and API token. Never serialized to a browser. */
public record SnipeItConnection(URI baseUri, String apiToken) {

    public static SnipeItConnection of(String baseUrl, String apiToken) {
        URI uri;
        try {
            uri = URI.create(baseUrl.trim().replaceFirst("/*$", "/"));
        } catch (IllegalArgumentException e) {
            throw invalidAddress();
        }
        boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
        if (!http || uri.getHost() == null || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw invalidAddress();
        }
        // Printable ASCII only: anything else, such as a pasted line break, is not a legal header value.
        if (!apiToken.trim().matches("[!-~]+")) throw ApiException.badRequest("Enter a valid API token");
        return new SnipeItConnection(uri, apiToken.trim());
    }

    private static ApiException invalidAddress() {
        return ApiException.badRequest("Enter the HTTP or HTTPS address of your Snipe-IT site, without /api/v1");
    }

    @Override
    public String toString() {
        return "SnipeItConnection[" + baseUri + "]";
    }
}
