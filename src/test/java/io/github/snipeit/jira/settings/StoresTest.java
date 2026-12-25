package io.github.snipeit.jira.settings;

import com.atlassian.jira.security.secrets.JiraSecretStorage;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.Fixtures;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.client.SnipeItConnection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StoresTest {
    private final Map<String, Object> stored = new HashMap<>();
    private final SettingsStore settings = new SettingsStore(Fixtures.pluginSettings(stored));

    @Test
    void readsSettingsSavedByRelease033() {
        stored.put("project.10000", """
                {"projectId":10000,"enabled":true,"showReporter":true,"assetSearch":true,"portalAllAssets":false,"allowWrites":true,
                 "writeGroups":["it"],"visibleFields":["notes"],"editableFields":["notes"],"titleTemplate":"{{name}}",
                 "fields":[{"fieldId":"customfield_10001","multiple":true,"types":["hardware","licenses"],"categories":[7],
                            "requestTypes":[2],"requestCategories":{"2":[7]}}]}""");
        var project = settings.project(10000).orElseThrow();
        assertTrue(project.showLinkedAssets());
        assertEquals(List.of("it"), project.writeGroups());
        var field = project.fields().get(0);
        assertEquals(Set.of(AssetType.hardware, AssetType.licenses), field.types());
        assertEquals(Set.of(7L), field.forRequestType(2).categories());
        settings.save(project);
        assertEquals(project, settings.project(10000).orElseThrow());
    }

    @Test
    void rejectsInconsistentProjectSettings() {
        var narrowedTooWide = new AssetField("customfield_1", true, null, Set.of(7L), Set.of(2), Map.of(2, Set.of(8L)));
        var notAField = new AssetField("summary", true, null, null, null, null);
        assertThrows(ApiException.class, () -> Fixtures.settings(false, narrowedTooWide).validate());
        assertThrows(ApiException.class, () -> Fixtures.settings(false, notAField).validate());
        assertThrows(ApiException.class, () -> Fixtures.settings(false, Fixtures.FIELD, Fixtures.FIELD).validate());
        Fixtures.settings(false, Fixtures.FIELD).validate();
    }

    @Test
    void readsUserMappings() {
        stored.put("JIRAUSER1", "17"); // As saved by earlier releases.
        assertEquals(Optional.of(17L), settings.snipeUserId("JIRAUSER1"));
        settings.unmapUser("JIRAUSER1");
        assertEquals(Optional.empty(), settings.snipeUserId("JIRAUSER1"));
    }

    @Test
    void reusesTheSavedTokenOnlyForTheSameAddress() {
        var connections = new ConnectionStore(Fixtures.secrets());
        assertThrows(ApiException.class, () -> connections.withSavedToken("https://a.example", ""));
        connections.save(SnipeItConnection.of("https://a.example", "token"));
        assertEquals("token", connections.withSavedToken("https://a.example/", " ").apiToken());
        assertThrows(ApiException.class, () -> connections.withSavedToken("https://evil.example", ""));
        assertEquals("https://a.example/", connections.load().orElseThrow().baseUri().toString());
        assertEquals("new", connections.withSavedToken("https://b.example", "new").apiToken());
        assertFalse(connections.load().orElseThrow().toString().contains("token"));
    }

    @Test
    void noticesDisabledSecretStorage() {
        var disabled = mock(JiraSecretStorage.class);
        when(disabled.get(anyString())).thenReturn(Optional.empty());
        assertThrows(ApiException.class, () -> new ConnectionStore(disabled).save(SnipeItConnection.of("https://a.example", "token")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"assets.example", "ftp://a.example", "https://user:pw@a.example", "https://a.example/?x=1", "https://", "not a url"})
    void rejectsInvalidAddresses(String address) {
        assertThrows(ApiException.class, () -> SnipeItConnection.of(address, "token"));
    }
}
