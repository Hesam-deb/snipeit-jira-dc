package io.github.snipeit.jira.assets;

import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.client.SnipeItClient;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import java.util.ArrayList;
import java.util.List;

/**
 * Repairs of hardware. Recording a maintenance works with every Snipe-IT; sending it to a workshop and printing the label
 * that goes with the device need the customized one.
 */
@Named
public class Workshop {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int MAX_PROBLEM = 100;

    public record Type(long id, String name) {
    }

    /**
     * @param problem suggestion taken from the issue
     * @param waiting recorded, but not sent yet
     */
    public record Form(String problem, List<Type> types, List<String> sentVia, List<Repair> waiting) {
    }

    /** @param date the day the maintenance is recorded, apart from the day the device is sent */
    public record Maintenance(Long typeId, String problem, String details, String date) {
    }

    public record Dispatch(Long supplierId, String sentVia, String sentAt) {
    }

    public record Repair(long id, String problem, String date, String workshop, String sentAt) {
    }

    private final SnipeItClient snipeIt;
    private final Inventory inventory;
    private final JiraLocks locks;
    private final ApplicationProperties jira;

    @Inject
    public Workshop(SnipeItClient snipeIt, Inventory inventory, JiraLocks locks, @ComponentImport ApplicationProperties jira) {
        this.snipeIt = snipeIt;
        this.inventory = inventory;
        this.locks = locks;
        this.jira = jira;
    }

    public Form form(AssetContext context, AssetRef ref) {
        requireHardware(ref);
        String summary = context.issue().getSummary();
        String problem = summary == null ? "" : summary.substring(0, Math.min(summary.length(), MAX_PROBLEM));
        if (!snipeIt.isCustomized()) {
            return new Form(problem, types(snipeIt.list("maintenance-types?sort=name&order=asc", 0).path("rows")), List.of(), List.of());
        }
        JsonNode options = snipeIt.getExtra("maintenances/form-options").path("payload");
        List<String> sentVia = new ArrayList<>();
        options.path("sent_via").forEach(way -> sentVia.add(way.asText()));
        // shortcut: only the newest page is offered, enough until an asset has 50 open maintenances.
        List<Repair> waiting = new ArrayList<>();
        for (JsonNode row : snipeIt.list(maintenances(ref) + "&completed=false", 0).path("rows")) {
            if (!row.hasNonNull("sent_at")) waiting.add(repair(row));
        }
        return new Form(problem, types(options.path("types")), sentVia, waiting);
    }

    private static List<Type> types(JsonNode rows) {
        List<Type> types = new ArrayList<>();
        rows.forEach(type -> types.add(new Type(type.path("id").asLong(), type.path("name").asText())));
        return types;
    }

    public Page<Repair> repairs(AssetRef ref, int offset) {
        requireHardware(ref);
        JsonNode page = snipeIt.list(maintenances(ref), offset);
        List<Repair> repairs = new ArrayList<>();
        page.path("rows").forEach(row -> repairs.add(repair(row)));
        return new Page<>(repairs, SnipeItClient.nextOffset(page, offset));
    }

    /** Returns the id of the new maintenance. */
    public long record(AssetContext context, AssetRef ref, Maintenance maintenance) {
        requireHardware(ref);
        if (maintenance.typeId() == null) throw ApiException.badRequest("Choose a type");
        requireText(maintenance.problem(), "Describe the problem");
        requireText(maintenance.date(), "Choose the commit date");
        ObjectNode payload = JSON.createObjectNode()
                .put("asset_id", ref.id())
                .put("maintenance_type_id", maintenance.typeId())
                .put("name", maintenance.problem().trim())
                // Printed on the label, so the issue goes in the link below instead.
                .put("notes", maintenance.details())
                .put("start_date", maintenance.date())
                .put("responsible_party_id", inventory.requireSnipeUser(context.user()))
                .put("url", jira.getBaseUrl(UrlMode.CANONICAL) + "/browse/" + context.issue().getKey());
        return locks.locked(ref.toString(), () -> snipeIt.send("POST", "maintenances", payload)).path("id").asLong();
    }

    public void send(AssetContext context, AssetRef ref, long repair, Dispatch dispatch) {
        requireHardware(ref);
        if (dispatch.supplierId() == null) throw ApiException.badRequest("Choose a workshop");
        requireText(dispatch.sentAt(), "Choose the date sent");
        // A normal Snipe-IT would accept the change and silently drop the date.
        if (!snipeIt.isCustomized()) throw ApiException.badRequest("Sending to a workshop needs the customized Snipe-IT");
        ObjectNode payload = JSON.createObjectNode()
                .put("supplier_id", dispatch.supplierId())
                .put("sent_via", dispatch.sentVia())
                .put("sent_at", dispatch.sentAt())
                // The label names this person, with their phone number, as the sender.
                .put("responsible_party_id", inventory.requireSnipeUser(context.user()));
        locks.locked(ref.toString(), () -> {
            JsonNode saved = snipeIt.get("maintenances/" + repair);
            requireSameAsset(ref, saved.path("asset").path("id").asLong());
            if (saved.hasNonNull("sent_at") || saved.hasNonNull("completed_at")) {
                throw ApiException.conflict("This maintenance was already sent or completed. Refresh and try again.");
            }
            return snipeIt.send("PATCH", "maintenances/" + repair, payload);
        });
    }

    /** A link that opens without a Snipe-IT login, for an hour. */
    public String labelUrl(AssetRef ref, long repair) {
        requireHardware(ref);
        JsonNode label = snipeIt.getExtra("maintenances/" + repair + "/workshop-label").path("payload");
        requireSameAsset(ref, label.path("asset_id").asLong());
        String base = snipeIt.baseUri().toString();
        String url = snipeIt.baseUri().resolve(label.path("path").asText()).toString();
        if (!url.startsWith(base)) throw ApiException.badRequest("Snipe-IT returned an invalid link");
        return url;
    }

    private static String maintenances(AssetRef ref) {
        return "maintenances?sort=id&order=desc&asset_id=" + ref.id();
    }

    private static Repair repair(JsonNode row) {
        return new Repair(row.path("id").asLong(), AssetViews.text(row, "name"), AssetViews.text(row, "start_date"),
                AssetViews.text(row, "supplier"), AssetViews.text(row, "sent_at"));
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) throw ApiException.badRequest(message);
    }

    private static void requireSameAsset(AssetRef ref, long assetId) {
        if (assetId != ref.id()) throw ApiException.notFound("This maintenance belongs to another asset");
    }

    private static void requireHardware(AssetRef ref) {
        if (ref.type() != AssetType.hardware) throw ApiException.badRequest("Only hardware can be sent to a workshop");
    }
}
