package org.gradle.profiler.heapdump;

import org.gradle.profiler.GradleArgsCalculator;
import org.gradle.profiler.Profiler;
import org.gradle.profiler.ScenarioSettings;
import org.gradle.profiler.gradle.GradleScenarioDefinition;
import org.gradle.profiler.instrument.GradleInstrumentation;

import java.io.File;
import java.io.PrintWriter;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

public class HeapDumpProfiler extends Profiler {
    @Override
    public boolean requiresGradle() {
        return true;
    }

    @Override
    public GradleArgsCalculator newGradleArgsCalculator(ScenarioSettings settings) {
        return new GradleInstrumentation() {
            @Override
            protected void generateInitScriptBody(PrintWriter writer) {
                File baseName = settings.profilerOutputLocationFor("");
                writer.println("new org.gradle.trace.heapdump.HeapDump(gradle, new File(new URI('" + baseName.toURI() + "')))");
            }
        };
    }

    @Override
    public void validate(ScenarioSettings settings, Consumer<String> reporter) {
        if (isDryRunBuild(settings)) {
            reporter.accept("Profiler " + toString() + " does not support dry run builds, since no tasks execute and the heap dump is captured when the build completes. Remove the -m or --dry-run flag from the scenario or the invocation to capture a heap dump.");
        }
    }

    private static boolean isDryRunBuild(ScenarioSettings settings) {
        if (settings.getInvocationSettings().isDryRun()) {
            return true;
        }
        List<String> gradleArgs = settings.getScenario() instanceof GradleScenarioDefinition
            ? ((GradleScenarioDefinition) settings.getScenario()).getGradleArgs()
            : Collections.emptyList();
        return gradleArgs.stream().anyMatch(arg -> arg.equals("-m") || arg.equals("--dry-run"));
    }

    @Override
    public void summarizeResultFile(File resultFile, Consumer<String> consumer) {
        if (resultFile.getName().endsWith(".hprof") || resultFile.getName().endsWith(".jmap")) {
            consumer.accept(resultFile.getAbsolutePath());
        }
    }

    @Override
    public String toString() {
        return "heap-dump";
    }
}
