package org.gradle.profiler.jfr

import org.gradle.profiler.flamegraph.BuildOperationTable
import org.gradle.profiler.flamegraph.DetailLevel
import org.gradle.profiler.flamegraph.EventType
import org.gradle.profiler.flamegraph.Stacks
import spock.lang.Specification
import spock.lang.TempDir

class JfrResultsReadmeTest extends Specification {

    @TempDir
    File dir

    def "describes stacks with build operations"() {
        given:
        def jfr = new File(dir, "scenario.jfr")
        def stacks = [
            stacks(EventType.CPU, DetailLevel.SIMPLIFIED,
                "Run build_[k];Configure build_[k];Foo.bar()_[j] 3",
                "[no build operation];Thread.run()_[j] 1"),
            stacks(EventType.CPU, DetailLevel.RAW, "Run build_[k];Foo.bar(int)_[j] 4"),
        ]

        when:
        JfrResultsReadme.write(jfr, "scenario", stacks)

        then:
        def readme = new File(dir, "README.md").text
        readme.contains("Start with `scenario-cpu-simplified-stacks.txt`.")
        readme.contains("- `scenario.jfr`: the JFR recording with all events.")
        readme.contains("- `scenario-cpu-raw-stacks.txt`: CPU, counted in samples, all frames.")
        readme.contains("`..._[k]`: a Gradle build operation")
        readme.contains("The stack with the most samples starts with `Run build_[k];Configure build_[k]`.")
        readme.contains("4 CPU samples; one sample is 25.00% of the total.")
        readme.contains("jfr print --events org.gradle.internal.operations.BuildOperation scenario.jfr\n")
    }

    def "points to the build operation table when there is one"() {
        given:
        new File(dir, "scenario" + BuildOperationTable.FILE_SUFFIX).text = "wall_ms\tcount\tcpu_samples\tself_cpu_samples\twall_ms_per_build\toperation\n"
        def stacks = [stacks(EventType.CPU, DetailLevel.SIMPLIFIED, "Run build_[k];Foo.bar()_[j] 1")]

        when:
        JfrResultsReadme.write(new File(dir, "scenario.jfr"), "scenario", stacks)

        then:
        def readme = new File(dir, "README.md").text
        readme.contains("Start with `scenario-cpu-simplified-stacks.txt` for CPU and `scenario-build-operations.tsv` for wall time.")
        readme.contains("- `scenario-build-operations.tsv`: wall time and CPU samples per build operation")
        readme.contains("- `wall_ms_per_build`:")
    }

    def "names the first recording when there is one per build"() {
        given:
        def jfrDir = new File(dir, "scenario.jfr")
        jfrDir.mkdirs()
        new File(jfrDir, "jfr-1.jfr").createNewFile()
        new File(jfrDir, "jfr-0.jfr").createNewFile()
        def stacks = [stacks(EventType.CPU, DetailLevel.SIMPLIFIED, "Run build_[k];Foo.bar()_[j] 1")]

        when:
        JfrResultsReadme.write(jfrDir, "scenario", stacks)

        then:
        def readme = new File(dir, "README.md").text
        readme.contains("- `scenario.jfr`: the JFR recordings, one per build")
        readme.contains("jfr print --events org.gradle.internal.operations.BuildOperation scenario.jfr/jfr-0.jfr\n")
    }

    def "does not describe build operations when the stacks have none"() {
        given:
        def stacks = [stacks(EventType.CPU, DetailLevel.SIMPLIFIED, "Thread.run()_[j];Foo.bar()_[j] 2")]

        when:
        JfrResultsReadme.write(new File(dir, "scenario.jfr"), "scenario", stacks)

        then:
        def readme = new File(dir, "README.md").text
        readme.contains("2 CPU samples")
        !readme.contains("_[k]")
        !readme.contains("org.gradle.internal.operations.BuildOperation")
        !readme.contains("build-operations.tsv")
    }

    private Stacks stacks(EventType type, DetailLevel level, String... lines) {
        def baseName = "scenario" + Stacks.postFixFor(type, level)
        def file = new File(dir, baseName + Stacks.STACKS_FILE_SUFFIX)
        file.text = lines.join("\n") + "\n"
        new Stacks(file, type, level, baseName)
    }
}
