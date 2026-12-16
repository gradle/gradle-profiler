package org.gradle.profiler.mutations;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public abstract class AbstractCacheCleanupMutator extends AbstractScheduledMutator {

    private final File gradleUserHome;
    private final String cacheNamePrefix;

    public AbstractCacheCleanupMutator(File gradleUserHome, Schedule schedule, String cacheNamePrefix) {
        super(schedule);
        this.gradleUserHome = gradleUserHome;
        this.cacheNamePrefix = cacheNamePrefix;
    }

    @Override
    protected void executeOnSchedule() {
        System.out.println("> Cleaning " + cacheNamePrefix + " caches in " + gradleUserHome);
        File cachesDir = new File(gradleUserHome, "caches");
        if (cachesDir.isDirectory()) {
            for (File cacheDir : collectCacheDirs(cachesDir)) {
                if (cacheDir.isDirectory()) {
                    cleanupCacheDir(cacheDir);
                }
            }
        }
    }

    /**
     * Returns the cache directories to clean up. The default implementation returns the direct children of the given
     * caches directory whose name starts with the configured cache name prefix.
     */
    protected List<File> collectCacheDirs(File cachesDir) {
        File[] cacheDirs = cachesDir.listFiles((File file) -> file.getName().startsWith(cacheNamePrefix));
        if (cacheDirs == null) {
            throw new IllegalStateException(String.format("Cannot find cache directories with prefix '%s' in %s", cacheNamePrefix, gradleUserHome));
        }
        return new ArrayList<>(Arrays.asList(cacheDirs));
    }

    protected abstract void cleanupCacheDir(File cacheDir);
}
