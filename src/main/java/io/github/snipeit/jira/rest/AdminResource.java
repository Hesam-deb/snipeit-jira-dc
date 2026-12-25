package io.github.snipeit.jira.rest;

import com.atlassian.jira.project.Project;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.plugins.rest.api.security.annotation.AdminOnly;
import com.atlassian.sal.api.websudo.WebSudoRequired;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.assets.AssetEditor;
import io.github.snipeit.jira.assets.AssetLinks;
import io.github.snipeit.jira.assets.AssetViews;
import io.github.snipeit.jira.assets.Inventory;
import io.github.snipeit.jira.assets.Page;
import io.github.snipeit.jira.client.SnipeItClient;
import io.github.snipeit.jira.client.SnipeItConnection;
import io.github.snipeit.jira.client.SnipeItException;
import io.github.snipeit.jira.portal.ServiceDesk;
import io.github.snipeit.jira.settings.ConnectionStore;
import io.github.snipeit.jira.settings.ProjectSettings;
import io.github.snipeit.jira.settings.SettingsStore;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/** The administration page. */
@Path("admin")
@AdminOnly
@WebSudoRequired
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class AdminResource {
    private final ConnectionStore connections;
    private final SettingsStore settings;
    private final SnipeItClient snipeIt;
    private final Inventory inventory;
    private final AssetLinks links;
    private final ServiceDesk serviceDesk;
    private final ProjectManager projects;
    private final UserManager users;
    private final JiraAuthenticationContext authentication;

    public record Named(Object id, String name) {
    }

    public record Overview(String baseUrl, List<Named> projects, List<Named> textFields, List<Named> editableFields) {
    }

    public record ConnectionChange(String baseUrl, String apiToken) {
    }

    public record ProjectView(ProjectSettings settings, List<ServiceDesk.PortalRequestType> requestTypes, Map<Long, String> categoryNames) {
    }

    public record NewField(long projectId, String name) {
    }

    public record UserMapping(long snipeUserId) {
    }

    @Inject
    public AdminResource(ConnectionStore connections, SettingsStore settings, SnipeItClient snipeIt, Inventory inventory,
                         AssetLinks links, ServiceDesk serviceDesk, @ComponentImport ProjectManager projects,
                         @ComponentImport UserManager users, @ComponentImport JiraAuthenticationContext authentication) {
        this.connections = connections;
        this.settings = settings;
        this.snipeIt = snipeIt;
        this.inventory = inventory;
        this.links = links;
        this.serviceDesk = serviceDesk;
        this.projects = projects;
        this.users = users;
        this.authentication = authentication;
    }

    @GET
    public Overview overview() {
        return new Overview(connections.load().map(connection -> connection.baseUri().toString()).orElse(null),
                projects.getProjectObjects().stream().map(project -> new Named(project.getId(), project.getName() + " (" + project.getKey() + ")"))
                        .sorted(Comparator.comparing(Named::name)).toList(),
                links.textFields().stream().map(field -> new Named(field.getId(), field.getName())).toList(),
                AssetEditor.EDITABLE.entrySet().stream().map(field -> new Named(field.getKey(), field.getValue().label())).toList());
    }

    @PUT
    @Path("connection")
    public void saveConnection(ConnectionChange change) {
        if (change.baseUrl() == null) throw ApiException.badRequest("Enter the Snipe-IT address");
        SnipeItConnection connection = connections.withSavedToken(change.baseUrl(), change.apiToken());
        try {
            snipeIt.verify(connection);
        } catch (SnipeItException e) {
            throw ApiException.badRequest(e.getMessage()); // Administrators need the details.
        }
        connections.save(connection);
    }

    /** Apart from the overview, so that the settings open even when Snipe-IT is down. */
    @GET
    @Path("edition")
    public Map<String, Boolean> edition() {
        return Map.of("customized", snipeIt.isCustomized());
    }

    @GET
    @Path("projects/{id}")
    public ProjectView project(@PathParam("id") long id) {
        Project project = requireProject(id);
        ProjectSettings stored = settings.project(id).orElse(ProjectSettings.defaults(id));
        return new ProjectView(stored, serviceDesk.requestTypes(authentication.getLoggedInUser(), project), categoryNames(stored));
    }

    private Map<Long, String> categoryNames(ProjectSettings settings) {
        Map<Long, String> names = new TreeMap<>();
        settings.fields().stream()
                .flatMap(field -> Stream.concat(Stream.of(field.categories()), field.requestCategories().values().stream()))
                .flatMap(Set::stream)
                .forEach(id -> names.computeIfAbsent(id, this::categoryName));
        return names;
    }

    private String categoryName(long id) {
        try {
            return snipeIt.get("categories/" + id).path("name").asText();
        } catch (ApiException e) {
            return "Category " + id; // Deleted, or Snipe-IT is down; the settings stay editable.
        }
    }

    @PUT
    @Path("projects")
    public void saveProject(ProjectSettings change) {
        requireProject(change.projectId());
        change.validate();
        AssetViews.validateTemplate(change.titleTemplate());
        change.fields().forEach(field -> links.jiraField(field, change.projectId(), null));
        settings.save(change);
    }

    @POST
    @Path("fields")
    public Named createField(NewField field) {
        requireProject(field.projectId());
        var created = links.createField(field.projectId(), field.name());
        return new Named(created.getId(), created.getName());
    }

    @GET
    @Path("options/{kind}")
    public Page<Inventory.Option> options(@PathParam("kind") Inventory.OptionKind kind, @QueryParam("query") String query,
                                          @QueryParam("offset") @DefaultValue("0") int offset) {
        return inventory.options(kind, query, offset);
    }

    @PUT
    @Path("user-mappings/{username}")
    public void mapUser(@PathParam("username") String username, UserMapping mapping) {
        ApplicationUser user = requireUser(username);
        snipeIt.get("users/" + mapping.snipeUserId());
        settings.mapUser(user.getKey(), mapping.snipeUserId());
    }

    @DELETE
    @Path("user-mappings/{username}")
    public void unmapUser(@PathParam("username") String username) {
        settings.unmapUser(requireUser(username).getKey());
    }

    private Project requireProject(long id) {
        Project project = projects.getProjectObj(id);
        if (project == null) throw ApiException.notFound("Project not found");
        return project;
    }

    private ApplicationUser requireUser(String username) {
        ApplicationUser user = users.getUserByName(username);
        if (user == null) throw ApiException.notFound("Jira user not found");
        return user;
    }
}
