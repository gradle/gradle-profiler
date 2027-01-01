package org.gradle.profiler.gradle

import spock.lang.Specification
import spock.lang.Unroll

class CliGradleClientTest extends Specification {

    @Unroll
    def "keeps default GRADLE_OPTS unchanged when inherited GRADLE_OPTS is #description"() {
        expect:
        CliGradleClient.buildGradleOpts(inherited, clientArgs, jvmArgs) == expected

        where:
        description | inherited | clientArgs                                       | jvmArgs                  | expected
        "null"      | null      | []                                               | ["-Xmx512m"]             | '"-XX:+HeapDumpOnOutOfMemoryError" "-Dorg.gradle.jvmargs=\'-Xmx512m\'"'
        "empty"     | ""        | []                                               | ["-Xmx512m"]             | '"-XX:+HeapDumpOnOutOfMemoryError" "-Dorg.gradle.jvmargs=\'-Xmx512m\'"'
        "blank"     | "   \t "  | []                                               | []                       | '"-XX:+HeapDumpOnOutOfMemoryError"'
        "null+args" | null      | ["-XX:+HeapDumpOnOutOfMemoryError", "-Xmx256m"]  | ["-Xmx1g", "-Xms512m"]   | '"-XX:+HeapDumpOnOutOfMemoryError" "-Xmx256m" "-Dorg.gradle.jvmargs=\'-Xmx1g\' \'-Xms512m\'"'
    }

    def "preserves inherited GRADLE_OPTS before explicit client JVM args and daemon jvm-args"() {
        expect:
        CliGradleClient.buildGradleOpts("  -Xmx640m  ", ["-Dclient=1"], ["-Xmx2g"]) ==
            '"-XX:+HeapDumpOnOutOfMemoryError" -Xmx640m "-Dclient=1" "-Dorg.gradle.jvmargs=\'-Xmx2g\'"'
    }

    def "preserves quoted arguments in inherited GRADLE_OPTS verbatim"() {
        expect:
        CliGradleClient.buildGradleOpts('-Xmx640m -Dmy.prop="hello world"', [], ["-Xmx1g"]) ==
            '"-XX:+HeapDumpOnOutOfMemoryError" -Xmx640m -Dmy.prop="hello world" "-Dorg.gradle.jvmargs=\'-Xmx1g\'"'
    }

    def "places scenario org.gradle.jvmargs after inherited GRADLE_OPTS so scenario jvm-args still take precedence"() {
        when:
        def result = CliGradleClient.buildGradleOpts("-Dorg.gradle.jvmargs=-Xmx128m -Xmx640m", [], ["-Xmx2g"])

        then:
        result == '"-XX:+HeapDumpOnOutOfMemoryError" -Dorg.gradle.jvmargs=-Xmx128m -Xmx640m "-Dorg.gradle.jvmargs=\'-Xmx2g\'"'
        result.lastIndexOf("-Dorg.gradle.jvmargs='-Xmx2g'") > result.indexOf("-Dorg.gradle.jvmargs=-Xmx128m")
    }

    def "preserves inherited GRADLE_OPTS when scenario jvm-args are empty"() {
        expect:
        CliGradleClient.buildGradleOpts("-Xmx640m", [], []) ==
            '"-XX:+HeapDumpOnOutOfMemoryError" -Xmx640m'
    }
}
