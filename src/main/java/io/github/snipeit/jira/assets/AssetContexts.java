package io.github.snipeit.jira.assets;

import com.atlassian.jira.application.ApplicationRoleManager;
import com.atlassian.jira.bc.issue.IssueService;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.security.groups.GroupManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import io.github.snipeit.jira.portal.ServiceDesk;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.settings.ProjectSettings;
import io.github.snipeit.jira.settings.SettingsStore;
import jakarta.inject.Inject;
import jakarta.inject.Named;

/** Turns request parameters into an {@link AssetContext}, enforcing Jira's own permissions. */
@Named
public class AssetContexts {
    private final JiraAuthenticationContext authentication;
    private final ApplicationRoleManager roles;
    private final IssueService issues;
    private final ProjectManager projects;
    private final PermissionManager permissions;
    private final GroupManager groups;
    private final SettingsStore settings;
    private final ServiceDesk serviceDesk;

    @Inject
    public AssetContexts(@ComponentImport JiraAuthenticationContext authentication, @ComponentImport ApplicationRoleManager roles,
                         @ComponentImport IssueService issues, @ComponentImport ProjectManager projects,
                         @ComponentImport PermissionManager permissions, @ComponentImport GroupManager groups,
                         SettingsStore settings, ServiceDesk serviceDesk) {
        this.authentication = authentication;
        this.roles = roles;
        this.issues = issues;
        this.projects = projects;
        this.permissions = permissions;
        this.groups = groups;
        this.settings = settings;
        this.serviceDesk = serviceDesk;
    }

    public AssetContext forIssue(String issueKey) {
        ApplicationUser user = agent();
        return forIssue(user, issues.getIssue(user, issueKey).getIssue());
    }

    public AssetContext forIssue(long issueId) {
        ApplicationUser user = agent();
        return forIssue(user, issues.getIssue(user, issueId).getIssue());
    }

    private AssetContext forIssue(ApplicationUser user, Issue issue) {
        if (issue == null) throw ApiException.notFound("This issue does not exist or you cannot see it");
        ProjectSettings project = enabled(issue.getProjectId());
        boolean canLink = permissions.hasPermission(ProjectPermissions.EDIT_ISSUES, issue, user) && issues.isEditable(issue, user);
        boolean canWrite = canLink && project.allowWrites() && (project.writeGroups().isEmpty()
                || project.writeGroups().stream().anyMatch(group -> groups.isUserInGroup(user, group)));
        return new AssetContext(user, project, issue, null, canLink, canWrite);
    }

    public AssetContext forProject(long projectId) {
        ApplicationUser user = agent();
        Project project = projects.getProjectObj(projectId);
        if (project == null || !permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, project, user)) {
            throw ApiException.notFound("This project does not exist or you cannot see it");
        }
        return new AssetContext(user, enabled(projectId), null, null, false, false);
    }

    public AssetContext forPortal(int portalId, int requestType) {
        ApplicationUser user = user();
        long projectId = serviceDesk.projectOf(user, portalId, requestType);
        return new AssetContext(user, enabled(projectId), null, requestType, false, false);
    }

    private ApplicationUser user() {
        ApplicationUser user = authentication.getLoggedInUser();
        if (user == null) throw ApiException.unauthenticated();
        return user;
    }

    /** Portal customers have no application role and may only come through {@link #forPortal}. */
    private ApplicationUser agent() {
        ApplicationUser user = user();
        if (!roles.hasAnyRole(user)) throw ApiException.forbidden("Use the service portal to select your assets");
        return user;
    }

    private ProjectSettings enabled(long projectId) {
        return settings.project(projectId).filter(ProjectSettings::enabled)
                .orElseThrow(() -> ApiException.notFound("Snipe-IT is not enabled for this project"));
    }
}
