package org.gradle.profiler.jfr;

import org.gradle.profiler.flamegraph.DetailLevel;
import org.gradle.profiler.flamegraph.EventType;
import org.gradle.profiler.flamegraph.FlameGraphGenerator;
import org.gradle.profiler.flamegraph.Stacks;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/**
 * Writes a README next to the JFR results, describing the files and how to read them.
 */
class JfrResultsReadme {
    static final String FILE_NAME = "README.md";

    private static final String BUILD_OPERATION_FRAME_SUFFIX = "_[k]";

    static void write(File jfrFile, String baseName, List<Stacks> stacks) {
        File outputDir = jfrFile.getParentFile();
        StringBuilder out = new StringBuilder();
        out.append("# JFR profile: ").append(baseName).append("\n\n");

        Stacks cpu = find(stacks, EventType.CPU, DetailLevel.SIMPLIFIED);
        StackSummary cpuSummary = cpu == null ? null : StackSummary.of(cpu.getFile());
        if (cpu != null) {
            out.append("Start with `").append(cpu.getFile().getName()).append("`.\n\n");
        }

        out.append("## Files\n\n");
        out.append("- `").append(jfrFile.getName()).append("`: the JFR recording");
        if (jfrFile.isDirectory()) {
            out.append("s, one per build");
        }
        out.append(" with all events. Query with `jfr print`, `jfr summary` or a JFR tool.\n");
        for (Stacks stack : stacks) {
            out.append("- `").append(stack.getFile().getName()).append("`: ")
                .append(stack.getType().getDisplayName()).append(", counted in ").append(stack.getType().getUnitOfMeasure()).append(", ")
                .append(stack.getLevel() == DetailLevel.RAW ? "all frames" : "simplified: Gradle infrastructure frames collapsed, simple class names")
                .append(".\n");
        }
        if (new File(outputDir, cpu == null ? "" : cpu.getFileBaseName() + FlameGraphGenerator.FLAME_FILE_SUFFIX).isFile()) {
            out.append("- `*").append(FlameGraphGenerator.FLAME_FILE_SUFFIX).append("`, `*").append(FlameGraphGenerator.ICICLE_FILE_SUFFIX)
                .append("`: the same stacks as flame and icicle graphs, for viewing in a browser.\n");
        }

        out.append("\n## Stack format\n\n");
        out.append("One stack per line: `frame;frame;...;frame count`, outermost frame first. ");
        out.append("`count` is in the unit listed above, summed over all builds in the recording.\n");
        if (cpuSummary != null && cpuSummary.hasBuildOperations) {
            out.append("\n");
            out.append("- `..._[k]`: a Gradle build operation, e.g. `Run build_[k];Configure build_[k];Configure project :app_[k]`. Build operations come first, outermost first.\n");
            out.append("- `..._[j]`: a Java frame.\n");
            out.append("- `[no build operation]`: samples on threads not running a build operation at the time, e.g. daemon or background threads.\n");
            out.append("- `<operation> [Apply plugin <id> to project <path>]`: a callback or listener, followed by the plugin or script that registered it.\n");
            out.append("\nIn simplified stacks, the Java frames that only run the build operations are dropped, since the build operation frames replace them.\n");
        }

        if (cpuSummary != null) {
            out.append("\n## Coverage\n\n");
            out.append(cpuSummary.total).append(" CPU samples");
            if (cpuSummary.total > 0) {
                out.append(String.format(Locale.ROOT, "; one sample is %.2f%% of the total", 100.0 / cpuSummary.total));
            }
            out.append(". Small shares are noisy with few samples.\n");
        }

        out.append("\n## Wall time\n\n");
        out.append("CPU samples show where CPU time went, not where the build waited. ");
        out.append("For waiting, see the monitor-blocked and IO stacks, if present.\n");
        if (cpuSummary != null && cpuSummary.hasBuildOperations) {
            out.append("\nThe recording also has one `org.gradle.internal.operations.BuildOperation` event per build operation, with its wall time:\n\n");
            out.append("    jfr print --events org.gradle.internal.operations.BuildOperation <recording>.jfr\n\n");
            out.append("Fields: `operationId`, `parentId` (0 for the root), `displayName`, and on newer Gradle versions `applicationId` and `startThread`. ");
            out.append("The event's start time and duration are the operation's.\n");
        }

        try {
            Files.write(new File(outputDir, FILE_NAME).toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Stacks find(List<Stacks> stacks, EventType type, DetailLevel level) {
        return stacks.stream().filter(s -> s.getType() == type && s.getLevel() == level).findFirst().orElse(null);
    }

    private static class StackSummary {
        final long total;
        final boolean hasBuildOperations;

        private StackSummary(long total, boolean hasBuildOperations) {
            this.total = total;
            this.hasBuildOperations = hasBuildOperations;
        }

        static StackSummary of(File stacksFile) {
            long total = 0;
            boolean hasBuildOperations = false;
            try (BufferedReader reader = Files.newBufferedReader(stacksFile.toPath(), StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int separator = line.lastIndexOf(' ');
                    if (separator < 0) {
                        continue;
                    }
                    total += Long.parseLong(line.substring(separator + 1));
                    hasBuildOperations |= line.substring(0, separator).contains(BUILD_OPERATION_FRAME_SUFFIX + ";");
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new StackSummary(total, hasBuildOperations);
        }
    }
}
