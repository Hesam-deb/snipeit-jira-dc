package io.github.snipeit.jira.rest;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.fields.CustomField;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugins.rest.api.security.annotation.LicensedOnly;
import com.atlassian.plugins.rest.api.security.annotation.UnrestrictedAccess;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.assets.AssetContext;
import io.github.snipeit.jira.assets.AssetContexts;
import io.github.snipeit.jira.assets.AssetEditor;
import io.github.snipeit.jira.assets.AssetLinks;
import io.github.snipeit.jira.assets.AssetSummary;
import io.github.snipeit.jira.assets.AssetViews;
import io.github.snipeit.jira.assets.Inventory;
import io.github.snipeit.jira.assets.Page;
import io.github.snipeit.jira.assets.Workshop;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.client.SnipeItClient;
import io.github.snipeit.jira.client.SnipeItException;
import io.github.snipeit.jira.settings.AssetField;
import jakarta.inject.Inject;
import jakarta.ws.rs.BeanParam;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Everything the issue panel, asset pickers and search page need. Endpoints marked {@link UnrestrictedAccess}
 * also serve portal customers, who have no Jira license; {@link AssetContexts} still requires a login and
 * access to the portal request.
 */
@Path("/")
@LicensedOnly
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class AssetResource {
    private final AssetContexts contexts;
    private final Inventory inventory;
    private final AssetEditor editor;
    private final AssetLinks links;
    private final Workshop workshop;
    private final SnipeItClient snipeIt;

    public record FieldView(String id, String name, boolean multiple, Set<AssetType> types, Set<Long> categories,
                            String value, String error) {
    }

    public record ContextView(long projectId, List<FieldView> fields, boolean showReporter, String reporter,
                              boolean showLinkedAssets, boolean assetSearch, boolean canLink, boolean canWrite) {
    }

    /** @param asset null when the reference cannot be shown, with the reason in {@code error} */
    public record LinkedAsset(AssetRef ref, String fieldId, AssetSummary asset, String error) {
    }

    /** @param customized whether forms and workshop labels can be printed */
    public record Details(AssetSummary summary, List<AssetViews.Field> fields, boolean customized) {
    }

    public record LinkChange(String fieldId, String value, String expected) {
    }

    public record Checkout(Long userId, String note) {
    }

    public record Assignments(List<AssetEditor.Operation> operations, String note) {
    }

    @Inject
    public AssetResource(AssetContexts contexts, Inventory inventory, AssetEditor editor, AssetLinks links,
                         Workshop workshop, SnipeItClient snipeIt) {
        this.contexts = contexts;
        this.inventory = inventory;
        this.editor = editor;
        this.links = links;
        this.workshop = workshop;
        this.snipeIt = snipeIt;
    }

    @GET
    @Path("context")
    @UnrestrictedAccess
    public ContextView context(@BeanParam Location location) {
        AssetContext context = location.resolve(contexts);
        var settings = context.settings();
        boolean onIssue = context.issue() != null;
        ApplicationUser reporter = onIssue ? context.issue().getReporter() : null;
        return new ContextView(settings.projectId(), context.fields().stream().map(field -> fieldView(context, field)).toList(),
                onIssue && settings.showReporter(), reporter == null ? null : reporter.getDisplayName(),
                onIssue && settings.showLinkedAssets(), !context.portal() && settings.assetSearch(),
                context.canLink(), context.canWrite());
    }

    private FieldView fieldView(AssetContext context, AssetField field) {
        Issue issue = context.issue();
        String name = field.fieldId();
        String value = "";
        String error = null;
        try {
            CustomField jiraField = links.jiraField(field, context.settings().projectId(), issue);
            name = jiraField.getName();
            if (issue != null) value = AssetRef.format(links.read(issue, jiraField));
        } catch (ApiException e) {
            error = name + ": " + e.getMessage();
        }
        return new FieldView(field.fieldId(), name, field.multiple(), field.types(), field.categories(), value, error);
    }

    /** Assets the reporter has in Snipe-IT, by type. With a type, only that list, for loading more. */
    @GET
    @Path("reporter-assets")
    public Map<AssetType, Page<AssetSummary>> reporterAssets(@BeanParam Location location, @QueryParam("type") AssetType type,
                                                             @QueryParam("query") String query,
                                                             @QueryParam("offset") @DefaultValue("0") int offset) {
        AssetContext context = location.resolve(contexts);
        if (context.issue() == null || !context.settings().showReporter()) throw ApiException.forbidden("Reporter assets are disabled");
        ApplicationUser reporter = context.issue().getReporter();
        if (reporter == null) throw ApiException.notFound("This issue has no reporter.");
        long snipeUser = inventory.snipeUser(reporter).orElseThrow(() -> ApiException.notFound("The reporter has no matching "
                + "Snipe-IT user. Ask an administrator to check the email address or add a user mapping."));

        Map<AssetType, Page<AssetSummary>> result = new LinkedHashMap<>();
        for (AssetType each : AssetType.values()) {
            boolean enabled = context.fields().stream().anyMatch(field -> field.types().contains(each));
            if (enabled && each != AssetType.consumables && (type == null || type == each)) {
                result.put(each, inventory.assignedTo(context, context.fields(), each, query, offset, snipeUser));
            }
        }
        return result;
    }

    @GET
    @Path("linked-assets")
    public List<LinkedAsset> linkedAssets(@BeanParam Location location) {
        AssetContext context = location.resolve(contexts);
        if (context.issue() == null || !context.settings().showLinkedAssets()) throw ApiException.forbidden("Linked assets are disabled");
        List<LinkedAsset> result = new ArrayList<>();
        for (AssetField field : context.fields()) {
            FieldView view = fieldView(context, field); // A broken field is already reported by the context.
            for (AssetRef ref : AssetRef.parseAll(view.value())) {
                try {
                    result.add(new LinkedAsset(ref, field.fieldId(), inventory.summary(context, field.fieldId(), ref), null));
                } catch (ApiException e) {
                    result.add(new LinkedAsset(ref, field.fieldId(), null, "This asset is unavailable"));
                }
            }
        }
        return result;
    }

    @PUT
    @Path("linked-assets")
    public void link(@BeanParam Location location, LinkChange change) {
        AssetContext context = location.resolve(contexts);
        context.requireLink();
        AssetField field = context.field(change.fieldId());
        List<AssetRef> refs = AssetRef.parseAll(change.value());
        // Assets that were already linked may have become unavailable; they must not block other changes.
        List<AssetRef> existing = AssetRef.parseAll(change.expected());
        refs.stream().filter(ref -> !existing.contains(ref)).forEach(ref -> inventory.load(context, field.fieldId(), ref));
        links.save(context, field, refs, change.expected());
    }

    @GET
    @Path("assets")
    @UnrestrictedAccess
    public Page<AssetSummary> search(@BeanParam Location location, @QueryParam("fieldId") String fieldId,
                                     @QueryParam("type") @DefaultValue("hardware") AssetType type, @QueryParam("query") String query,
                                     @QueryParam("offset") @DefaultValue("0") int offset) {
        AssetContext context = location.resolve(contexts);
        // Pickers name their field; without one this is the project's search page.
        if (fieldId == null && !context.portal() && !context.settings().assetSearch()) throw ApiException.forbidden("Asset search is disabled");
        return inventory.search(context, fieldId, type, query, offset);
    }

    @GET
    @Path("assets/{ref}/summary")
    @UnrestrictedAccess
    public AssetSummary summary(@BeanParam Location location, @PathParam("ref") AssetRef ref, @QueryParam("fieldId") String fieldId) {
        return inventory.summary(location.resolve(contexts), fieldId, ref);
    }

    @GET
    @Path("assets/{ref}")
    public Details details(@BeanParam Location location, @PathParam("ref") AssetRef ref) {
        AssetContext context = agentContext(location);
        JsonNode asset = inventory.load(context, null, ref);
        return new Details(AssetViews.summary(ref.type(), asset, context.settings(), snipeIt.baseUri(), false),
                AssetViews.fields(asset, context.settings()), ref.type() == AssetType.hardware && context.canWrite() && isCustomized());
    }

    private boolean isCustomized() {
        try {
            return snipeIt.isCustomized();
        } catch (SnipeItException e) {
            return false; // The details still help without the extra buttons.
        }
    }

    @GET
    @Path("assets/{ref}/history")
    public Page<Inventory.Event> history(@BeanParam Location location, @PathParam("ref") AssetRef ref,
                                         @QueryParam("offset") @DefaultValue("0") int offset) {
        inventory.load(agentContext(location), null, ref);
        return inventory.history(ref, offset);
    }

    @GET
    @Path("assets/{ref}/tickets")
    public Page<AssetLinks.Ticket> tickets(@BeanParam Location location, @PathParam("ref") AssetRef ref,
                                           @QueryParam("offset") @DefaultValue("0") int offset) {
        AssetContext context = agentContext(location);
        if (!context.settings().assetSearch()) throw ApiException.forbidden("Asset search is disabled");
        inventory.load(context, null, ref);
        return links.tickets(context, ref, offset);
    }

    @GET
    @Path("assets/{ref}/assignments")
    public Page<Inventory.Assignment> assignments(@BeanParam Location location, @PathParam("ref") AssetRef ref,
                                                  @QueryParam("offset") @DefaultValue("0") int offset) {
        inventory.load(agentContext(location), null, ref);
        return inventory.assignments(ref, offset);
    }

    @GET
    @Path("assets/{ref}/edit")
    public List<AssetEditor.EditField> editFields(@BeanParam Location location, @PathParam("ref") AssetRef ref) {
        AssetContext context = writeContext(location);
        return editor.editFields(context, ref, inventory.load(context, null, ref));
    }

    @PUT
    @Path("assets/{ref}")
    public void update(@BeanParam Location location, @PathParam("ref") AssetRef ref, ObjectNode values) {
        AssetContext context = writeContext(location);
        editor.update(context, ref, inventory.load(context, null, ref), values);
    }

    @POST
    @Path("assets/{ref}/checkout")
    public void checkOut(@BeanParam Location location, @PathParam("ref") AssetRef ref, Checkout checkout) {
        if (checkout.userId() == null) throw ApiException.badRequest("Choose a user");
        AssetContext context = writeContext(location);
        inventory.load(context, null, ref);
        editor.checkOut(context, ref, checkout.userId(), checkout.note());
    }

    @POST
    @Path("assets/{ref}/checkin")
    public void checkIn(@BeanParam Location location, @PathParam("ref") AssetRef ref, Checkout checkin) {
        AssetContext context = writeContext(location);
        inventory.load(context, null, ref);
        editor.checkIn(context, ref, checkin.note());
    }

    /** POST, because it creates the form when there is none yet. */
    @POST
    @Path("assets/{ref}/handover-form")
    @Produces("application/pdf")
    public byte[] handoverForm(@BeanParam Location location, @PathParam("ref") AssetRef ref) {
        AssetContext context = writeContext(location);
        inventory.load(context, null, ref);
        return editor.handoverForm(context, ref);
    }

    @POST
    @Path("assets/{ref}/assignments")
    public List<AssetEditor.Result> assign(@BeanParam Location location, @PathParam("ref") AssetRef ref, Assignments change) {
        AssetContext context = writeContext(location);
        inventory.load(context, null, ref);
        return editor.assign(context, ref, change.operations(), change.note());
    }

    @POST
    @Path("assets/{ref}/returns")
    public List<AssetEditor.Result> returnAccessories(@BeanParam Location location, @PathParam("ref") AssetRef ref, Assignments change) {
        AssetContext context = writeContext(location);
        inventory.load(context, null, ref);
        return editor.returnAccessories(context, ref, change.operations(), change.note());
    }

    @GET
    @Path("assets/{ref}/workshop")
    public Workshop.Form workshopForm(@BeanParam Location location, @PathParam("ref") AssetRef ref) {
        return workshop.form(writableAsset(location, ref), ref);
    }

    @GET
    @Path("assets/{ref}/repairs")
    public Page<Workshop.Repair> repairs(@BeanParam Location location, @PathParam("ref") AssetRef ref,
                                         @QueryParam("offset") @DefaultValue("0") int offset) {
        writableAsset(location, ref);
        return workshop.repairs(ref, offset);
    }

    @POST
    @Path("assets/{ref}/repairs")
    public Map<String, Long> recordMaintenance(@BeanParam Location location, @PathParam("ref") AssetRef ref, Workshop.Maintenance maintenance) {
        return Map.of("id", workshop.record(writableAsset(location, ref), ref, maintenance));
    }

    @POST
    @Path("assets/{ref}/repairs/{id}/send")
    public void sendToWorkshop(@BeanParam Location location, @PathParam("ref") AssetRef ref, @PathParam("id") long id, Workshop.Dispatch dispatch) {
        workshop.send(writableAsset(location, ref), ref, id, dispatch);
    }

    @GET
    @Path("assets/{ref}/repairs/{id}/label")
    public Map<String, String> workshopLabel(@BeanParam Location location, @PathParam("ref") AssetRef ref, @PathParam("id") long id) {
        writableAsset(location, ref);
        return Map.of("url", workshop.labelUrl(ref, id));
    }

    /** Users, statuses, locations and suppliers to choose from while editing. */
    @GET
    @Path("options/{kind}")
    public Page<Inventory.Option> options(@BeanParam Location location, @PathParam("kind") Inventory.OptionKind kind,
                                          @QueryParam("query") String query, @QueryParam("offset") @DefaultValue("0") int offset) {
        writeContext(location);
        return inventory.options(kind, query, offset);
    }

    private AssetContext agentContext(Location location) {
        AssetContext context = location.resolve(contexts);
        if (context.portal()) throw ApiException.forbidden("This is not available in the portal");
        return context;
    }

    private AssetContext writableAsset(Location location, AssetRef ref) {
        AssetContext context = writeContext(location);
        inventory.load(context, null, ref);
        return context;
    }

    private AssetContext writeContext(Location location) {
        AssetContext context = agentContext(location);
        context.requireWrite();
        return context;
    }
}
