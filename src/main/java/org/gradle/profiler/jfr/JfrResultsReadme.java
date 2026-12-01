package org.gradle.profiler.jfr;

import org.gradle.profiler.flamegraph.BuildOperationTable;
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
import java.util.Arrays;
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
        File operationsTable = new File(outputDir, baseName + BuildOperationTable.FILE_SUFFIX);
        boolean hasOperationsTable = operationsTable.isFile();
        if (cpu != null) {
            out.append("Start with `").append(cpu.getFile().getName()).append("`");
            if (hasOperationsTable) {
                out.append(" for CPU and `").append(operationsTable.getName()).append("` for wall time");
            }
            out.append(".\n\n");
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
        if (hasOperationsTable) {
            out.append("- `").append(operationsTable.getName()).append("`: wall time and CPU samples per build operation, tab-separated, slowest first. Columns are under Wall time.\n");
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
            out.append("- `..._[k]`: a Gradle build operation. Build operations come first, outermost first. ")
                .append("The stack with the most samples starts with `").append(cpuSummary.hottestBuildOperations).append("`.\n");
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
        if (hasOperationsTable) {
            out.append("\n`").append(operationsTable.getName()).append("` has one row per build operation name:\n\n");
            out.append("- `wall_ms`: wall time, summed over the operations with that name. Operations running in parallel can add up to more than the build took.\n");
            out.append("- `count`: number of operations with that name.\n");
            out.append("- `cpu_samples`: CPU samples taken in the operation or in anything it ran.\n");
            out.append("- `self_cpu_samples`: CPU samples taken while no more specific operation ran on that thread.\n");
            out.append("- `wall_ms_per_build`: `wall_ms` split by build, in the order the builds ran.\n");
            out.append("- `operation`: the display name.\n");
        }
        if (cpuSummary != null && cpuSummary.hasBuildOperations) {
            out.append("\nFor single operations, the recording has one `org.gradle.internal.operations.BuildOperation` event per build operation:\n\n");
            out.append("    jfr print --events org.gradle.internal.operations.BuildOperation ").append(recordingPath(jfrFile)).append("\n\n");
            out.append("Fields: `operationId`, `parentId` (0 for the root), `displayName`, and on newer Gradle versions `applicationId` and `detailsClassName`. ");
            out.append("The event's start time and duration are the operation's.\n");
        }

        out.append("\n## Elsewhere\n\n");
        out.append("- With `--benchmark`, `benchmark.csv` and `benchmark.json` in the profiler output directory have each build's total time, warm-up builds included.\n");
        out.append("- With more than one scenario, `diffs/` has differential stacks between the scenarios.\n");

        try {
            Files.write(new File(outputDir, FILE_NAME).toPath(), out.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Path of the recording relative to the README. With one recording per build, the first one.
     */
    private static String recordingPath(File jfrFile) {
        if (!jfrFile.isDirectory()) {
            return jfrFile.getName();
        }
        File[] recordings = jfrFile.listFiles((dir, name) -> name.endsWith(".jfr"));
        if (recordings == null || recordings.length == 0) {
            return jfrFile.getName() + "/<recording>.jfr";
        }
        Arrays.sort(recordings);
        return jfrFile.getName() + "/" + recordings[0].getName();
    }

    private static Stacks find(List<Stacks> stacks, EventType type, DetailLevel level) {
        return stacks.stream().filter(s -> s.getType() == type && s.getLevel() == level).findFirst().orElse(null);
    }

    private static class StackSummary {
        final long total;
        final boolean hasBuildOperations;
        /**
         * Build operation frames of the stack with the most samples, e.g. {@code Run build_[k];Configure build_[k]}.
         */
        final String hottestBuildOperations;

        private StackSummary(long total, String hottestBuildOperations) {
            this.total = total;
            this.hasBuildOperations = hottestBuildOperations != null;
            this.hottestBuildOperations = hottestBuildOperations;
        }

        static StackSummary of(File stacksFile) {
            long total = 0;
            long hottestCount = 0;
            String hottestBuildOperations = null;
            try (BufferedReader reader = Files.newBufferedReader(stacksFile.toPath(), StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    int separator = line.lastIndexOf(' ');
                    if (separator < 0) {
                        continue;
                    }
                    long count = Long.parseLong(line.substring(separator + 1));
                    total += count;
                    String buildOperations = buildOperationPrefix(line.substring(0, separator));
                    if (buildOperations != null && (hottestBuildOperations == null || count > hottestCount)) {
                        hottestCount = count;
                        hottestBuildOperations = buildOperations;
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new StackSummary(total, hottestBuildOperations);
        }

        /**
         * The leading build operation frames of a stack, or null if it has none.
         */
        private static String buildOperationPrefix(String stack) {
            int end = -1;
            int frameStart = 0;
            while (frameStart < stack.length()) {
                int frameEnd = stack.indexOf(';', frameStart);
                if (frameEnd < 0) {
                    frameEnd = stack.length();
                }
                if (!stack.substring(frameStart, frameEnd).endsWith(BUILD_OPERATION_FRAME_SUFFIX)) {
                    break;
                }
                end = frameEnd;
                frameStart = frameEnd + 1;
            }
            return end < 0 ? null : stack.substring(0, end);
        }
    }
}
