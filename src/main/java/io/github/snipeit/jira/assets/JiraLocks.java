package io.github.snipeit.jira.assets;

import com.atlassian.beehive.ClusterLockService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import io.github.snipeit.jira.ApiException;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import java.util.function.Supplier;

/** Serializes changes to the same thing across all Jira nodes. */
@Named
public class JiraLocks {
    private final ClusterLockService locks;

    @Inject
    public JiraLocks(@ComponentImport ClusterLockService locks) {
        this.locks = locks;
    }

    <T> T locked(String name, Supplier<T> change) {
        var lock = locks.getLockForName("snipeit." + name);
        if (!lock.tryLock()) throw ApiException.conflict("Someone else is changing this right now. Refresh and try again.");
        try {
            return change.get();
        } finally {
            lock.unlock();
        }
    }
}
