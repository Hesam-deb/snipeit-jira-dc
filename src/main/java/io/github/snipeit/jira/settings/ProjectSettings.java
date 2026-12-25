package io.github.snipeit.jira.settings;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import io.github.snipeit.jira.ApiException;

import java.util.List;
import java.util.Set;

/** Stored as JSON per project. Component names are the storage format shared with earlier releases. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProjectSettings(long projectId, boolean enabled, boolean showReporter, Boolean showLinkedAssets,
                              boolean assetSearch, boolean portalAllAssets, boolean allowWrites, List<String> writeGroups,
                              Set<String> visibleFields, Set<String> editableFields, String titleTemplate,
                              List<AssetField> fields) {
    private static final String DEFAULT_TITLE = "{{name}} ({{asset_tag}})";

    public ProjectSettings {
        showLinkedAssets = showLinkedAssets == null || showLinkedAssets; // absent before 0.3.2
        writeGroups = writeGroups == null ? List.of() : List.copyOf(writeGroups);
        visibleFields = visibleFields == null ? Set.of() : Set.copyOf(visibleFields);
        editableFields = editableFields == null ? Set.of() : Set.copyOf(editableFields);
        titleTemplate = titleTemplate == null || titleTemplate.isBlank() ? DEFAULT_TITLE : titleTemplate;
        fields = fields == null ? List.of() : List.copyOf(fields);
    }

    public static ProjectSettings defaults(long projectId) {
        return new ProjectSettings(projectId, true, true, true, true, false, false, null, null, null, null, null);
    }

    public void validate() {
        if (titleTemplate.length() > 500) throw ApiException.badRequest("The title template is too long");
        if (fields.size() > 20 || fields.stream().map(AssetField::fieldId).distinct().count() != fields.size()) {
            throw ApiException.badRequest("Choose up to 20 different asset fields");
        }
        fields.forEach(AssetField::validate);
    }
}
