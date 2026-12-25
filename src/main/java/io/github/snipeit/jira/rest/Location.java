package io.github.snipeit.jira.rest;

import io.github.snipeit.jira.ApiException;
import io.github.snipeit.jira.assets.AssetContext;
import io.github.snipeit.jira.assets.AssetContexts;
import jakarta.ws.rs.QueryParam;

/** Where the browser is: an issue, a portal request form, or a project. */
public class Location {
    @QueryParam("issueKey")
    String issueKey;
    /** Jira's edit form only knows the numeric id. */
    @QueryParam("issueId")
    Long issueId;
    @QueryParam("projectId")
    Long projectId;
    @QueryParam("portalId")
    Integer portalId;
    @QueryParam("requestTypeId")
    Integer requestTypeId;

    AssetContext resolve(AssetContexts contexts) {
        if (portalId != null && requestTypeId != null) return contexts.forPortal(portalId, requestTypeId);
        if (issueKey != null) return contexts.forIssue(issueKey);
        if (issueId != null) return contexts.forIssue(issueId);
        if (projectId != null) return contexts.forProject(projectId);
        throw ApiException.badRequest("Name an issue, project or portal request");
    }
}
