package io.github.snipeit.jira.assets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.mustachejava.DefaultMustacheFactory;
import com.github.mustachejava.Mustache;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.settings.ProjectSettings;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Projects Snipe-IT JSON onto the fields people may see. Raw API JSON never reaches the browser. */
public final class AssetViews {
    /** Fields shown in the details, in display order. */
    static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        LABELS.put("name", "Name");
        LABELS.put("asset_tag", "Asset tag");
        LABELS.put("serial", "Serial");
        LABELS.put("category", "Category");
        LABELS.put("manufacturer", "Manufacturer");
        LABELS.put("model", "Model");
        LABELS.put("model_number", "Model number");
        LABELS.put("status_label", "Status");
        LABELS.put("assigned_to", "Assigned to");
        LABELS.put("location", "Location");
        LABELS.put("rtd_location", "Default location");
        LABELS.put("company", "Company");
        LABELS.put("qty", "Quantity");
        LABELS.put("seats", "Seats");
        LABELS.put("remaining", "Remaining");
        LABELS.put("order_number", "Order number");
        LABELS.put("purchase_date", "Purchase date");
        LABELS.put("purchase_cost", "Purchase cost");
        LABELS.put("warranty_months", "Warranty");
        LABELS.put("expiration_date", "Expiration date");
        LABELS.put("notes", "Notes");
    }

    private static final ObjectMapper JSON = new ObjectMapper();
    // Keyed by administrator-written templates, so it stays small.
    private static final Map<String, Mustache> TEMPLATES = new ConcurrentHashMap<>();
    private static final DefaultMustacheFactory MUSTACHE = new DefaultMustacheFactory() {
        @Override
        public Reader getReader(String name) {
            throw new IllegalArgumentException("Partials could read server files");
        }

        @Override
        public void encode(String value, Writer writer) {
            try {
                writer.write(value); // The browser renders titles as text, not HTML.
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    };

    public record Field(String label, String value) {
    }

    private AssetViews() {
    }

    public static AssetSummary summary(AssetType type, JsonNode asset, ProjectSettings settings, URI snipeIt, boolean portal) {
        AssetRef ref = new AssetRef(type, asset.path("id").asLong());
        String title = title(asset, settings);
        if (portal) {
            return new AssetSummary(ref, type, title, categoryId(asset), null, null, null, null, null, null, null, null, null);
        }
        return new AssetSummary(ref, type, title, categoryId(asset), text(asset, "category"), text(asset, "asset_tag"),
                text(asset, "serial"), text(asset, "manufacturer"), text(asset, "model_number"), text(asset, "assigned_to"),
                text(asset, "status_label"), asset.path("status_label").path("status_meta").asText(),
                snipeIt.resolve(ref.path()).toString());
    }

    public static List<Field> fields(JsonNode asset, ProjectSettings settings) {
        List<Field> fields = new ArrayList<>();
        LABELS.forEach((key, label) -> {
            String value = text(asset, key);
            if (!value.isEmpty()) fields.add(new Field(label, value));
        });
        asset.path("custom_fields").properties().forEach(custom -> {
            if (settings.visibleFields().contains(custom.getValue().path("field").asText())) {
                fields.add(new Field(custom.getKey(), text(custom.getValue(), "value")));
            }
        });
        return fields;
    }

    public static String title(JsonNode asset, ProjectSettings settings) {
        // Only displayable fields are in scope, so a template cannot expose anything else.
        Map<String, Object> scope = new HashMap<>();
        scope.put("id", asset.path("id").asLong());
        LABELS.keySet().forEach(key -> {
            if (asset.hasNonNull(key)) scope.put(key, JSON.convertValue(asset.get(key), Object.class));
        });
        Map<String, Object> custom = new HashMap<>();
        asset.path("custom_fields").properties().forEach(field -> {
            if (settings.visibleFields().contains(field.getValue().path("field").asText())) {
                custom.put(field.getKey(), JSON.convertValue(field.getValue(), Object.class));
            }
        });
        scope.put("custom_fields", custom);

        // "{{name}} ({{asset_tag}})" leaves "Photoshop ()" for untagged items and " (IT-42)" for unnamed assets.
        String title = template(settings.titleTemplate()).execute(new StringWriter(), scope).toString()
                .replaceAll("\\(\\s*\\)", "").trim()
                .replaceFirst("^\\(([^()]*)\\)$", "$1");
        if (title.matches(".*[\\p{L}\\p{N}].*")) return title;
        return "Item " + asset.path("id").asLong();
    }

    /** Fails when an administrator's template cannot be compiled. */
    public static void validateTemplate(String template) {
        try {
            template(template);
        } catch (RuntimeException e) {
            throw ApiException.badRequest("The title template is not valid Mustache");
        }
    }

    private static Mustache template(String template) {
        return TEMPLATES.computeIfAbsent(template, source -> MUSTACHE.compile(new StringReader(source), "asset-title"));
    }

    static long categoryId(JsonNode asset) {
        return asset.path("category").path("id").asLong();
    }

    /** Snipe-IT returns either plain values, {@code {id, name}} or {@code {date, formatted}}. */
    static String text(JsonNode parent, String key) {
        JsonNode value = parent.path(key);
        if (value.isObject()) value = value.hasNonNull("name") ? value.path("name") : value.path("formatted");
        return value.isNull() ? "" : value.asText();
    }
}
