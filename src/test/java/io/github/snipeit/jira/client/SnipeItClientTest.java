package io.github.snipeit.jira.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.FakeSnipeIt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SnipeItClientTest {
    private final FakeSnipeIt snipeIt = new FakeSnipeIt();

    @AfterEach
    void stop() {
        snipeIt.close();
    }

    @Test
    void authenticatesBelowTheInstallationFolder() {
        snipeIt.on("GET hardware?limit=1", FakeSnipeIt.page(0));
        snipeIt.client.verify(snipeIt.connection());
        assertEquals("Bearer secret-token", snipeIt.authorization);
    }

    @Test
    void tellsTheCustomizedSnipeItFromANormalOne() {
        String probe = "GET maintenances/form-options";
        snipeIt.on("GET hardware?limit=1", FakeSnipeIt.page(0)).on(probe, 500, "{}");
        assertThrows(SnipeItException.class, snipeIt.client::isCustomized); // An outage is not remembered as an answer.
        snipeIt.on(probe, "{\"status\":\"error\",\"messages\":\"Maintenance not found\",\"payload\":null}");
        assertFalse(snipeIt.client.isCustomized());
        snipeIt.on(probe, "{\"status\":\"success\",\"payload\":{\"types\":[],\"sent_via\":[]}}");
        assertFalse(snipeIt.client.isCustomized());
        snipeIt.client.verify(snipeIt.connection());
        assertTrue(snipeIt.client.isCustomized());
        assertTrue(snipeIt.client.isCustomized());
        assertEquals(3, snipeIt.requests.stream().filter(probe::equals).count());
    }

    @Test
    void turnsEscapedAndRenderedValuesIntoPlainText() {
        snipeIt.on("GET hardware/1", """
                {"id":1,"name":"R&amp;D &lt;b&gt; &quot;x&quot; &#039;y&#039;","notes":"Spill <strong>damage</strong>","tags":["a &amp; b"],
                 "status":{"name":"Ready"}}""");
        var asset = snipeIt.client.get("hardware/1");
        assertEquals("R&D <b> \"x\" 'y'", asset.path("name").asText());
        assertEquals("Spill damage", asset.path("notes").asText());
        assertEquals("a & b", asset.path("tags").path(0).asText());
    }

    @ParameterizedTest
    @CsvSource({"401,token", "403,permissions", "404,address", "429,Too many", "302,redirected", "500,reverse proxy"})
    void explainsHttpFailures(int status, String expected) {
        snipeIt.on("GET hardware", status, "{\"message\":\"secret detail\"}");
        var error = assertThrows(SnipeItException.class, () -> snipeIt.client.verify(snipeIt.connection()));
        assertTrue(error.getMessage().contains(expected), error.getMessage());
        assertFalse(error.getMessage().contains("secret"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<html>login</html>", "[]", "{}", "{\"rows\":[]}", "{\"status\":\"error\",\"messages\":\"no\"}", ""})
    void refusesAnythingThatIsNotTheApi(String body) {
        snipeIt.on("GET hardware", body);
        assertThrows(SnipeItException.class, () -> snipeIt.client.verify(snipeIt.connection()));
    }

    @Test
    void passesOnWhySnipeItRefusedAChange() {
        var body = new ObjectMapper().createObjectNode();
        snipeIt.on("PATCH hardware/1", "{\"status\":\"error\",\"messages\":{\"serial\":[\"The serial must be unique.\"]}}")
                .on("PATCH hardware/2", 422, "{\"message\":\"The assigned user is required.\"}")
                .on("PATCH hardware/3", "{\"id\":3}")
                .on("PATCH hardware/4", "{\"status\":\"success\"}");
        assertTrue(assertThrows(ApiException.class, () -> snipeIt.client.send("PATCH", "hardware/1", body)).getMessage().contains("must be unique"));
        assertTrue(assertThrows(ApiException.class, () -> snipeIt.client.send("PATCH", "hardware/2", body)).getMessage().contains("is required"));
        assertThrows(SnipeItException.class, () -> snipeIt.client.send("PATCH", "hardware/3", body));
        snipeIt.client.send("PATCH", "hardware/4", body);
    }

    @Test
    void returnsAPdfOrTheReasonThereIsNone() {
        var body = new ObjectMapper().createObjectNode();
        snipeIt.on("POST hardware/1/", "%PDF-1.7 form")
                .on("POST hardware/2/", "{\"status\":\"error\",\"messages\":\"Not checked out to a person.\"}")
                .on("POST hardware/3/", 403, "{}");
        assertEquals("%PDF-1.7 form", new String(snipeIt.client.pdf("hardware/1/handover-form", body)));
        assertTrue(assertThrows(ApiException.class, () -> snipeIt.client.pdf("hardware/2/handover-form", body)).getMessage().contains("Not checked out"));
        assertThrows(SnipeItException.class, () -> snipeIt.client.pdf("hardware/3/handover-form", body));
        assertTrue(assertThrows(ApiException.class, () -> snipeIt.client.pdf("hardware/4/handover-form", body)).getMessage().contains("customized Snipe-IT"));
    }

    @Test
    void saysWhenAnItemDoesNotExist() {
        snipeIt.on("GET hardware/9", "{\"status\":\"error\",\"messages\":\"Asset does not exist.\",\"payload\":null}");
        var error = assertThrows(ApiException.class, () -> snipeIt.client.get("hardware/9"));
        assertEquals(404, error.status());
        assertEquals("Snipe-IT: Asset does not exist.", error.getMessage());
    }

    @Test
    void reportsAnUnreachableServer() {
        var connection = snipeIt.connection();
        snipeIt.close();
        var error = assertThrows(SnipeItException.class, () -> snipeIt.client.verify(connection));
        assertTrue(error.getMessage().contains("could not connect"), error.getMessage());
    }
}
