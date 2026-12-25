package io.github.snipeit.jira.assets;

import java.util.List;

/** @param nextOffset pass back to load more, or -1 at the end */
public record Page<T>(List<T> items, int nextOffset) {
    static <T> Page<T> empty() {
        return new Page<>(List.of(), -1);
    }
}
