package org.gradle.profiler.mutations;

import org.apache.commons.io.FileUtils;
import org.gradle.profiler.BuildContext;
import org.gradle.profiler.BuildInvoker;
import org.gradle.profiler.BuildMutator;
import org.gradle.profiler.ConfigUtil;
import org.gradle.profiler.ScenarioContext;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;

public abstract class AbstractScheduledMutator implements BuildMutator {

    private final Schedule schedule;

    public AbstractScheduledMutator(Schedule schedule) {
        this.schedule = schedule;
    }

    @Override
    public void validate(BuildInvoker invoker) {
        if (schedule != Schedule.SCENARIO && !invoker.allowsMutationBetweenBuilds()) {
            throw new IllegalStateException(this + " is not allowed to be executed between builds with invoker " + invoker
                + ". The " + Schedule.SCENARIO + " schedule is the only schedule allowed with this invoker."
                + " Change the schedule option for this mutator to " + Schedule.SCENARIO + ".");
        }
    }

    @Override
    public void beforeBuild(BuildContext context) {
        if (schedule == Schedule.BUILD) {
            executeOnSchedule();
        }
    }

    @Override
    public void beforeScenario(ScenarioContext context) {
        if (schedule == Schedule.SCENARIO) {
            executeOnSchedule();
        }
    }

    @Override
    public void beforeCleanup(BuildContext context) {
        if (schedule == Schedule.CLEANUP) {
            executeOnSchedule();
        }
    }

    abstract protected void executeOnSchedule();

    protected static void deleteFileOrDirectory(File target) {
        try {
            if (target.exists()) {
                FileUtils.forceDelete(target);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to delete '" + target.getAbsolutePath() + "'", e);
        }
    }

    protected static abstract class Configurator implements BuildMutatorConfigurator {
        @Override
        public BuildMutator configure(String key, BuildMutatorConfiguratorSpec spec) {
            Schedule schedule = ConfigUtil.enumValue(spec.getScenario(), key, Schedule.class, null);
            if (schedule == null) {
                throw new IllegalArgumentException("Schedule is not specified");
            }
            return newInstance(spec, key, schedule);
        }

        protected abstract BuildMutator newInstance(BuildMutatorConfiguratorSpec spec, String key, Schedule schedule);
    }

    @Override
    public String toString() {
        return getClass().getSimpleName() + "(" + schedule + ")";
    }

    public enum Schedule {
        SCENARIO, CLEANUP, BUILD
    }

    /**
     * Directory against which to resolve relative paths.
     */
    public enum FileRoot {
        /**
         * --project-dir (default)
         */
        PROJECT,
        /**
         * Gradle User Home, which by default is ./gradle-user-home relative to the working dir, not the project dir.
         */
        GRADLE_USER_HOME
    }
}
