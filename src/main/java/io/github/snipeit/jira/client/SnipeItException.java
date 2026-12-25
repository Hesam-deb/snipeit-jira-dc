package io.github.snipeit.jira.client;

import io.github.snipeit.jira.ApiException;

/** Snipe-IT could not be reached or gave an unusable answer. The message is meant for administrators. */
public class SnipeItException extends ApiException {
    public SnipeItException(String message) {
        super(502, message);
    }

    public SnipeItException(String message, Throwable cause) {
        this(message);
        initCause(cause);
    }
}
