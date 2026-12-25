package io.github.snipeit.jira.assets;

import io.github.snipeit.jira.client.AssetRef;
import io.github.snipeit.jira.client.AssetType;

/** One row in a list. Everything after {@code categoryId} is null for portal customers. */
public record AssetSummary(AssetRef ref, AssetType type, String title, long categoryId, String category, String assetTag,
                           String serial, String manufacturer, String modelNumber, String assignee, String status,
                           String statusMeta, String url) {
}
