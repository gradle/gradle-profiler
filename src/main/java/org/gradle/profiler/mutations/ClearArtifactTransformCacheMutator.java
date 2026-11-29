package org.gradle.profiler.mutations;

import org.gradle.profiler.BuildMutator;

import java.io.File;
import java.util.List;

public class ClearArtifactTransformCacheMutator extends AbstractCacheCleanupMutator {

    public ClearArtifactTransformCacheMutator(File gradleUserHome, Schedule schedule) {
        super(gradleUserHome, schedule, "transforms-");
    }

    @Override
    protected List<File> collectCacheDirs(File cachesDir) {
        List<File> cacheDirs = super.collectCacheDirs(cachesDir);
        // Since Gradle 8.12, the artifact transforms cache is stored per Gradle version in caches/<version>/transforms
        File[] cachesChildren = cachesDir.listFiles();
        if (cachesChildren == null) {
            throw new IllegalStateException(String.format("Cannot list cache directories in %s", cachesDir));
        }
        for (File cachesChild : cachesChildren) {
            if (cachesChild.getName().matches("\\d+(\\.\\d+)*")) {
                File transformsDir = new File(cachesChild, "transforms");
                if (transformsDir.isDirectory()) {
                    cacheDirs.add(transformsDir);
                }
            }
        }
        return cacheDirs;
    }

    @Override
    protected void cleanupCacheDir(File cacheDir) {
        deleteFileOrDirectory(cacheDir);
    }

    public static class Configurator extends AbstractScheduledMutator.Configurator {
        @Override
        protected BuildMutator newInstance(BuildMutatorConfiguratorSpec spec, String key, Schedule schedule) {
            return new ClearArtifactTransformCacheMutator(spec.getGradleUserHome(), schedule);
        }
    }
}
