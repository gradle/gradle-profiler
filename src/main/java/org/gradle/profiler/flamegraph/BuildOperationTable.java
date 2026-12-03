package org.gradle.profiler.flamegraph;

import org.gradle.profiler.flamegraph.BuildOperationIndex.Operation;
import org.openjdk.jmc.common.item.IItem;
import org.openjdk.jmc.common.item.IItemCollection;
import org.openjdk.jmc.common.item.IItemIterable;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * Wall time and CPU samples per build operation, summed over the operations with the same display name.
 * Each root "Run build" operation counts as one build.
 */
public class BuildOperationTable {
    private static final String BUILD_ROOT_OPERATION = "Run build";

    /**
     * Suffix of the table written next to the stacks, when the recording has build operations.
     */
    public static final String FILE_SUFFIX = "-build-operations.tsv";

    private final Map<String, Row> rows = new HashMap<>();
    /**
     * Start times of the root operations, which identify the builds.
     */
    private final TreeSet<Long> buildStarts = new TreeSet<>();

    void add(BuildOperationIndex index, IItemCollection recording) {
        for (Operation operation : index.operations()) {
            if (operation.displayName.equals(BUILD_ROOT_OPERATION) && index.ancestry(operation).size() == 1) {
                buildStarts.add(operation.start);
            }
        }
        for (Operation operation : index.operations()) {
            List<Operation> ancestry = index.ancestry(operation);
            long rootStart = ancestry.get(ancestry.size() - 1).start;
            // Other root operations, like cache cleanup after the build, belong to the build before them
            Long buildStart = buildStarts.floor(rootStart);
            if (buildStart == null) {
                buildStart = rootStart;
                buildStarts.add(buildStart);
            }
            long duration = operation.end - operation.start;
            Row row = row(operation);
            row.count++;
            row.wallNanos += duration;
            row.wallNanosByBuild.merge(buildStart, duration, Long::sum);
        }
        for (IItemIterable events : recording) {
            for (IItem event : events) {
                if (!EventType.CPU.matches(event)) {
                    continue;
                }
                Operation innermost = index.innermostOperationAt(event);
                if (innermost == null) {
                    continue;
                }
                long samples = EventType.CPU.getValue(event);
                row(innermost).selfCpuSamples += samples;
                // An operation nested in one with the same name must not count twice
                Set<String> counted = new HashSet<>();
                for (Operation operation : index.ancestry(innermost)) {
                    if (counted.add(operation.displayName)) {
                        row(operation).cpuSamples += samples;
                    }
                }
            }
        }
    }

    boolean isEmpty() {
        return rows.isEmpty();
    }

    void write(File file) {
        List<Row> sorted = new ArrayList<>(rows.values());
        sorted.sort(Comparator.<Row>comparingLong(row -> -row.wallNanos).thenComparing(row -> row.name));
        try (BufferedWriter writer = Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8)) {
            writer.write("wall_ms\tcount\tcpu_samples\tself_cpu_samples\twall_ms_per_build\toperation\n");
            for (Row row : sorted) {
                String perBuild = buildStarts.stream()
                    .map(start -> String.valueOf(toMillis(row.wallNanosByBuild.getOrDefault(start, 0L))))
                    .collect(Collectors.joining(","));
                writer.write(toMillis(row.wallNanos) + "\t" + row.count + "\t" + row.cpuSamples + "\t" + row.selfCpuSamples + "\t" + perBuild + "\t" + row.name + "\n");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Row row(Operation operation) {
        return rows.computeIfAbsent(operation.displayName.replaceAll("\\s+", " "), Row::new);
    }

    private static long toMillis(long nanos) {
        return Math.round(nanos / 1_000_000.0);
    }

    private static class Row {
        final String name;
        long count;
        long wallNanos;
        final Map<Long, Long> wallNanosByBuild = new HashMap<>();
        long cpuSamples;
        long selfCpuSamples;

        Row(String name) {
            this.name = name;
        }
    }
}
