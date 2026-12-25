package io.github.snipeit.jira.assets;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.FakeSnipeIt;
import io.github.snipeit.jira.Fixtures;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.settings.AssetField;
import io.github.snipeit.jira.settings.ProjectSettings;
import io.github.snipeit.jira.settings.SettingsStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static io.github.snipeit.jira.FakeSnipeIt.page;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryTest {
    private static final String LAPTOP = """
            {"id":42,"name":"Laptop","asset_tag":"IT-42","serial":"SN9","category":{"id":7,"name":"Laptops"},"manufacturer":{"id":1,"name":"Dell"},
             "model":{"id":1,"name":"Latitude"},"model_number":"LAT","status_label":{"id":1,"name":"Ready","status_meta":"deployed"},
             "assigned_to":{"id":17,"type":"user","name":"Alex"},
             "custom_fields":{"Tier":{"field":"_snipeit_tier_2","value":"Gold","element":"listbox"},"Password":{"field":"_snipeit_pw_3","value":"hidden"}}}""";
    private static final String SERVER = "{\"id\":43,\"name\":\"Server\",\"category\":{\"id\":8}}";

    private final FakeSnipeIt snipeIt = new FakeSnipeIt();
    private final Map<String, Object> stored = new HashMap<>();
    private final Inventory inventory = new Inventory(snipeIt.client, new SettingsStore(Fixtures.pluginSettings(stored)));
    private final ProjectSettings settings = Fixtures.settings(false, Fixtures.FIELD);
    private final AssetContext agent = Fixtures.agent(settings);
    private final AssetContext customer = Fixtures.customer(settings);

    @AfterEach
    void stop() {
        snipeIt.close();
    }

    @Test
    void searchesWithinTheAllowedCategories() {
        snipeIt.on("GET hardware?", page(2, LAPTOP, SERVER));
        var result = inventory.search(agent, null, AssetType.hardware, "x & y", 0);
        assertEquals(List.of("Laptop (IT-42)"), result.items().stream().map(AssetSummary::title).toList());
        assertEquals(-1, result.nextOffset());
        assertEquals("GET hardware?search=x+%26+y&category_id=7&limit=50&offset=0", snipeIt.requests.get(0));
    }

    @Test
    void readsOnWhenAPageHasNoAllowedItems() {
        snipeIt.on("GET hardware?search=&category_id=7&limit=50&offset=0", page(2, SERVER))
                .on("GET hardware?search=&category_id=7&limit=50&offset=1", page(2, LAPTOP));
        assertEquals(1, inventory.search(agent, null, AssetType.hardware, "", 0).items().size());
    }

    @Test
    void showsAgentsTheDetailsAndCustomersOnlyTheTitle() throws Exception {
        snipeIt.on("GET users?email", page(1, "{\"id\":17,\"email\":\"alex@example.com\"}")).on("GET hardware/42", LAPTOP);
        var ref = new AssetRef(AssetType.hardware, 42);
        var full = inventory.summary(agent, null, ref);
        assertEquals("deployed", full.statusMeta());
        assertTrue(full.url().endsWith("/inventory/hardware/42"));

        var portal = inventory.summary(customer, "customfield_10001", ref);
        assertEquals("Laptop (IT-42)", portal.title());
        assertNull(portal.url());
        assertNull(portal.assignee());
        assertNull(portal.serial());

        String details = new ObjectMapper().writeValueAsString(AssetViews.fields(inventory.load(agent, null, ref), settings));
        assertTrue(details.contains("Gold"));
        assertFalse(details.contains("hidden"));
    }

    @Test
    void keepsCustomersToTheirOwnAssets() {
        snipeIt.on("GET users?email", page(1, "{\"id\":5,\"email\":\"alex@example.com\"}")).on("GET hardware/42", LAPTOP)
                .on("GET users/5/licenses", page(1, "{\"id\":9}")).on("GET licenses/", "{\"id\":8,\"category\":{\"id\":7}}")
                .on("GET users/5/assets", page(0));
        assertThrows(ApiException.class, () -> inventory.load(customer, null, new AssetRef(AssetType.hardware, 42)));
        assertThrows(ApiException.class, () -> inventory.load(customer, null, new AssetRef(AssetType.licenses, 8)));
        inventory.search(customer, null, AssetType.hardware, "", 0);
        assertTrue(snipeIt.requests.get(snipeIt.requests.size() - 1).startsWith("GET users/5/assets?"));

        var open = Fixtures.customer(Fixtures.settings(true, Fixtures.FIELD));
        inventory.load(open, null, new AssetRef(AssetType.hardware, 42));
    }

    @Test
    void doesNotMistakeAnAssetHolderForAUser() {
        snipeIt.on("GET users?email", page(1, "{\"id\":17,\"email\":\"alex@example.com\"}"))
                .on("GET hardware/42", LAPTOP.replace("\"type\":\"user\"", "\"type\":\"asset\""));
        assertThrows(ApiException.class, () -> inventory.load(customer, null, new AssetRef(AssetType.hardware, 42)));
    }

    @Test
    void refusesOtherCategoriesTypesAndFields() {
        snipeIt.on("GET hardware/43", SERVER);
        assertThrows(ApiException.class, () -> inventory.load(agent, null, new AssetRef(AssetType.hardware, 43)));
        assertThrows(ApiException.class, () -> inventory.search(agent, "customfield_999", AssetType.hardware, "", 0));
        var hardwareOnly = Fixtures.agent(Fixtures.settings(false, Fixtures.field(Set.of(AssetType.hardware), Set.of())));
        assertThrows(ApiException.class, () -> inventory.search(hardwareOnly, null, AssetType.licenses, "", 0));
        // A field hidden from the request type is not available in the portal.
        var hidden = new AssetField("customfield_10001", true, null, null, Set.of(3), null);
        assertThrows(ApiException.class, () -> Fixtures.customer(Fixtures.settings(true, hidden)).field("customfield_10001"));
    }

    @Test
    void filtersAPersonsAssetsHereBecauseSnipeItIgnoresTheSearch() {
        snipeIt.on("GET users/17/assets", page(1, LAPTOP));
        assertEquals(1, inventory.assignedTo(agent, agent.fields(), AssetType.hardware, "dell", 0, 17).items().size());
        assertEquals(1, inventory.assignedTo(agent, agent.fields(), AssetType.hardware, "sn9", 0, 17).items().size());
        assertEquals(0, inventory.assignedTo(agent, agent.fields(), AssetType.hardware, "hidden", 0, 17).items().size());
        assertEquals(Page.empty(), inventory.assignedTo(agent, agent.fields(), AssetType.consumables, "", 0, 17));
    }

    @Test
    void matchesUsersByExactEmailUnlessMapped() {
        snipeIt.on("GET users?email=Alex%40example.com", page(2, "{\"id\":1,\"email\":\"other-alex@example.com\"}", "{\"id\":2,\"email\":\"alex@example.com \"}"));
        assertEquals(Optional.of(2L), inventory.snipeUser(agent.user()));
        snipeIt.on("GET users?email=Alex%40example.com", page(2, "{\"id\":1,\"email\":\"alex@example.com\"}", "{\"id\":2,\"email\":\"alex@example.com\"}"));
        assertThrows(ApiException.class, () -> inventory.snipeUser(agent.user()));
        stored.put("JIRAUSER1", "9");
        assertEquals(Optional.of(9L), inventory.snipeUser(agent.user()));
    }

    @Test
    void namesWhoHoldsEachAssignment() {
        snipeIt.on("GET licenses/1/seats", page(2, "{\"id\":20,\"assigned_user\":{\"id\":5,\"name\":\"Alex\"},\"assigned_asset\":null}",
                        "{\"id\":21,\"assigned_user\":null,\"assigned_asset\":{\"id\":42,\"name\":\"Laptop\"}}"))
                .on("GET consumables/1/users", page(1, "{\"user\":{\"id\":5,\"name\":\"Alex\"},\"created_at\":{\"formatted\":\"today\"}}"));
        assertEquals(List.of(new Inventory.Assignment(20, "Alex", 5, false), new Inventory.Assignment(21, "Laptop", 0, true)),
                inventory.assignments(new AssetRef(AssetType.licenses, 1), 0).items());
        assertEquals("Alex", inventory.assignments(new AssetRef(AssetType.consumables, 1), 0).items().get(0).name());
    }

    @Test
    void buildsTitlesFromTheTemplate() throws Exception {
        var laptop = new ObjectMapper().readTree(LAPTOP);
        assertEquals("Latitude Gold", title("{{#model}}{{name}}{{/model}} {{custom_fields.Tier.value}}{{custom_fields.Password.value}}", laptop));
        assertEquals("IT-42", title(null, new ObjectMapper().readTree("{\"id\":1,\"name\":\"\",\"asset_tag\":\"IT-42\"}")));
        assertEquals("Photoshop", title(null, new ObjectMapper().readTree("{\"id\":1,\"name\":\"Photoshop\"}")));
        assertEquals("Item 1", title("{{name}}", new ObjectMapper().readTree("{\"id\":1}")));
        assertThrows(ApiException.class, () -> AssetViews.validateTemplate("{{>/etc/passwd}}"));
        assertThrows(ApiException.class, () -> AssetViews.validateTemplate("{{#open}}"));
    }

    private static String title(String template, com.fasterxml.jackson.databind.JsonNode asset) {
        return AssetViews.title(asset, new ProjectSettings(1, true, true, true, true, false, false, null, Set.of("_snipeit_tier_2"), null, template, null));
    }
}
