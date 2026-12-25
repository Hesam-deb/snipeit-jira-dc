package io.github.snipeit.jira.assets;

import com.atlassian.jira.bc.issue.IssueService;
import com.atlassian.jira.bc.issue.search.SearchService;
import com.atlassian.jira.issue.CustomFieldManager;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.context.ProjectContext;
import com.atlassian.jira.issue.fields.CustomField;
import com.atlassian.jira.issue.search.SearchException;
import com.atlassian.jira.web.bean.PagerFilter;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.SnipeItClient;
import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.settings.AssetField;
import io.github.snipeit.jira.settings.ProjectSettings;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** The Jira side: asset references stored in native text fields of an issue. */
@Named
public class AssetLinks {
    private static final String FIELD_TYPES = "com.atlassian.jira.plugin.system.customfieldtypes:";
    private static final String TEXT_FIELD = FIELD_TYPES + "textfield";
    private static final String TEXT_AREA = FIELD_TYPES + "textarea";
    private static final int TEXT_FIELD_LIMIT = 254;

    public record Ticket(String key, String summary, String status) {
    }

    private final CustomFieldManager customFields;
    private final IssueService issues;
    private final SearchService search;
    private final JiraLocks locks;

    @Inject
    public AssetLinks(@ComponentImport CustomFieldManager customFields, @ComponentImport IssueService issues,
                      @ComponentImport SearchService search, JiraLocks locks) {
        this.customFields = customFields;
        this.issues = issues;
        this.search = search;
        this.locks = locks;
    }

    /** Text fields that can hold asset references. */
    public List<CustomField> textFields() {
        return customFields.getCustomFieldObjects().stream().filter(AssetLinks::isText).toList();
    }

    public CustomField createField(long projectId, String name) {
        if (name == null || name.isBlank() || name.length() > 100) {
            throw ApiException.badRequest("Enter a field name of up to 100 characters");
        }
        try {
            return customFields.createCustomField(name.trim(), "Assets selected through Snipe-IT for Jira",
                    customFields.getCustomFieldType(TEXT_AREA), customFields.getCustomFieldSearcher(FIELD_TYPES + "textsearcher"),
                    List.of(new ProjectContext(projectId)), Collections.singletonList(null)); // null means all issue types
        } catch (org.ofbiz.core.entity.GenericEntityException e) {
            throw new IllegalStateException("Jira could not create the field", e);
        }
    }

    /** The Jira field behind an asset field, provided it still applies to the project. */
    public CustomField jiraField(AssetField field, long projectId, Issue issue) {
        CustomField jiraField = customFields.getCustomFieldObject(field.fieldId());
        if (jiraField == null || !isText(jiraField) || !jiraField.isInScope(projectId, issue == null ? null : issue.getIssueTypeId())) {
            throw ApiException.conflict("The asset field " + field.fieldId() + " is missing or does not apply to this project");
        }
        return jiraField;
    }

    private static boolean isText(CustomField field) {
        String type = field.getCustomFieldType().getKey();
        return type.equals(TEXT_FIELD) || type.equals(TEXT_AREA);
    }

    public List<AssetRef> read(Issue issue, CustomField field) {
        return AssetRef.parseAll((String) issue.getCustomFieldValue(field));
    }

    /** @param expected value the user saw, so that concurrent edits are not overwritten */
    public void save(AssetContext context, AssetField field, List<AssetRef> refs, String expected) {
        if (!field.multiple() && refs.size() > 1) throw ApiException.badRequest("This field accepts one asset");
        String value = AssetRef.format(refs);
        long issueId = context.issue().getId();
        locks.locked("issue." + issueId, () -> {
            Issue current = issues.getIssue(context.user(), issueId).getIssue();
            CustomField jiraField = jiraField(field, context.settings().projectId(), current);
            if (!AssetRef.format(read(current, jiraField)).equals(Objects.requireNonNullElse(expected, ""))) {
                throw ApiException.conflict("The linked assets changed in the meantime. Refresh and try again.");
            }
            if (value.length() > TEXT_FIELD_LIMIT && jiraField.getCustomFieldType().getKey().equals(TEXT_FIELD)) {
                throw ApiException.badRequest("This single-line field is full. Use a multi-line text field for more assets.");
            }
            var parameters = issues.newIssueInputParameters();
            parameters.setRetainExistingValuesWhenParameterNotProvided(true, true);
            parameters.setSkipScreenCheck(true); // The field does not have to be on the edit screen.
            parameters.addCustomFieldValue(jiraField.getId(), value);
            var update = issues.validateUpdate(context.user(), issueId, parameters);
            if (!update.isValid() || !issues.update(context.user(), update).isValid()) {
                throw ApiException.badRequest("Jira rejected the change: " + String.join(" ", update.getErrorCollection().getErrorMessages())
                        + String.join(" ", update.getErrorCollection().getErrors().values()));
            }
            return null;
        });
    }

    /** Issues of this project that link the asset and that the user can see. */
    public Page<Ticket> tickets(AssetContext context, AssetRef ref, int offset) {
        ProjectSettings settings = context.settings();
        String fields = settings.fields().stream()
                .map(field -> "cf[" + field.fieldId().substring("customfield_".length()) + "] ~ \"" + ref + "\"")
                .collect(Collectors.joining(" OR "));
        var query = search.parseQuery(context.user(), "project = " + settings.projectId() + " AND (" + fields + ") ORDER BY key DESC");
        if (!query.isValid()) {
            throw ApiException.conflict("Asset fields need the Free Text Searcher. Set it in Jira's custom fields, then reindex.");
        }
        try {
            var page = search.search(context.user(), query.getQuery(), new PagerFilter<>(offset, SnipeItClient.PAGE_SIZE));
            // Text search is fuzzy; keep exact references only.
            List<Ticket> tickets = page.getResults().stream().filter(issue -> links(issue, settings, ref))
                    .map(issue -> new Ticket(issue.getKey(), issue.getSummary(), issue.getStatus().getName())).toList();
            int next = offset + page.getResults().size();
            return new Page<>(tickets, !page.getResults().isEmpty() && next < page.getTotal() ? next : -1);
        } catch (SearchException e) {
            throw new IllegalStateException("Jira issue search failed", e);
        }
    }

    private boolean links(Issue issue, ProjectSettings settings, AssetRef ref) {
        return settings.fields().stream().map(field -> customFields.getCustomFieldObject(field.fieldId()))
                .filter(Objects::nonNull)
                .map(field -> (String) issue.getCustomFieldValue(field))
                .anyMatch(value -> value != null && List.of(value.trim().split("[\\s,]+")).contains(ref.toString()));
    }
}
