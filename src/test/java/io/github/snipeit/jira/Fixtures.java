package io.github.snipeit.jira;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.security.secrets.JiraSecretStorage;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.sal.api.pluginsettings.PluginSettings;
import com.atlassian.sal.api.pluginsettings.PluginSettingsFactory;
import io.github.snipeit.jira.assets.AssetContext;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.settings.AssetField;
import io.github.snipeit.jira.settings.ProjectSettings;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public final class Fixtures {
    public static final AssetField FIELD = field(Set.of(AssetType.values()), Set.of(7L));

    private Fixtures() {
    }

    public static AssetField field(Set<AssetType> types, Set<Long> categories) {
        return new AssetField("customfield_10001", true, types, categories, Set.of(2), Map.of());
    }

    public static ProjectSettings settings(boolean portalAllAssets, AssetField... fields) {
        Set<String> shown = Set.of("_snipeit_tier_2");
        Set<String> editable = Set.of("name", "notes", "serial", "warranty_months", "purchase_cost", "purchase_date", "_snipeit_tier_2");
        return new ProjectSettings(10000, true, true, true, true, portalAllAssets, true, List.of(), shown, editable, null, List.of(fields));
    }

    public static AssetContext agent(ProjectSettings settings) {
        ApplicationUser user = user();
        Issue issue = mock(Issue.class);
        when(issue.getKey()).thenReturn("IT-1");
        return new AssetContext(user, settings, issue, null, true, true);
    }

    public static AssetContext customer(ProjectSettings settings) {
        return new AssetContext(user(), settings, null, 2, false, false);
    }

    private static ApplicationUser user() {
        ApplicationUser user = mock(ApplicationUser.class);
        when(user.getKey()).thenReturn("JIRAUSER1");
        when(user.getName()).thenReturn("agent");
        when(user.getDisplayName()).thenReturn("Agent Smith");
        when(user.getEmailAddress()).thenReturn("Alex@example.com");
        return user;
    }

    public static JiraSecretStorage secrets() {
        Map<String, String> values = new HashMap<>();
        JiraSecretStorage secrets = mock(JiraSecretStorage.class);
        when(secrets.get(anyString())).thenAnswer(call -> Optional.ofNullable(values.get(call.<String>getArgument(0))));
        doAnswer(call -> values.put(call.getArgument(0), call.getArgument(1))).when(secrets).put(anyString(), anyString());
        return secrets;
    }

    /** One map for all keys is enough: the plugin's keys do not overlap. */
    public static PluginSettingsFactory pluginSettings(Map<String, Object> values) {
        PluginSettings settings = new PluginSettings() {
            @Override
            public Object get(String key) {
                return values.get(key);
            }

            @Override
            public Object put(String key, Object value) {
                return values.put(key, value);
            }

            @Override
            public Object remove(String key) {
                return values.remove(key);
            }
        };
        PluginSettingsFactory factory = mock(PluginSettingsFactory.class);
        when(factory.createSettingsForKey(anyString())).thenReturn(settings);
        return factory;
    }
}
