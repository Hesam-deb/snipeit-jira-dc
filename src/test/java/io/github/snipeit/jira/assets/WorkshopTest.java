package io.github.snipeit.jira.assets;

import com.atlassian.beehive.ClusterLock;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.FakeSnipeIt;
import io.github.snipeit.jira.Fixtures;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;

import static io.github.snipeit.jira.FakeSnipeIt.page;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WorkshopTest {
    private static final AssetRef LAPTOP = new AssetRef(AssetType.hardware, 42);
    private static final String CUSTOMIZED = "{\"status\":\"success\",\"payload\":{\"types\":[{\"id\":2,\"name\":\"Repair\"}],\"sent_via\":[\"Courier\"]}}";
    private static final String USER = "{\"id\":17,\"email\":\"alex@example.com\"}";

    private final FakeSnipeIt snipeIt = new FakeSnipeIt();
    private final AssetContext agent = Fixtures.agent(Fixtures.settings(false, Fixtures.FIELD));
    private Workshop workshop;

    @BeforeEach
    void setUp() {
        var lock = mock(ClusterLock.class);
        var locks = mock(ClusterLockService.class);
        var jira = mock(ApplicationProperties.class);
        when(locks.getLockForName(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        when(jira.getBaseUrl(UrlMode.CANONICAL)).thenReturn("https://jira.example/jira");
        var inventory = new Inventory(snipeIt.client, new SettingsStore(Fixtures.pluginSettings(new HashMap<>())));
        workshop = new Workshop(snipeIt.client, inventory, new JiraLocks(locks), jira);
    }

    @AfterEach
    void stop() {
        snipeIt.close();
    }

    private static final Workshop.Dispatch DISPATCH = new Workshop.Dispatch(3L, "Courier", "2026-12-23");

    private static Workshop.Maintenance maintenance(String problem) {
        return new Workshop.Maintenance(2L, problem, null, "2026-12-20");
    }

    @Test
    void offersWhatSnipeItOffersAndTheIssueSummary() {
        when(agent.issue().getSummary()).thenReturn("x".repeat(120));
        snipeIt.on("GET maintenances/form-options", CUSTOMIZED)
                .on("GET maintenances?", page(2, "{\"id\":8,\"name\":\"Fan\",\"start_date\":{\"formatted\":\"2026-12-20\"},\"sent_at\":null}", "{\"id\":7,\"name\":\"Old\",\"sent_at\":{\"formatted\":\"x\"}}"));
        var form = workshop.form(agent, LAPTOP);
        assertEquals("x".repeat(100), form.problem());
        assertEquals(List.of(new Workshop.Type(2, "Repair")), form.types());
        assertEquals(List.of("Courier"), form.sentVia());
        assertEquals(List.of(new Workshop.Repair(8, "Fan", "2026-12-20", "", "")), form.waiting());
    }

    @Test
    void recordsButDoesNotSendWithANormalSnipeIt() {
        snipeIt.on("GET maintenances/form-options", "{\"status\":\"error\",\"messages\":\"Maintenance not found\",\"payload\":null}")
                .on("GET maintenance-types?", page(1, "{\"id\":2,\"name\":\"Repair\"}"));
        assertEquals(new Workshop.Form("", List.of(new Workshop.Type(2, "Repair")), List.of(), List.of()), workshop.form(agent, LAPTOP));
        assertThrows(ApiException.class, () -> workshop.send(agent, LAPTOP, 9, DISPATCH));
        assertTrue(snipeIt.bodies.isEmpty());
    }

    @Test
    void recordsTheMaintenanceWithItsOwnDateAndTheIssue() {
        snipeIt.on("GET users?email", page(1, USER)).on("POST maintenances", "{\"status\":\"success\",\"payload\":{\"id\":9}}");
        assertEquals(9, workshop.record(agent, LAPTOP, maintenance(" Broken screen ")));
        var sent = snipeIt.bodies.get(0);
        assertEquals("Broken screen", sent.path("name").asText());
        assertEquals(42, sent.path("asset_id").asInt());
        assertEquals("2026-12-20", sent.path("start_date").asText());
        assertFalse(sent.has("sent_at"));
        assertEquals("https://jira.example/jira/browse/IT-1", sent.path("url").asText());
    }

    @Test
    void sendsARecordedMaintenanceOnce() {
        snipeIt.on("GET maintenances/form-options", CUSTOMIZED).on("GET users?email", page(1, USER)).on("PATCH maintenances/9", "{\"status\":\"success\"}")
                .on("GET maintenances/9", "{\"id\":9,\"asset\":{\"id\":42},\"sent_at\":null,\"completed_at\":null}");
        workshop.send(agent, LAPTOP, 9, DISPATCH);
        var sent = snipeIt.bodies.get(0);
        assertEquals("2026-12-23", sent.path("sent_at").asText());
        assertEquals(17, sent.path("responsible_party_id").asInt());
        assertFalse(sent.has("start_date"));
        for (String refused : List.of("{\"asset\":{\"id\":7}}", "{\"asset\":{\"id\":42},\"sent_at\":{\"date\":\"2026-12-23\"}}",
                "{\"asset\":{\"id\":42},\"completed_at\":{\"date\":\"2026-12-23\"}}")) {
            snipeIt.on("GET maintenances/9", refused);
            assertThrows(ApiException.class, () -> workshop.send(agent, LAPTOP, 9, DISPATCH));
        }
        assertEquals(1, snipeIt.bodies.size());
    }

    @Test
    void savesNothingWhenSomethingIsMissing() {
        snipeIt.on("GET users?email", page(0));
        assertThrows(ApiException.class, () -> workshop.record(agent, LAPTOP, maintenance(" ")));
        assertThrows(ApiException.class, () -> workshop.record(agent, LAPTOP, maintenance("No matching user")));
        assertThrows(ApiException.class, () -> workshop.record(agent, new AssetRef(AssetType.licenses, 1), maintenance("Broken")));
        assertThrows(ApiException.class, () -> workshop.send(agent, LAPTOP, 9, new Workshop.Dispatch(null, null, "2026-12-23")));
        assertThrows(ApiException.class, () -> workshop.send(agent, LAPTOP, 9, new Workshop.Dispatch(3L, null, " ")));
        assertTrue(snipeIt.bodies.isEmpty());
    }

    @Test
    void opensOnlyLabelsOfThisAssetOnThisSnipeIt() {
        String answer = "{\"status\":\"success\",\"payload\":{\"asset_id\":%d,\"path\":\"%s\"}}";
        snipeIt.on("GET maintenances/9/workshop-label", answer.formatted(42, "workshop-labels/9?signature=a"));
        assertEquals(snipeIt.client.baseUri() + "workshop-labels/9?signature=a", workshop.labelUrl(LAPTOP, 9));
        for (String other : List.of(answer.formatted(7, "workshop-labels/9"), answer.formatted(42, "https://evil.example/"))) {
            snipeIt.on("GET maintenances/9/workshop-label", other);
            assertThrows(ApiException.class, () -> workshop.labelUrl(LAPTOP, 9));
        }
        assertEquals("This needs the customized Snipe-IT, which prints forms and labels.",
                assertThrows(ApiException.class, () -> workshop.labelUrl(LAPTOP, 8)).getMessage());
    }
}
