package io.github.snipeit.jira.assets;

import com.atlassian.beehive.ClusterLock;
import com.atlassian.beehive.ClusterLockService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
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
import java.util.stream.Collectors;

import static io.github.snipeit.jira.FakeSnipeIt.page;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AssetEditorTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String OK = "{\"status\":\"success\"}";
    private static final AssetRef LAPTOP = new AssetRef(AssetType.hardware, 42);
    private static final AssetRef LICENSE = new AssetRef(AssetType.licenses, 1);
    private static final AssetRef ACCESSORY = new AssetRef(AssetType.accessories, 3);

    private final FakeSnipeIt snipeIt = new FakeSnipeIt();
    private final ClusterLock lock = mock(ClusterLock.class);
    private final AssetContext agent = Fixtures.agent(Fixtures.settings(false, Fixtures.FIELD));
    private AssetEditor editor;

    @BeforeEach
    void setUp() {
        var locks = mock(ClusterLockService.class);
        when(locks.getLockForName(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        var inventory = new Inventory(snipeIt.client, new SettingsStore(Fixtures.pluginSettings(new HashMap<>())));
        editor = new AssetEditor(snipeIt.client, inventory, new JiraLocks(locks));
    }

    @AfterEach
    void stop() {
        snipeIt.close();
    }

    private static JsonNode json(String json) throws Exception {
        return JSON.readTree(json);
    }

    private static final String ASSET = """
            {"id":42,"name":"Laptop","warranty_months":"36 months","purchase_cost":"1,234.50","purchase_date":{"date":"2025-03-01","formatted":"1 March"},
             "custom_fields":{"Tier":{"field":"_snipeit_tier_2","value":"Gold","element":"listbox"},"Other":{"field":"_snipeit_other_1","value":"x"}}}""";

    @Test
    void offersValuesInTheFormatSnipeItAccepts() throws Exception {
        snipeIt.on("GET fields", page(1, "{\"id\":2,\"db_column_name\":\"_snipeit_tier_2\",\"field_values_array\":[\"Gold\",\"Silver\"]}"));
        var fields = editor.editFields(agent, LAPTOP, json(ASSET)).stream().collect(Collectors.toMap(AssetEditor.EditField::key, field -> field));
        assertEquals("36", fields.get("warranty_months").value());
        assertEquals("1234.50", fields.get("purchase_cost").value());
        assertEquals("2025-03-01", fields.get("purchase_date").value());
        assertEquals(List.of("Gold", "Silver"), fields.get("_snipeit_tier_2").choices());
        assertNull(fields.get("_snipeit_other_1"));
        assertNull(fields.get("asset_tag"));

        var european = editor.editFields(agent, LAPTOP, json("{\"purchase_cost\":\"1.234,50\"}"));
        assertTrue(european.stream().anyMatch(field -> field.value().equals("1234.50")));
    }

    @Test
    void updatesOnlyFieldsOpenForEditing() throws Exception {
        snipeIt.on("GET fields", page(0)).on("PATCH hardware/42", OK);
        editor.update(agent, LAPTOP, json(ASSET), (ObjectNode) json("{\"notes\":\"Tea & cake\"}"));
        assertEquals(json("{\"notes\":\"Tea & cake\"}"), snipeIt.bodies.get(0));
        for (String forbidden : List.of("{\"assigned_to\":\"9\"}", "{\"_snipeit_other_1\":\"y\"}", "{\"notes\":{\"a\":1}}", "{}")) {
            assertThrows(ApiException.class, () -> editor.update(agent, LAPTOP, json(ASSET), (ObjectNode) json(forbidden)));
        }
        assertEquals(1, snipeIt.bodies.size());
        verify(lock, times(1)).unlock();
    }

    @Test
    void acceptsOnlyListedChoices() throws Exception {
        snipeIt.on("GET fields", page(1, "{\"id\":2,\"db_column_name\":\"_snipeit_tier_2\",\"field_values_array\":[\"Gold\",\"Silver\"]}"))
                .on("PATCH hardware/42", OK);
        for (String value : List.of("\"Bronze\"", "[\"Gold\",\"Bronze\"]")) {
            var change = (ObjectNode) json("{\"_snipeit_tier_2\":" + value + "}");
            assertThrows(ApiException.class, () -> editor.update(agent, LAPTOP, json(ASSET), change));
        }
        for (String value : List.of("\"Silver\"", "\"\"", "null", "[\"Gold\"]")) {
            editor.update(agent, LAPTOP, json(ASSET), (ObjectNode) json("{\"_snipeit_tier_2\":" + value + "}"));
        }
        assertEquals(4, snipeIt.bodies.size());
    }

    @Test
    void keepsTheCompanyThatSnipeItWouldOtherwiseClear() throws Exception {
        snipeIt.on("PATCH licenses/1", OK);
        editor.update(agent, LICENSE, json("{\"id\":1,\"company\":{\"id\":4}}"), (ObjectNode) json("{\"notes\":\"n\"}"));
        assertEquals(4, snipeIt.bodies.get(0).path("company_id").asInt());
        // Snipe-IT silently ignores serials of licenses.
        assertThrows(ApiException.class, () -> editor.update(agent, LICENSE, json("{\"id\":1}"), (ObjectNode) json("{\"serial\":\"n\"}")));
    }

    @Test
    void recordsTheIssueWhenCheckingOut() {
        snipeIt.on("POST hardware/42/checkout", OK);
        editor.checkOut(agent, LAPTOP, 5, "new starter");
        assertEquals("Jira IT-1 — agent: new starter", snipeIt.bodies.get(0).path("note").asText());
        assertEquals(5, snipeIt.bodies.get(0).path("assigned_user").asInt());
        assertThrows(ApiException.class, () -> editor.checkOut(agent, LICENSE, 5, null));
    }

    @Test
    void namesTheJiraUserOnThePrintedForm() {
        snipeIt.on("POST hardware/42/handover-form", "%PDF-1.7");
        assertEquals("%PDF-1.7", new String(editor.handoverForm(agent, LAPTOP)));
        assertEquals("Agent Smith", snipeIt.bodies.get(0).path("delivered_by").asText());
        assertThrows(ApiException.class, () -> editor.handoverForm(agent, LICENSE));
    }

    @Test
    void assignsSeatsAndReportsEachFailure() {
        snipeIt.on("GET licenses/1/seats/20", "{\"id\":20,\"assigned_user\":null,\"assigned_asset\":null}")
                .on("GET licenses/1/seats/21", "{\"id\":21,\"assigned_user\":null,\"assigned_asset\":{\"id\":42}}")
                .on("GET licenses/1/seats/22", "{\"id\":22,\"assigned_user\":{\"id\":8},\"assigned_asset\":null}")
                .on("PATCH licenses/1/seats/", OK);
        var results = editor.assign(agent, LICENSE, List.of(new AssetEditor.Operation(20, 5L, 0L), new AssetEditor.Operation(21, 5L, 0L),
                new AssetEditor.Operation(22, 5L, 0L), new AssetEditor.Operation(22, null, 8L)), null);
        assertNull(results.get(0).error());
        assertTrue(results.get(1).error().contains("belongs to an asset"));
        assertTrue(results.get(2).error().contains("changed"));
        assertNull(results.get(3).error());
        assertEquals(5, snipeIt.bodies.get(0).path("assigned_to").asInt());
        assertTrue(snipeIt.bodies.get(1).path("assigned_to").isNull());
    }

    @Test
    void checksAccessoriesOutToUsersAndReturnsOnlyTheirOwnCheckouts() {
        snipeIt.on("POST accessories/3/checkout", OK).on("GET accessories/3/checkedout", page(1, "{\"id\":70}")).on("POST accessories/70/checkin", OK);
        editor.assign(agent, ACCESSORY, List.of(new AssetEditor.Operation(5, 5L, null)), null);
        assertEquals(5, snipeIt.bodies.get(0).path("assigned_user").asInt());

        var results = editor.returnAccessories(agent, ACCESSORY,
                List.of(new AssetEditor.Operation(70, null, null), new AssetEditor.Operation(71, null, null)), null);
        assertNull(results.get(0).error());
        assertTrue(results.get(1).error().contains("Already returned"));
        assertEquals(1, snipeIt.requests.stream().filter(request -> request.contains("checkedout")).count());
    }

    @Test
    void refusesConcurrentChanges() {
        when(lock.tryLock()).thenReturn(false);
        assertThrows(ApiException.class, () -> editor.checkIn(agent, LAPTOP, null));
        assertTrue(snipeIt.requests.isEmpty());
    }
}
