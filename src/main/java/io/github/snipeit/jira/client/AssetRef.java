package io.github.snipeit.jira.client;

import com.fasterxml.jackson.annotation.JsonValue;
import io.github.snipeit.jira.ApiException;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** An inventory item as stored in Jira text fields, e.g. {@code snipeit_hardware_42}. */
public record AssetRef(AssetType type, long id) {
    private static final Pattern FORMAT =
            Pattern.compile("snipeit_(hardware|licenses|accessories|consumables)_([1-9][0-9]{0,17})");
    private static final int MAX_PER_FIELD = 100;

    /** Also used by JAX-RS to convert path parameters. */
    public static AssetRef fromString(String value) {
        var match = FORMAT.matcher(value);
        if (!match.matches()) throw ApiException.badRequest("Invalid asset reference");
        return new AssetRef(AssetType.valueOf(match.group(1)), Long.parseLong(match.group(2)));
    }

    public static List<AssetRef> parseAll(String value) {
        if (value == null || value.isBlank()) return List.of();
        var refs = new LinkedHashSet<AssetRef>();
        for (String token : value.trim().split("[\\s,]+")) refs.add(fromString(token));
        if (refs.size() > MAX_PER_FIELD) {
            throw ApiException.badRequest("At most " + MAX_PER_FIELD + " assets can be linked per field");
        }
        return List.copyOf(refs);
    }

    public static String format(Collection<AssetRef> refs) {
        return refs.stream().map(AssetRef::toString).collect(Collectors.joining(" "));
    }

    /** API path relative to {@code /api/v1/}. */
    public String path() {
        return type + "/" + id;
    }

    @JsonValue
    @Override
    public String toString() {
        return "snipeit_" + type + "_" + id;
    }
}
