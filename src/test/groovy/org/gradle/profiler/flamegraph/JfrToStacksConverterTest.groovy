package org.gradle.profiler.flamegraph

import jdk.jfr.AnnotationElement
import jdk.jfr.Configuration
import jdk.jfr.Event
import jdk.jfr.EventFactory
import jdk.jfr.Name
import jdk.jfr.Recording
import jdk.jfr.ValueDescriptor
import spock.lang.Specification
import spock.lang.TempDir

class JfrToStacksConverterTest extends Specification {

    private static final EventFactory BUILD_OPERATION_EVENTS = EventFactory.create(
        [new AnnotationElement(Name, "org.gradle.internal.operations.BuildOperation")],
        [
            new ValueDescriptor(long, "operationId"),
            new ValueDescriptor(long, "parentId"),
            new ValueDescriptor(String, "displayName"),
            new ValueDescriptor(long, "applicationId"),
        ]
    )

    @TempDir
    File tmpDir

    def converter = new JfrToStacksConverter([
        (DetailLevel.RAW)       : FlameGraphSanitizer.raw(),
        (DetailLevel.SIMPLIFIED): FlameGraphSanitizer.simplified(),
    ])

    def "prefixes stacks with the build operations they were sampled in"() {
        given:
        def jfrFile = record {
            def outsideOperations = Thread.start { burnCpu(1000) }
            buildOperation(1, 0, "Run build") {
                burnCpu(200)
                buildOperation(2, 1, "Task :compile; with separator") {
                    burnCpu(800)
                }
            }
            outsideOperations.join()
        }

        when:
        def stacks = converter.generateStacks(jfrFile, "test")

        then:
        [DetailLevel.RAW, DetailLevel.SIMPLIFIED].each { level ->
            def lines = cpuStacks(stacks, level).file.readLines()
            assert lines.any { it.startsWith("Run build_[k];Task :compile, with separator_[k];") }
            assert lines.any { it.startsWith("[no build operation];") }
            assert lines.every { it.startsWith("Run build_[k]") || it.startsWith("[no build operation];") }
        }
    }

    def "names the plugin or script that registered a callback"() {
        given:
        def jfrFile = record {
            buildOperation(1, 0, "Run build") {
                buildOperation(2, 1, "Apply plugin 'my.plugin' to project ':app'", 7) {
                    burnCpu(10)
                }
                buildOperation(3, 1, "Execute container callback action", 7) {
                    burnCpu(1000)
                }
            }
        }

        when:
        def stacks = converter.generateStacks(jfrFile, "test")

        then:
        def lines = cpuStacks(stacks, DetailLevel.SIMPLIFIED).file.readLines()
        lines.any { it.startsWith("Run build_[k];Execute container callback action [Apply plugin 'my.plugin' to project ':app']_[k];") }
    }

    def "writes wall time and CPU samples per build operation"() {
        given:
        def jfrFile = record {
            buildOperation(1, 0, "Run build") {
                buildOperation(2, 1, "Task :a") { burnCpu(500) }
            }
            buildOperation(3, 0, "Clean up caches") {}
            buildOperation(10, 0, "Run build") {
                buildOperation(11, 10, "Task :a") { burnCpu(500) }
                buildOperation(12, 10, "Task :b") { Thread.sleep(300) }
            }
        }

        when:
        converter.generateStacks(jfrFile, "test")

        then:
        def lines = new File(tmpDir, "test" + BuildOperationTable.FILE_SUFFIX).readLines()
        lines[0] == "wall_ms\tcount\tcpu_samples\tself_cpu_samples\twall_ms_per_build\toperation"
        def rows = lines.drop(1).collect { it.split("\t") }.collectEntries { [it[5], it] }
        rows.keySet() == ["Run build", "Task :a", "Task :b", "Clean up caches"] as Set
        lines[1].endsWith("\tRun build")
        // Two builds; the clean up belongs to the first
        rows.values().every { it[4].split(",").size() == 2 }
        rows["Clean up caches"][4].endsWith(",0")

        def runBuild = rows["Run build"]
        runBuild[1] == "2"
        runBuild[4].split(",").every { (it as long) >= 300 }

        def taskA = rows["Task :a"]
        taskA[1] == "2"
        (taskA[2] as long) > 0
        taskA[2] == taskA[3]
        (runBuild[2] as long) >= (taskA[2] as long)

        def taskB = rows["Task :b"]
        (taskB[0] as long) >= 300
        taskB[4].startsWith("0,")
    }

    def "does not add build operation frames when the recording has no build operations"() {
        given:
        def jfrFile = record { burnCpu(1000) }

        when:
        def stacks = converter.generateStacks(jfrFile, "test")

        then:
        def lines = cpuStacks(stacks, DetailLevel.SIMPLIFIED).file.readLines()
        !lines.isEmpty()
        lines.every { !it.contains("_[k]") && !it.startsWith("[no build operation]") }
        !new File(tmpDir, "test" + BuildOperationTable.FILE_SUFFIX).exists()
    }

    private File record(Closure<?> action) {
        def recording = new Recording(Configuration.getConfiguration("profile"))
        recording.start()
        try {
            action()
        } finally {
            recording.stop()
        }
        def jfrFile = new File(tmpDir, "recording.jfr")
        recording.dump(jfrFile.toPath())
        recording.close()
        return jfrFile
    }

    private static void buildOperation(long id, long parentId, String displayName, Closure<?> action) {
        buildOperation(id, parentId, displayName, 0, action)
    }

    private static void buildOperation(long id, long parentId, String displayName, long applicationId, Closure<?> action) {
        Event event = BUILD_OPERATION_EVENTS.newEvent()
        event.begin()
        action()
        event.set(0, id)
        event.set(1, parentId)
        event.set(2, displayName)
        event.set(3, applicationId)
        event.commit()
    }

    private static long burnCpu(long millis) {
        long deadline = System.nanoTime() + millis * 1_000_000
        long result = 0
        while (System.nanoTime() < deadline) {
            for (int i = 0; i < 10_000; i++) {
                result += Long.hashCode(result * 31 + i)
            }
        }
        return result
    }

    private static Stacks cpuStacks(List<Stacks> stacks, DetailLevel level) {
        def result = stacks.find { it.type == EventType.CPU && it.level == level }
        assert result != null
        return result
    }
}
