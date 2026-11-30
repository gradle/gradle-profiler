package org.gradle.profiler

import org.gradle.profiler.fixtures.compatibility.gradle.AbstractGradleCrossVersionTest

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
        // once per build: probe + warm-up + measured iteration. This holds for any cache
        // layout, so the assertion does not encode knowledge about where the cache lives.
        logFile.find("Transforming guava-21\\.0\\.jar to").size() == totalProbeAndRunCount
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

            def jarsCacheEntries(File gradleHome) {
                def cachesDir = new File(gradleHome, "caches")
                def entries = []
                if (cachesDir.isDirectory()) {
                    cachesDir.eachFileRecurse { entry ->
                        def relativePath = cachesDir.toPath().relativize(entry.toPath())
                        if (entry.isFile() && relativePath.nameCount > 1
                            && relativePath.any { it.toString().startsWith("jars-") }
                            && !entry.name.endsWith(".lock")) {
                            entries << entry
                        }
                    }
                }
                return entries
            }

            task checkNoJarsCacheBefore {
                doFirst {
                    assert jarsCacheEntries(gradle.gradleUserHomeDir).empty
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
                tasks = ["checkNoJarsCacheBefore", "clean", "compileJava"]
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
