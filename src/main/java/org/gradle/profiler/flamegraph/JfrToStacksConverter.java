package org.gradle.profiler.flamegraph;

import com.google.common.base.Splitter;
import org.openjdk.jmc.common.IMCFrame;
import org.openjdk.jmc.common.IMCStackTrace;
import org.openjdk.jmc.common.item.IItem;
import org.openjdk.jmc.common.item.IItemCollection;
import org.openjdk.jmc.common.item.ItemToolkit;
import org.openjdk.jmc.flightrecorder.CouldNotLoadRecordingException;
import org.openjdk.jmc.flightrecorder.JfrAttributes;
import org.openjdk.jmc.flightrecorder.JfrLoaderToolkit;
import org.openjdk.jmc.flightrecorder.stacktrace.FrameSeparator;
import org.openjdk.jmc.flightrecorder.stacktrace.FrameSeparator.FrameCategorization;
import org.openjdk.jmc.flightrecorder.stacktrace.StacktraceFormatToolkit;

import javax.annotation.Nullable;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static java.util.Objects.requireNonNull;

/**
 * Converts JFR recordings to the collapsed stacks format used by the FlameGraph tool.
 *
 * <p>When the recording contains Gradle build operation events, each stack is prefixed
 * with the chain of build operations the sample was taken in.</p>
 */
public class JfrToStacksConverter {
    /**
     * Root frame for samples taken outside any build operation, when the recording has build operations.
     */
    static final String NO_BUILD_OPERATION_FRAME = "[no build operation]";
    private static final Splitter STACK_SPLITTER = Splitter.on(';').omitEmptyStrings();

    private final Map<DetailLevel, FlameGraphSanitizer> sanitizers;

    public JfrToStacksConverter(Map<DetailLevel, FlameGraphSanitizer> sanitizers) {
        this.sanitizers = sanitizers;
    }

    public List<Stacks> generateStacks(File jfrFile, String outputBaseName) {
        Stream<File> jfrFiles = jfrFile.isDirectory()
            ? Stream.of(requireNonNull(jfrFile.listFiles((dir, name) -> name.endsWith(".jfr"))))
            : Stream.of(jfrFile);
        List<Recording> recordings = jfrFiles
            .map(file -> {
                try {
                    return new Recording(JfrLoaderToolkit.loadEvents(file));
                } catch (IOException | CouldNotLoadRecordingException e) {
                    throw new RuntimeException(e);
                }
            }).collect(Collectors.toList());

        List<Stacks> stacks = new ArrayList<>();
        for (EventType type : EventType.values()) {
            for (DetailLevel level : DetailLevel.values()) {
                String eventFileBaseName = outputBaseName + Stacks.postFixFor(type, level);
                File stacksFile = generateStacks(jfrFile.getParentFile(), eventFileBaseName, recordings, type, level);
                if (stacksFile != null) {
                    stacks.add(new Stacks(stacksFile, type, level, eventFileBaseName));
                }
            }
        }
        writeBuildOperationTable(recordings, new File(jfrFile.getParentFile(), outputBaseName + BuildOperationTable.FILE_SUFFIX));
        return stacks;
    }

    private static void writeBuildOperationTable(List<Recording> recordings, File file) {
        BuildOperationTable table = new BuildOperationTable();
        for (Recording recording : recordings) {
            table.add(recording.buildOperations, recording.events);
        }
        if (!table.isEmpty()) {
            table.write(file);
        }
    }

    @Nullable
    private File generateStacks(File baseDir, String eventFileBaseName, List<Recording> recordings, EventType type, DetailLevel level) {
        StackFolder folder = new StackFolder(new Options(type, level.isShowArguments(), level.isShowLineNumbers(), level.isTrimToBuildOperation()));
        for (Recording recording : recordings) {
            StreamSupport.stream(recording.events.spliterator(), false)
                .flatMap(eventStream -> StreamSupport.stream(eventStream.spliterator(), false))
                .filter(type::matches)
                .filter(event -> getStackTrace(event) != null)
                .forEach(event -> folder.add(event, recording.buildOperations));
        }
        if (folder.isEmpty()) {
            return null;
        }
        File stacksFile = new File(baseDir, eventFileBaseName + Stacks.STACKS_FILE_SUFFIX);
        writeFoldedStacks(folder, sanitizers.get(level), stacksFile);
        return stacksFile;
    }

    /**
     * Writes one line per folded stack. Build operation frames are kept as they are,
     * only the Java frames below them are sanitized.
     */
    private static void writeFoldedStacks(StackFolder folder, FlameGraphSanitizer sanitizer, File targetFile) {
        targetFile.getParentFile().mkdirs();
        try (BufferedWriter writer = Files.newBufferedWriter(targetFile.toPath(), StandardCharsets.UTF_8)) {
            for (Map.Entry<String, Map<String, Long>> byOperations : folder.foldedStacks.entrySet()) {
                String operationFrames = byOperations.getKey();
                for (Map.Entry<String, Long> entry : byOperations.getValue().entrySet()) {
                    String javaFrames = String.join(";", sanitizer.sanitize(STACK_SPLITTER.splitToList(entry.getKey())));
                    String stack = operationFrames.isEmpty() || javaFrames.isEmpty()
                        ? operationFrames + javaFrames
                        : operationFrames + ";" + javaFrames;
                    if (!stack.isEmpty()) {
                        writer.write(String.format("%s %d%n", stack, entry.getValue()));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static IMCStackTrace getStackTrace(IItem event) {
        return ItemToolkit.getItemType(event).getAccessor(JfrAttributes.EVENT_STACKTRACE.getKey()).getMember(event);
    }

    private static class Recording {
        private final IItemCollection events;
        private final BuildOperationIndex buildOperations;

        Recording(IItemCollection events) {
            this.events = events;
            this.buildOperations = BuildOperationIndex.of(events);
        }
    }

    private static class StackFolder {
        private static final String BUILD_OPERATION_INFRASTRUCTURE = "org.gradle.internal.operations.DefaultBuildOperationRunner";

        private final Options options;
        /**
         * Build operation frames -> Java frames -> value.
         */
        private final Map<String, Map<String, Long>> foldedStacks = new LinkedHashMap<>();

        public StackFolder(Options options) {
            this.options = options;
        }

        public void add(IItem event, BuildOperationIndex buildOperations) {
            List<IMCFrame> frames = new ArrayList<>(getStackTrace(event).getFrames());
            Collections.reverse(frames);
            String operationFrames = "";
            if (!buildOperations.isEmpty()) {
                List<String> operations = buildOperations.operationChainAt(event);
                if (operations == null) {
                    operationFrames = NO_BUILD_OPERATION_FRAME;
                } else {
                    operationFrames = operations.stream()
                        .map(StackFolder::operationFrameName)
                        .collect(Collectors.joining(";"));
                    if (options.isTrimToBuildOperation()) {
                        frames = framesBelowBuildOperationInfrastructure(frames);
                    }
                }
            }
            String javaFrames = frames.stream()
                .map(this::frameName)
                .collect(Collectors.joining(";"));
            foldedStacks.computeIfAbsent(operationFrames, k -> new LinkedHashMap<>())
                .merge(javaFrames, getValue(event), Long::sum);
        }

        public boolean isEmpty() {
            return foldedStacks.isEmpty();
        }

        /**
         * Drops the frames that run the enclosing build operations, since the build operation frames already show them.
         */
        private static List<IMCFrame> framesBelowBuildOperationInfrastructure(List<IMCFrame> frames) {
            for (int i = frames.size() - 1; i >= 0; i--) {
                if (frames.get(i).getMethod().getType().getFullName().startsWith(BUILD_OPERATION_INFRASTRUCTURE)) {
                    return frames.subList(i + 1, frames.size());
                }
            }
            return frames;
        }

        private static String operationFrameName(String displayName) {
            // ';' separates frames and line breaks separate stacks in the collapsed format
            return displayName.replace(';', ',').replaceAll("\\s+", " ") + "_[k]";
        }

        private String frameName(IMCFrame frame) {
            String frameName = StacktraceFormatToolkit.formatFrame(
                frame,
                new FrameSeparator(options.isShowLineNumbers() ? FrameCategorization.LINE : FrameCategorization.METHOD, false),
                false,
                false,
                true,
                true,
                options.isShowArguments(),
                true
            );
            return frame.getType() == IMCFrame.Type.UNKNOWN
                ? frameName
                : frameName + "_[j]";
        }

        private long getValue(IItem event) {
            return options.getEventType().getValue(event);
        }
    }

    public static class Options {
        private final EventType eventType;
        private final boolean showArguments;
        private final boolean showLineNumbers;
        private final boolean trimToBuildOperation;

        public Options(EventType eventType, boolean showArguments, boolean showLineNumbers, boolean trimToBuildOperation) {
            this.eventType = eventType;
            this.showArguments = showArguments;
            this.showLineNumbers = showLineNumbers;
            this.trimToBuildOperation = trimToBuildOperation;
        }

        public EventType getEventType() {
            return eventType;
        }

        public boolean isShowArguments() {
            return showArguments;
        }

        public boolean isShowLineNumbers() {
            return showLineNumbers;
        }

        public boolean isTrimToBuildOperation() {
            return trimToBuildOperation;
        }
    }

}
