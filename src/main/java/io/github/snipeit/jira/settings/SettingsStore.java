package io.github.snipeit.jira.settings;

import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.pluginsettings.PluginSettings;
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import java.util.Optional;

/** Project settings and user mappings. Read on every request so cluster nodes always agree. */
@Named
public class SettingsStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PLUGIN_KEY = "io.github.snipeit.snipeit-jira-dc";

    private final PluginSettingsFactory factory;

    @Inject
    public SettingsStore(@ComponentImport PluginSettingsFactory factory) {
        this.factory = factory;
    }

    public Optional<ProjectSettings> project(long projectId) {
        String stored = (String) projects().get("project." + projectId);
        if (stored == null) return Optional.empty();
        try {
            return Optional.of(JSON.readValue(stored, ProjectSettings.class));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Snipe-IT settings of project " + projectId + " are unreadable", e);
        }
    }

    public void save(ProjectSettings settings) {
        try {
            projects().put("project." + settings.projectId(), JSON.writeValueAsString(settings));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Explicit Snipe-IT user id for a Jira user, for when their email addresses differ. */
    public Optional<Long> snipeUserId(String jiraUserKey) {
        return Optional.ofNullable((String) users().get(jiraUserKey)).map(Long::valueOf);
    }

    public void mapUser(String jiraUserKey, long snipeUserId) {
        users().put(jiraUserKey, Long.toString(snipeUserId));
    }

    public void unmapUser(String jiraUserKey) {
        users().remove(jiraUserKey);
    }

    private PluginSettings projects() {
        return factory.createSettingsForKey(PLUGIN_KEY);
    }

    private PluginSettings users() {
        return factory.createSettingsForKey(PLUGIN_KEY + ".users");
    }
}
