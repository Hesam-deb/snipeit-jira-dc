package io.github.snipeit.jira.assets;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.user.ApplicationUser;
import io.github.snipeit.jira.client.AssetType;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.settings.AssetField;
import io.github.snipeit.jira.settings.ProjectSettings;

import java.util.List;

/**
 * Who is asking, and from where. Only {@link AssetContexts} creates it, after checking access.
 *
 * @param issue       null outside an issue
 * @param requestType portal request type, or null for agents
 * @param canLink     may change the asset fields of the issue
 * @param canWrite    may change inventory in Snipe-IT
 */
public record AssetContext(ApplicationUser user, ProjectSettings settings, Issue issue, Integer requestType,
                           boolean canLink, boolean canWrite) {
    public boolean portal() {
        return requestType != null;
    }

    /** Fields offered here, with portal category restrictions applied. */
    public List<AssetField> fields() {
        if (!portal()) return settings.fields();
        return settings.fields().stream()
                .filter(field -> field.requestTypes().contains(requestType))
                .map(field -> field.forRequestType(requestType))
                .toList();
    }

    /** The named field, or every field when no name is given. */
    public List<AssetField> fields(String fieldId) {
        if (fieldId == null || fieldId.isBlank()) return fields();
        return List.of(field(fieldId));
    }

    public AssetField field(String fieldId) {
        return fields().stream().filter(field -> field.fieldId().equals(fieldId)).findFirst()
                .orElseThrow(() -> ApiException.forbidden("This asset field is not available here"));
    }

    static boolean permits(List<AssetField> fields, AssetType type, long category) {
        return fields.stream().anyMatch(field -> field.permits(type, category));
    }

    public void requireLink() {
        if (!canLink) throw ApiException.forbidden("You cannot edit the assets of this issue");
    }

    public void requireWrite() {
        if (!canWrite) throw ApiException.forbidden("You cannot change inventory from this issue");
    }
}
