package org.gradle.profiler

import org.gradle.profiler.fixtures.compatibility.gradle.AbstractGradleCrossVersionTest
import org.gradle.profiler.fixtures.file.LeaksFileHandles

// https://github.com/gradle/gradle-profiler/issues/714
// The Gradle user home is inside the test dir, so the native libraries Gradle loads from it are held open too,
// e.g. native-platform-file-events.dll
@LeaksFileHandles({ OperatingSystem.isWindows() && it.name.startsWith("native-platform") && it.name.endsWith(".dll") })
class ClearCacheMutatorsGradleCrossVersionTest extends AbstractGradleCrossVersionTest {

    // See: https://github.com/gradle/gradle-profiler/issues/603
    def "clears transform cache when asked"() {
        given:
        warmups = 1
        iterations = 1
        buildFile << """
            import org.gradle.api.artifacts.transform.TransformParameters

            plugins {
                id 'java-library'
            }

            def usage = Attribute.of('usage', String)
            def artifactType = Attribute.of('artifactType', String)

            repositories {
                mavenCentral()
            }
            dependencies {
                attributesSchema {
                    attribute(usage)
                }

                registerTransform(FileSizer) {
                    from.attribute(artifactType, 'jar')
                    to.attribute(artifactType, 'size')
                }

                implementation 'com.google.guava:guava:21.0'
            }
            configurations {
                runtimeClasspath {
                    attributes { attribute usage, 'api' }
                }
            }

            abstract class FileSizer implements TransformAction<TransformParameters.None> {
               @InputArtifact
                abstract Provider<FileSystemLocation> getInputArtifact()

                void transform(TransformOutputs outputs) {
                    def input = inputArtifact.get().asFile
                    def output = outputs.file(input.name + ".txt")
                    println "Transforming \${input.name} to \${output.name}"
                    output.text = String.valueOf(input.length())
                }
            }

            task resolve(type: Copy) {
                def artifacts = configurations.runtimeClasspath.incoming.artifactView {
                    attributes { it.attribute(artifactType, 'size') }
                }.artifacts
                from artifacts.artifactFiles
                into "\${projectDir}/libs"
            }
        """

        def scenarios = file("performance.scenario")
        scenarios.text = """
            buildTarget {
                // Warm daemons don't allow cleaning caches
                daemon = cold
                clear-transform-cache-before = BUILD
                tasks = ["clean", "resolve"]
            }
        """

        when:
        run([
            "--gradle-version", gradleVersion,
            "--benchmark",
            "--scenario-file", scenarios.absolutePath,
            "--gradle-user-home", new File(projectDir, 'gradle-user-home').absolutePath,
            "buildTarget"
        ])

        then:
        // The transform cache is cleaned before every build, so the transform has to re-run
        // in every warm-up and measured build (the probe build only runs `help`). This holds
        // for any cache layout, so the assertion does not encode where the cache lives.
        logFile.find("Transforming guava-21.0.jar to").size() == totalRunCount
    }

    def "clears build cache when asked"() {
        given:
        buildFile << """
            apply plugin: "java"

            def cacheFiles(File gradleHome) {
                file("\${gradleHome}/caches/build-cache-1").listFiles().findAll { it.name.length() == 32 }
            }

            task checkNoCacheBefore {
                doFirst {
                    def files = cacheFiles(gradle.gradleUserHomeDir)
                    assert (files == null || files.empty)
                }
            }
            compileJava.mustRunAfter checkNoCacheBefore

            task checkHasCacheAfter {
                mustRunAfter compileJava
                doFirst {
                    assert !cacheFiles(gradle.gradleUserHomeDir).empty
                }
            }
        """

        file("src/main/java").mkdirs()
        file("src/main/java/Main.java") << """
            public class Main {
                public static void main(String... args) {
                    System.out.println("Hello, World!");
                }
            }
        """

        def scenarios = file("performance.scenario")
        scenarios.text = """
            buildTarget {
                // Warm daemons don't allow cleaning caches
                daemon = cold
                clear-build-cache-before = BUILD
                gradle-args = ["--build-cache"]
                tasks = ["checkNoCacheBefore", "clean", "compileJava", "checkHasCacheAfter"]
            }
        """

        when:
        run([
            "--gradle-version", gradleVersion,
            "--benchmark",
            "--scenario-file", scenarios.absolutePath,
            "--gradle-user-home", new File(projectDir, 'gradle-user-home').absolutePath,
            "buildTarget"
        ])

        then:
        noExceptionThrown()
    }

    def "clears jars cache when asked"() {
        given:
        buildFile << """
            apply plugin: "java"

            def jarsCacheDirs(File gradleHome) {
                new File(gradleHome, "caches").listFiles().findAll { it.directory && it.name.startsWith("jars-") }
            }

            // The build itself populates the jars cache (compiled scripts) before any task runs,
            // so we can't check that it's empty. Instead, every build checks that the canary
            // planted by the previous build is gone, and plants a new one.
            task checkJarsCacheCleared {
                doFirst {
                    def dirs = jarsCacheDirs(gradle.gradleUserHomeDir)
                    assert !dirs.empty
                    dirs.each { assert !new File(it, "canary").exists() }
                    dirs.each { new File(it, "canary").text = "planted" }
                }
            }
        """

        file("src/main/java").mkdirs()
        file("src/main/java/Main.java") << """
            public class Main {
                public static void main(String... args) {
                    System.out.println("Hello, World!");
                }
            }
        """

        def scenarios = file("performance.scenario")
        scenarios.text = """
            buildTarget {
                // Warm daemons don't allow cleaning caches
                daemon = cold
                clear-jars-cache-before = BUILD
                tasks = ["checkJarsCacheCleared", "clean", "compileJava"]
            }
        """

        when:
        run([
            "--gradle-version", gradleVersion,
            "--benchmark",
            "--scenario-file", scenarios.absolutePath,
            "--gradle-user-home", new File(projectDir, 'gradle-user-home').absolutePath,
            "buildTarget"
        ])

        then:
        noExceptionThrown()
    }

    def "clears caches only after the stopped daemon has exited"() {
        given:
        warmups = 2
        iterations = 2
        buildFile << """
            apply plugin: "java"

            def jarsCacheDir = new File(gradle.gradleUserHomeDir, "caches/jars-9")

            // Every build checks that the marker written by the previous daemon during its shutdown is gone,
            // and makes its own daemon write a marker while it shuts down.
            // If the profiler clears the cache before the stopped daemon has exited, the marker survives.
            task checkCacheClearedAfterDaemonExit {
                doFirst {
                    assert !new File(jarsCacheDir, "late-marker").exists()
                    def dir = jarsCacheDir
                    Runtime.runtime.addShutdownHook(new Thread({
                        Thread.sleep(2000)
                        dir.mkdirs()
                        new File(dir, "late-marker").text = "written during daemon shutdown"
                    }))
                }
            }
        """

        def scenarios = file("performance.scenario")
        scenarios.text = """
            buildTarget {
                daemon = cold
                clear-jars-cache-before = BUILD
                tasks = ["checkCacheClearedAfterDaemonExit"]
            }
        """

        when:
        run([
            "--gradle-version", gradleVersion,
            "--benchmark",
            "--scenario-file", scenarios.absolutePath,
            "--gradle-user-home", new File(projectDir, 'gradle-user-home').absolutePath,
            "buildTarget"
        ])

        then:
        noExceptionThrown()
    }
}
