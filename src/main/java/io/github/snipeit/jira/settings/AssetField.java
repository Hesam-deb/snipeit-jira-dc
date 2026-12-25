package io.github.snipeit.jira.settings;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.ApiException;

import java.util.Map;
import java.util.Set;

/** A Jira text field that holds asset references, and what may be selected in it. No categories means all. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AssetField(String fieldId, boolean multiple, Set<AssetType> types, Set<Long> categories,
                         Set<Integer> requestTypes, Map<Integer, Set<Long>> requestCategories) {
    public AssetField {
        types = types == null || types.isEmpty() ? Set.of(AssetType.hardware) : Set.copyOf(types);
        categories = categories == null ? Set.of() : Set.copyOf(categories);
        requestTypes = requestTypes == null ? Set.of() : Set.copyOf(requestTypes);
        requestCategories = requestCategories == null ? Map.of() : Map.copyOf(requestCategories);
    }

    public boolean permits(AssetType type, long category) {
        return types.contains(type) && (categories.isEmpty() || categories.contains(category));
    }

    /** This field as shown on a portal request type, which may narrow the categories. */
    public AssetField forRequestType(int requestType) {
        Set<Long> narrowed = requestCategories.getOrDefault(requestType, Set.of());
        return narrowed.isEmpty() ? this : new AssetField(fieldId, multiple, types, narrowed, requestTypes, Map.of());
    }

    void validate() {
        if (fieldId == null || !fieldId.matches("customfield_[1-9][0-9]*")) throw ApiException.badRequest("Choose an asset field");
        requestCategories.forEach((requestType, narrowed) -> {
            if (!requestTypes.contains(requestType) || !categories.isEmpty() && !categories.containsAll(narrowed)) {
                throw ApiException.badRequest("Request type categories must also be allowed on the asset field");
            }
        });
    }
}
