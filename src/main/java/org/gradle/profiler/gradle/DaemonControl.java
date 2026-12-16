package org.gradle.profiler.gradle;

import org.gradle.profiler.GradleBuildConfiguration;
import org.gradle.profiler.Logging;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class DaemonControl {
    private static final long EXIT_TIMEOUT_SECONDS = 120;

    private final File gradleUserHome;
    private final Set<String> usedBuildProcessPids = new LinkedHashSet<>();

    public DaemonControl(File gradleUserHome) {
        this.gradleUserHome = gradleUserHome;
    }

    /**
     * Records the process that ran a build, so {@link #stop(GradleBuildConfiguration)} can wait for it to exit.
     */
    public void buildProcessUsed(String pid) {
        if (pid != null) {
            usedBuildProcessPids.add(pid);
        }
    }

    /**
     * Stops the daemons and waits for the processes that ran builds to exit.
     *
     * <p>{@code gradle --stop} returns before the daemon process has exited. Until then, the daemon still holds
     * files in the Gradle user home open, and may still modify them, e.g. while cleaning up caches.</p>
     */
    public void stop(GradleBuildConfiguration version) {
        Logging.startOperation("Stopping daemons");
        version.runGradle("--stop", "--gradle-user-home", gradleUserHome.getAbsolutePath());
        for (String pid : usedBuildProcessPids) {
            waitForExit(pid);
        }
        usedBuildProcessPids.clear();
    }

    private static void waitForExit(String pid) {
        Optional<ProcessHandle> process = ProcessHandle.of(Long.parseLong(pid));
        if (!process.isPresent()) {
            return;
        }
        try {
            process.get().onExit().get(EXIT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new IllegalStateException("Build process " + pid + " did not exit within " + EXIT_TIMEOUT_SECONDS + " seconds after stopping the daemons.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (ExecutionException e) {
            throw new RuntimeException(e.getCause());
        }
    }
}
