package io.github.snipeit.jira.assets;

import com.atlassian.jira.application.ApplicationRoleManager;
import com.atlassian.jira.bc.issue.IssueService;
import com.atlassian.jira.issue.MutableIssue;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.security.groups.GroupManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.util.SimpleErrorCollection;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.Fixtures;
import io.github.snipeit.jira.portal.ServiceDesk;
import io.github.snipeit.jira.settings.ProjectSettings;
import io.github.snipeit.jira.settings.SettingsStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AssetContextsTest {
    private final ApplicationUser user = mock(ApplicationUser.class);
    private final MutableIssue issue = mock(MutableIssue.class);
    private final JiraAuthenticationContext authentication = mock(JiraAuthenticationContext.class);
    private final ApplicationRoleManager roles = mock(ApplicationRoleManager.class);
    private final IssueService issues = mock(IssueService.class);
    private final PermissionManager permissions = mock(PermissionManager.class);
    private final GroupManager groups = mock(GroupManager.class);
    private final ServiceDesk serviceDesk = mock(ServiceDesk.class);
    private final SettingsStore settings = new SettingsStore(Fixtures.pluginSettings(new HashMap<>()));
    private final AssetContexts contexts = new AssetContexts(authentication, roles, issues, mock(ProjectManager.class), permissions,
            groups, settings, serviceDesk);

    @BeforeEach
    void agentWhoMayEdit() {
        when(authentication.getLoggedInUser()).thenReturn(user);
        when(roles.hasAnyRole(user)).thenReturn(true);
        when(issue.getProjectId()).thenReturn(10000L);
        when(issues.getIssue(user, "IT-1")).thenReturn(new IssueService.IssueResult(issue));
        when(issues.getIssue(user, "HIDDEN-1")).thenReturn(new IssueService.IssueResult(null, new SimpleErrorCollection()));
        when(permissions.hasPermission(ProjectPermissions.EDIT_ISSUES, issue, user)).thenReturn(true);
        when(issues.isEditable(issue, user)).thenReturn(true);
        save(true, List.of());
    }

    private void save(boolean enabled, List<String> writeGroups) {
        settings.save(new ProjectSettings(10000, enabled, true, true, true, false, true, writeGroups, null, null, null, List.of(Fixtures.FIELD)));
    }

    private static int status(org.junit.jupiter.api.function.Executable call) {
        return assertThrows(ApiException.class, call).status();
    }

    @Test
    void grantsLinkingAndWritingToEditors() {
        var context = contexts.forIssue("IT-1");
        assertTrue(context.canLink() && context.canWrite());
        when(permissions.hasPermission(ProjectPermissions.EDIT_ISSUES, issue, user)).thenReturn(false);
        context = contexts.forIssue("IT-1");
        assertFalse(context.canLink() || context.canWrite());
        assertEquals(403, status(context::requireWrite));
    }

    @Test
    void limitsWritingToTheConfiguredGroups() {
        save(true, List.of("inventory"));
        assertFalse(contexts.forIssue("IT-1").canWrite());
        when(groups.isUserInGroup(user, "inventory")).thenReturn(true);
        assertTrue(contexts.forIssue("IT-1").canWrite());
    }

    @Test
    void refusesStrangersCustomersHiddenIssuesAndDisabledProjects() {
        assertEquals(404, status(() -> contexts.forIssue("HIDDEN-1")));
        assertEquals(404, status(() -> contexts.forProject(10000)));
        save(false, List.of());
        assertEquals(404, status(() -> contexts.forIssue("IT-1")));
        when(roles.hasAnyRole(user)).thenReturn(false);
        assertEquals(403, status(() -> contexts.forIssue("IT-1")));
        when(authentication.getLoggedInUser()).thenReturn(null);
        assertEquals(401, status(() -> contexts.forIssue("IT-1")));
        assertEquals(401, status(() -> contexts.forPortal(1, 2)));
    }

    @Test
    void letsCustomersInThroughTheirPortalOnly() {
        when(roles.hasAnyRole(user)).thenReturn(false);
        when(serviceDesk.projectOf(user, 1, 2)).thenReturn(10000L);
        var context = contexts.forPortal(1, 2);
        assertTrue(context.portal());
        assertFalse(context.canLink() || context.canWrite());
    }
}
