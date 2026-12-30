package org.gradle.profiler

import org.gradle.api.JavaVersion
import org.gradle.profiler.fixtures.AbstractProfilerIntegrationTest
import spock.lang.Requires

@Requires({ !OperatingSystem.isWindows() })
// See: https://github.com/gradle/gradle-profiler/issues/685
@Requires({ !OperatingSystem.isMacOS() || JavaVersion.current() < JavaVersion.VERSION_21 })
@Requires({ it.instance.isCurrentJvmSupportsMultipleGradleVersions() })
class DifferentialFlameGraphIntegrationTest extends AbstractProfilerIntegrationTest implements FlameGraphFixture {

    @Override
    def instrumentedBuildScript() {
        super.instrumentedBuildScript()
        // Append CPU-intensive work so profilers (JFR, async-profiler) reliably capture samples.
        // JFR samples at 10ms intervals, so each task needs to burn at least ~50ms of CPU.
        buildFile << """
            tasks.configureEach {
                doLast {
                    def hash = 0
                    for (int i = 0; i < 10_000_000; i++) {
                        hash = hash * 31 + i
                    }
                    println(hash)
                }
            }
        """
    }

    def "generates differential flame graphs with #profiler"() {
        given:
        instrumentedBuildScript()

        when:
        new Main().run("--project-dir", projectDir.absolutePath, "--output-dir", outputDir.absolutePath,
            "--gradle-version", latestSupportedGradleVersion,
            "--gradle-version", minimalSupportedGradleVersion,
            "--iterations", "3",
            "--profile", profiler,
            "assemble")

        then:
        logFile.find("<daemon: true").size() == 12
        logFile.find("<invocations: 3>").size() == 2

        and:
        assertGraphsGeneratedForVersions(latestSupportedGradleVersion, minimalSupportedGradleVersion)
        assertDifferentialGraphsGenerated([latestSupportedGradleVersion, minimalSupportedGradleVersion])

        where:
        profiler << ["async-profiler", "jfr"]
    }

    def "generates differential flame graphs with #profiler for scenario file"() {
        given:
        instrumentedBuildScript()
        def scenarioFile = file("performance.scenarios")
        scenarioFile << """
            upToDate {
                tasks = ["assemble"]
            }
        """.stripIndent()

        when:
        new Main().run("--project-dir", projectDir.absolutePath, "--output-dir", outputDir.absolutePath, "--gradle-version", latestSupportedGradleVersion, "--gradle-version", minimalSupportedGradleVersion,
            "--scenario-file", scenarioFile.absolutePath,
            "--iterations", "3",
            "--profile", profiler,
            "upToDate"
        )

        then:
        logFile.find("<daemon: true").size() == 12
        logFile.find("<invocations: 3>").size() == 2

        and:
        assertGraphsGenerated(['upToDate'], [latestSupportedGradleVersion, minimalSupportedGradleVersion], ['cpu'])
        assertDifferentialGraphsGenerated(['upToDate'], [latestSupportedGradleVersion, minimalSupportedGradleVersion])


        where:
        profiler << ["async-profiler", "jfr"]
    }

    def "generates differential flame graphs with #profiler for cross-build scenarios"() {
        given:
        instrumentedBuildScript()
        def scenarioFile = file("performance.scenarios")
        scenarioFile << """
            upToDate {
                tasks = ["assemble"]
            }
            help {
                tasks = ["help"]
            }
        """.stripIndent()

        when:
        new Main().run("--project-dir", projectDir.absolutePath, "--output-dir", outputDir.absolutePath, "--gradle-version", latestSupportedGradleVersion,
            "--scenario-file", scenarioFile.absolutePath,
            "--iterations", "3",
            "--profile", profiler,
            "upToDate", "help"
        )

        then:
        logFile.find("<daemon: true").size() == 11
        logFile.find("<invocations: 3>").size() == 2

        and:
        assertGraphsGeneratedForScenarios(latestSupportedGradleVersion, ['upToDate', 'help'])
        assertDifferentialGraphsGenerated(['upToDate', 'help'], [latestSupportedGradleVersion])


        where:
        profiler << ["async-profiler", "jfr"]
    }

    def "can disable generation of differential flame graphs"() {
        given:
        instrumentedBuildScript()

        when:
        new Main().run("--project-dir", projectDir.absolutePath, "--output-dir", outputDir.absolutePath,
            "--gradle-version", latestSupportedGradleVersion,
            "--gradle-version", minimalSupportedGradleVersion,
            "--no-diffs",
            "--iterations", "3",
            "--profile", "async-profiler",
            "assemble")

        then:
        logFile.find("<daemon: true").size() == 12
        logFile.find("<invocations: 3>").size() == 2

        and:
        assertGraphsGeneratedForVersions(latestSupportedGradleVersion, minimalSupportedGradleVersion)
        assertNoDifferentialFlameGraphsGenerated()
    }

    def "can disable generation of flame graphs with #profiler"() {
        given:
        instrumentedBuildScript()

        when:
        new Main().run("--project-dir", projectDir.absolutePath, "--output-dir", outputDir.absolutePath,
            "--gradle-version", latestSupportedGradleVersion,
            "--gradle-version", minimalSupportedGradleVersion,
            "--no-flame-graphs",
            "--iterations", "3",
            "--profile", profiler,
            "assemble")

        then:
        logFile.find("<daemon: true").size() == 12
        logFile.find("<invocations: 3>").size() == 2

        and:
        [latestSupportedGradleVersion, minimalSupportedGradleVersion].each { version ->
            assert new File(outputDir, "$version/$version$recordingSuffix").file
        }
        assertNoFlameGraphsGenerated()
        assertNoDifferentialFlameGraphsGenerated()

        where:
        profiler         | recordingSuffix
        "async-profiler" | ".stacks.txt"
        "jfr"            | ".jfr"
    }
}
