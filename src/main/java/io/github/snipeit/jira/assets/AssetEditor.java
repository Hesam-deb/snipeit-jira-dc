package io.github.snipeit.jira.assets;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.client.SnipeItClient;
import io.github.snipeit.jira.client.SnipeItException;
import io.github.snipeit.jira.ApiException;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Changes inventory in Snipe-IT. Callers check {@link AssetContext#requireWrite()} first. */
@Named
public class AssetEditor {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_OPERATIONS = 50;

    /** Standard fields an administrator can open for editing, with the input each one needs. */
    public static final Map<String, Input> EDITABLE = new LinkedHashMap<>();

    static {
        EDITABLE.put("name", new Input("Name", InputType.text));
        EDITABLE.put("asset_tag", new Input("Asset tag", InputType.text));
        EDITABLE.put("serial", new Input("Serial", InputType.text));
        EDITABLE.put("status_id", new Input("Status", InputType.status));
        EDITABLE.put("location_id", new Input("Location", InputType.location));
        EDITABLE.put("rtd_location_id", new Input("Default location", InputType.location));
        EDITABLE.put("order_number", new Input("Order number", InputType.text));
        EDITABLE.put("purchase_date", new Input("Purchase date", InputType.date));
        EDITABLE.put("purchase_cost", new Input("Purchase cost", InputType.text));
        EDITABLE.put("warranty_months", new Input("Warranty (months)", InputType.text));
        EDITABLE.put("notes", new Input("Notes", InputType.textarea));
    }

    /** Snipe-IT silently ignores the other standard fields for these types. */
    private static final Set<String> EDITABLE_FOR_ALL_TYPES = Set.of("name", "notes");

    public enum InputType {
        text, textarea, date, select, checkbox, status, location
    }

    public record Input(String label, InputType type) {
    }

    /** @param value current value in the format Snipe-IT accepts back */
    public record EditField(String key, String label, InputType type, String value, List<String> choices) {
    }

    /** @param id seat, checkout or user id, depending on the action */
    public record Operation(long id, Long userId, Long expectedUserId) {
    }

    public record Result(long id, String error) {
    }

    private final SnipeItClient snipeIt;
    private final Inventory inventory;
    private final JiraLocks locks;

    @Inject
    public AssetEditor(SnipeItClient snipeIt, Inventory inventory, JiraLocks locks) {
        this.snipeIt = snipeIt;
        this.inventory = inventory;
        this.locks = locks;
    }

    public List<EditField> editFields(AssetContext context, AssetRef ref, JsonNode asset) {
        Set<String> allowed = context.settings().editableFields();
        List<EditField> fields = new ArrayList<>();
        EDITABLE.forEach((key, input) -> {
            if (allowed.contains(key) && isEditable(ref.type(), key)) {
                fields.add(new EditField(key, input.label(), input.type(), editableValue(asset, key), List.of()));
            }
        });
        Map<String, List<String>> choices = null;
        for (var custom : asset.path("custom_fields").properties()) {
            JsonNode field = custom.getValue();
            String key = field.path("field").asText();
            if (!allowed.contains(key)) continue;
            InputType type = switch (field.path("element").asText()) {
                case "listbox", "radio" -> InputType.select;
                case "checkbox" -> InputType.checkbox;
                case "textarea", "markdown-textarea" -> InputType.textarea;
                default -> InputType.text;
            };
            boolean needsChoices = type == InputType.select || type == InputType.checkbox;
            if (needsChoices && choices == null) choices = customFieldChoices();
            fields.add(new EditField(key, custom.getKey(), type, AssetViews.text(field, "value"),
                    needsChoices ? choices.getOrDefault(key, List.of()) : List.of()));
        }
        return fields;
    }

    private Map<String, List<String>> customFieldChoices() {
        return inventory.all("fields").stream().collect(Collectors.toMap(field -> field.path("db_column_name").asText(), field -> {
            List<String> values = new ArrayList<>();
            field.path("field_values_array").forEach(value -> values.add(value.asText()));
            return values;
        }));
    }

    private static boolean isEditable(AssetType type, String key) {
        return type == AssetType.hardware || EDITABLE_FOR_ALL_TYPES.contains(key);
    }

    /** Snipe-IT returns display text such as "36 months" or "1,234.00", which it does not accept back. */
    private static String editableValue(JsonNode asset, String key) {
        return switch (key) {
            case "status_id" -> asset.path("status_label").path("id").asText();
            case "location_id" -> asset.path("location").path("id").asText();
            case "rtd_location_id" -> asset.path("rtd_location").path("id").asText();
            case "purchase_date" -> asset.path("purchase_date").path("date").asText();
            case "warranty_months" -> AssetViews.text(asset, key).replaceAll("\\D.*", "");
            // Always two decimals, but the separators depend on a Snipe-IT setting.
            case "purchase_cost" -> AssetViews.text(asset, key).replaceAll("\\D", "").replaceFirst("(\\d\\d)$", ".$1");
            default -> AssetViews.text(asset, key);
        };
    }

    public void update(AssetContext context, AssetRef ref, JsonNode asset, ObjectNode values) {
        Map<String, EditField> fields = editFields(context, ref, asset).stream().collect(Collectors.toMap(EditField::key, field -> field));
        ObjectNode payload = JSON.createObjectNode();
        values.properties().forEach(entry -> {
            EditField field = fields.get(entry.getKey());
            JsonNode value = entry.getValue();
            List<JsonNode> parts = value.isArray() ? values(value) : value.isNull() ? List.of() : List.of(value);
            if (field == null || !parts.stream().allMatch(JsonNode::isTextual)) throw ApiException.badRequest("This field cannot be edited");
            // Snipe-IT stores any text in a list field, also through its own API.
            if (!field.choices().isEmpty() && !parts.stream().map(JsonNode::textValue).allMatch(part -> part.isEmpty() || field.choices().contains(part))) {
                throw ApiException.badRequest("Choose one of the listed values for " + field.label());
            }
            payload.set(entry.getKey(), value);
        });
        if (payload.isEmpty()) throw ApiException.badRequest("Nothing was changed");
        // Snipe-IT clears the company of these types when an update leaves it out.
        if (ref.type() != AssetType.hardware && asset.path("company").hasNonNull("id")) {
            payload.set("company_id", asset.path("company").path("id"));
        }
        locks.locked(ref.toString(), () -> {
            snipeIt.send("PATCH", ref.path(), payload);
            return null;
        });
    }

    private static List<JsonNode> values(JsonNode array) {
        List<JsonNode> values = new ArrayList<>();
        array.forEach(values::add);
        return values;
    }

    public void checkOut(AssetContext context, AssetRef ref, long userId, String note) {
        requireHardware(ref);
        ObjectNode payload = note(context, "note", note).put("checkout_to_type", "user").put("assigned_user", userId);
        locks.locked(ref.toString(), () -> {
            snipeIt.send("POST", ref.path() + "/checkout", payload);
            return null;
        });
    }

    public void checkIn(AssetContext context, AssetRef ref, String note) {
        requireHardware(ref);
        locks.locked(ref.toString(), () -> {
            snipeIt.send("POST", ref.path() + "/checkin", note(context, "note", note));
            return null;
        });
    }

    /** The form for whoever holds the asset. Locked, because Snipe-IT creates the form when there is none yet. */
    public byte[] handoverForm(AssetContext context, AssetRef ref) {
        requireHardware(ref);
        // The API token's user made the checkout, but this person hands the asset over.
        ObjectNode payload = JSON.createObjectNode().put("delivered_by", context.user().getDisplayName());
        return locks.locked(ref.toString(), () -> snipeIt.pdf(ref.path() + "/handover-form", payload));
    }

    private static void requireHardware(AssetRef ref) {
        if (ref.type() != AssetType.hardware) throw ApiException.badRequest("Use the assignments of this item instead");
    }

    /** Assigns or releases a license seat, or checks an accessory or consumable out to each user. */
    public List<Result> assign(AssetContext context, AssetRef ref, List<Operation> operations, String note) {
        return each(ref, operations, operation -> {
            switch (ref.type()) {
                case licenses -> assignSeat(context, ref, operation, note);
                case accessories -> snipeIt.send("POST", ref.path() + "/checkout",
                        note(context, "note", note).put("checkout_to_type", "user").put("assigned_user", requireUser(operation)));
                case consumables -> snipeIt.send("POST", ref.path() + "/checkout",
                        note(context, "note", note).put("assigned_to", requireUser(operation)));
                case hardware -> throw ApiException.badRequest("Hardware has a single assignee");
            }
        });
    }

    public List<Result> returnAccessories(AssetContext context, AssetRef ref, List<Operation> operations, String note) {
        if (ref.type() != AssetType.accessories) throw ApiException.badRequest("Only accessories can be returned here");
        // Check-in takes a bare checkout id, so make sure it belongs to this accessory.
        Set<Long> checkouts = inventory.all(ref.path() + "/checkedout").stream()
                .map(row -> row.path("id").asLong()).collect(Collectors.toSet());
        return each(ref, operations, operation -> {
            if (!checkouts.contains(operation.id())) throw ApiException.conflict("Already returned; refresh the asset");
            snipeIt.send("POST", "accessories/" + operation.id() + "/checkin", note(context, "note", note));
        });
    }

    private void assignSeat(AssetContext context, AssetRef ref, Operation operation, String note) {
        String path = ref.path() + "/seats/" + operation.id();
        JsonNode seat = snipeIt.get(path);
        if (seat.path("assigned_asset").path("id").asLong() > 0) throw ApiException.conflict("This seat belongs to an asset");
        long expected = operation.expectedUserId() == null ? 0 : operation.expectedUserId();
        if (seat.path("assigned_user").path("id").asLong() != expected) {
            throw ApiException.conflict("The seat assignment changed; refresh the asset");
        }
        snipeIt.send("PATCH", path, note(context, "notes", note).put("assigned_to", operation.userId()));
    }

    private static long requireUser(Operation operation) {
        if (operation.userId() == null) throw ApiException.badRequest("Choose a user");
        return operation.userId();
    }

    private interface Change {
        void apply(Operation operation);
    }

    /** Snipe-IT has no bulk calls, so each operation succeeds or fails on its own. */
    private List<Result> each(AssetRef ref, List<Operation> operations, Change change) {
        if (operations == null || operations.isEmpty() || operations.size() > MAX_OPERATIONS) {
            throw ApiException.badRequest("Select between 1 and " + MAX_OPERATIONS + " assignments");
        }
        return locks.locked(ref.toString(), () -> {
            List<Result> results = new ArrayList<>();
            for (Operation operation : operations) {
                try {
                    change.apply(operation);
                    results.add(new Result(operation.id(), null));
                } catch (SnipeItException e) {
                    results.add(new Result(operation.id(), "Snipe-IT did not confirm this. Refresh before trying again."));
                } catch (ApiException e) {
                    results.add(new Result(operation.id(), e.getMessage()));
                }
            }
            return results;
        });
    }

    private static ObjectNode note(AssetContext context, String key, String note) {
        String text = "Jira " + context.issue().getKey() + " — " + context.user().getName()
                + (note == null || note.isBlank() ? "" : ": " + note.trim());
        if (text.length() > 2000) throw ApiException.badRequest("The note is too long");
        return JSON.createObjectNode().put(key, text);
    }
}
