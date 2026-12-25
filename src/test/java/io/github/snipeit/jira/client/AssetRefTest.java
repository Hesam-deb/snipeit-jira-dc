package io.github.snipeit.jira.client;

import io.github.snipeit.jira.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AssetRefTest {
    @Test
    void readsAndWritesTheStoredFormatWithoutDuplicates() {
        var refs = AssetRef.parseAll(" snipeit_hardware_42,snipeit_licenses_42\nsnipeit_hardware_42 ");
        assertEquals(List.of(new AssetRef(AssetType.hardware, 42), new AssetRef(AssetType.licenses, 42)), refs);
        assertEquals("snipeit_hardware_42 snipeit_licenses_42", AssetRef.format(refs));
        assertEquals(List.of(), AssetRef.parseAll(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"42", "snipeit_users_42", "snipeit_hardware_0", "snipeit_hardware_-1", "snipeit_hardware_1/checkout",
            "snipeit_hardware_99999999999999999999"})
    void rejectsAnythingElse(String value) {
        assertThrows(ApiException.class, () -> AssetRef.fromString(value));
    }

    @Test
    void limitsAssetsPerField() {
        String value = IntStream.rangeClosed(1, 101).mapToObj(id -> "snipeit_hardware_" + id).collect(Collectors.joining(" "));
        assertThrows(ApiException.class, () -> AssetRef.parseAll(value));
    }
}
