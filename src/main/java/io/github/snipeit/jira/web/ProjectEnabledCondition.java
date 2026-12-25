package io.github.snipeit.jira.web;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.project.Project;
import com.atlassian.plugin.web.Condition;
import io.github.snipeit.jira.settings.ConnectionStore;
import io.github.snipeit.jira.settings.ProjectSettings;
import io.github.snipeit.jira.settings.SettingsStore;
import jakarta.inject.Inject;

import java.util.Map;
import java.util.Optional;

/** Shows the issue panel and the search link only where Snipe-IT is connected and enabled for the project. */
public class ProjectEnabledCondition implements Condition {
    private final SettingsStore settings;
    private final ConnectionStore connections;

    @Inject
    public ProjectEnabledCondition(SettingsStore settings, ConnectionStore connections) {
        this.settings = settings;
        this.connections = connections;
    }

    @Override
    public void init(Map<String, String> params) {
    }

    @Override
    public boolean shouldDisplay(Map<String, Object> context) {
        Optional<ProjectSettings> project = Optional.empty();
        if (context.get("issue") instanceof Issue issue) {
            project = settings.project(issue.getProjectId());
        } else if (context.get("project") instanceof Project current) {
            project = settings.project(current.getId()).filter(ProjectSettings::assetSearch);
        }
        return project.filter(ProjectSettings::enabled).isPresent() && connections.load().isPresent();
    }
}
