package io.github.snipeit.jira.assets;

import com.atlassian.jira.user.ApplicationUser;
import com.fasterxml.jackson.databind.JsonNode;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.client.SnipeItClient;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.settings.AssetField;
import io.github.snipeit.jira.settings.SettingsStore;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Reads inventory. Every item passes the category and ownership checks of the {@link AssetContext}. */
@Named
public class Inventory {
    /** Upstream pages read to find a match before handing "load more" back to the user. */
    private static final int MAX_FILTERED_PAGES = 5;
    private static final int MAX_ASSIGNED_ITEMS = 1000;

    public enum OptionKind {
        users, categories, statuslabels, locations, fields, suppliers
    }

    public record Option(long id, String name, String email, String field) {
    }

    public record Event(String action, String date, String by, String target, String note) {
    }

    /** @param id seat id for licenses, checkout id for accessories, 0 for consumables, which cannot be returned */
    public record Assignment(long id, String name, long userId, boolean onAsset) {
    }

    private final SnipeItClient snipeIt;
    private final SettingsStore settings;

    @Inject
    public Inventory(SnipeItClient snipeIt, SettingsStore settings) {
        this.snipeIt = snipeIt;
        this.settings = settings;
    }

    public Page<AssetSummary> search(AssetContext context, String fieldId, AssetType type, String query, int offset) {
        List<AssetField> fields = context.fields(fieldId);
        if (!context.portal() || context.settings().portalAllAssets()) {
            return search(context, fields, type, query, offset, null);
        }
        return assignedTo(context, fields, type, query, offset, requireSnipeUser(context.user()));
    }

    public Page<AssetSummary> assignedTo(AssetContext context, List<AssetField> fields, AssetType type, String query,
                                         int offset, long snipeUserId) {
        // Snipe-IT has no endpoint for the consumables of a user.
        return type == AssetType.consumables ? Page.empty() : search(context, fields, type, query, offset, snipeUserId);
    }

    private Page<AssetSummary> search(AssetContext context, List<AssetField> fields, AssetType type, String query,
                                      int offset, Long snipeUserId) {
        List<AssetField> matching = fields.stream().filter(field -> field.types().contains(type)).toList();
        if (matching.isEmpty()) throw ApiException.forbidden("This inventory type is not enabled here");

        String path = snipeUserId == null ? type + "?search=" + SnipeItClient.encode(query)
                : userItems(snipeUserId, type) + "?";
        path += categoryFilter(type, matching);
        var baseUri = snipeIt.baseUri();
        List<AssetSummary> items = new ArrayList<>();
        int next = offset;
        for (int i = 0; i < MAX_FILTERED_PAGES && items.isEmpty() && next >= 0; i++) {
            JsonNode page = snipeIt.list(path, next);
            for (JsonNode asset : page.path("rows")) {
                if (!AssetContext.permits(matching, type, AssetViews.categoryId(asset))) continue;
                AssetSummary item = AssetViews.summary(type, asset, context.settings(), baseUri, context.portal());
                // The endpoints for a user's items ignore the search parameter.
                if (snipeUserId == null || matches(item, query)) items.add(item);
            }
            next = SnipeItClient.nextOffset(page, next);
        }
        // A user can hold the same accessory more than once.
        return new Page<>(items.stream().distinct().toList(), next);
    }

    /** Lets Snipe-IT filter where it can; only the hardware endpoint accepts several categories. */
    private static String categoryFilter(AssetType type, List<AssetField> fields) {
        if (fields.stream().anyMatch(field -> field.categories().isEmpty())) return "";
        Set<Long> categories = fields.stream().flatMap(field -> field.categories().stream()).collect(Collectors.toSet());
        if (type != AssetType.hardware && categories.size() > 1) return "";
        return "&category_id=" + categories.stream().map(String::valueOf).collect(Collectors.joining(","));
    }

    private static boolean matches(AssetSummary item, String query) {
        if (query == null || query.isBlank()) return true;
        String needle = query.trim().toLowerCase(Locale.ROOT);
        return Stream.of(item.title(), item.assetTag(), item.serial(), item.category(), item.manufacturer(), item.modelNumber())
                .anyMatch(text -> text != null && text.toLowerCase(Locale.ROOT).contains(needle));
    }

    /** Loads an item, or fails if it is outside what the context may see. */
    public JsonNode load(AssetContext context, String fieldId, AssetRef ref) {
        JsonNode asset = snipeIt.get(ref.path());
        if (!AssetContext.permits(context.fields(fieldId), ref.type(), AssetViews.categoryId(asset))) {
            throw ApiException.forbidden("This item is outside the configured asset categories");
        }
        if (context.portal() && !context.settings().portalAllAssets()
                && !isAssignedTo(ref, asset, requireSnipeUser(context.user()))) {
            throw ApiException.forbidden("This item is not assigned to you");
        }
        return asset;
    }

    public AssetSummary summary(AssetContext context, String fieldId, AssetRef ref) {
        return AssetViews.summary(ref.type(), load(context, fieldId, ref), context.settings(), snipeIt.baseUri(), context.portal());
    }

    private boolean isAssignedTo(AssetRef ref, JsonNode asset, long snipeUserId) {
        return switch (ref.type()) {
            case hardware -> asset.path("assigned_to").path("id").asLong() == snipeUserId
                    && asset.path("assigned_to").path("type").asText().equals("user");
            case consumables -> false;
            case licenses, accessories -> all(userItems(snipeUserId, ref.type())).stream()
                    .anyMatch(item -> item.path("id").asLong() == ref.id());
        };
    }

    private static String userItems(long snipeUserId, AssetType type) {
        return "users/" + snipeUserId + "/" + (type == AssetType.hardware ? "assets" : type);
    }

    /** Snipe-IT user for a Jira user: an explicit mapping, else the same email address. */
    public Optional<Long> snipeUser(ApplicationUser user) {
        Optional<Long> mapped = settings.snipeUserId(user.getKey());
        String email = user.getEmailAddress();
        if (mapped.isPresent() || email == null || email.isBlank()) return mapped;
        List<Long> matches = new ArrayList<>();
        for (JsonNode row : snipeIt.list("users?email=" + SnipeItClient.encode(email), 0).path("rows")) {
            if (row.path("email").asText().trim().equalsIgnoreCase(email.trim())) matches.add(row.path("id").asLong());
        }
        if (matches.size() > 1) {
            throw ApiException.conflict("Several Snipe-IT users share this email address. Ask an administrator to add a user mapping.");
        }
        return matches.stream().findFirst();
    }

    long requireSnipeUser(ApplicationUser user) {
        return snipeUser(user).orElseThrow(() -> ApiException.notFound(
                "You have no matching Snipe-IT user. Ask an administrator to check your email address or add a user mapping."));
    }

    public Page<Event> history(AssetRef ref, int offset) {
        return page(ref.path() + "/history", offset, row -> new Event(AssetViews.text(row, "action_type"),
                AssetViews.text(row, "created_at"), AssetViews.text(row, "created_by"), AssetViews.text(row, "target"),
                AssetViews.text(row, "note")));
    }

    public Page<Assignment> assignments(AssetRef ref, int offset) {
        return switch (ref.type()) {
            case licenses -> page(ref.path() + "/seats", offset, seat -> {
                boolean onAsset = seat.path("assigned_asset").path("id").asLong() > 0;
                return new Assignment(seat.path("id").asLong(), AssetViews.text(seat, onAsset ? "assigned_asset" : "assigned_user"),
                        seat.path("assigned_user").path("id").asLong(), onAsset);
            });
            case accessories -> page(ref.path() + "/checkedout", offset, checkout -> new Assignment(checkout.path("id").asLong(),
                    AssetViews.text(checkout, "assigned_to"), 0, false));
            // This endpoint returns every row whatever the offset, so there is never a second page.
            case consumables -> new Page<>(page(ref.path() + "/users", 0, row -> new Assignment(0,
                    AssetViews.text(row, "user"), 0, false)).items(), -1);
            case hardware -> throw ApiException.badRequest("Hardware has a single assignee");
        };
    }

    public Page<Option> options(OptionKind kind, String query, int offset) {
        Page<Option> page = page(kind + "?search=" + SnipeItClient.encode(query), offset, row -> new Option(row.path("id").asLong(),
                AssetViews.text(row, "name"), AssetViews.text(row, "email"), row.path("db_column_name").asText()));
        if (kind != OptionKind.fields || query == null) return page;
        // The custom fields endpoint returns everything and ignores the search.
        String needle = query.trim().toLowerCase(Locale.ROOT);
        return new Page<>(page.items().stream().filter(field -> field.name().toLowerCase(Locale.ROOT).contains(needle)).toList(), -1);
    }

    /** All rows of a list, for membership checks. */
    List<JsonNode> all(String path) {
        List<JsonNode> rows = new ArrayList<>();
        for (int offset = 0; offset >= 0; ) {
            if (offset >= MAX_ASSIGNED_ITEMS) throw ApiException.conflict("There are too many assignments to check");
            JsonNode page = snipeIt.list(path, offset);
            page.path("rows").forEach(rows::add);
            offset = SnipeItClient.nextOffset(page, offset);
        }
        return rows;
    }

    private <T> Page<T> page(String path, int offset, Function<JsonNode, T> mapper) {
        JsonNode page = snipeIt.list(path, offset);
        List<T> items = new ArrayList<>();
        page.path("rows").forEach(row -> items.add(mapper.apply(row)));
        return new Page<>(items, SnipeItClient.nextOffset(page, offset));
    }
}
