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
        // Since Gradle 8.12, the artifact transforms cache is stored per Gradle version in caches/<version>/transforms.
        // The version directory may also hold a snapshot, RC or milestone version, so instead of matching a version
        // pattern we clean the transforms directory of any caches child that has one. Other caches children
        // (modules-2, jars-*, build-cache-1, journal-1, ...) don't have a transforms directory and are left alone.
        File[] cachesChildren = cachesDir.listFiles();
        if (cachesChildren == null) {
            throw new IllegalStateException(String.format("Cannot list cache directories in %s", cachesDir));
        }
        for (File cachesChild : cachesChildren) {
            File transformsDir = new File(cachesChild, "transforms");
            if (transformsDir.isDirectory()) {
                cacheDirs.add(transformsDir);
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
