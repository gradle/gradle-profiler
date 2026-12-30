package org.gradle.profiler.ide

import spock.lang.Specification

class IdeConfigurationTest extends Specification {

    def "takes the explicit value, then the system property, then headless"() {
        expect:
        configuration(headless, property).headlessRequested == expected

        where:
        headless | property | expected
        null     | null     | true
        null     | "true"   | true
        null     | "TRUE"   | true
        null     | "false"  | false
        null     | ""       | false
        null     | "yes"    | false
        true     | null     | true
        true     | "false"  | true
        false    | null     | false
        false    | "true"   | false
    }

    def "reads the system property when created"() {
        given:
        System.setProperty(IdeConfiguration.HEADLESS_PROPERTY, "false")

        when:
        def configuration = new IdeConfiguration(new File("ide"), null)
        System.clearProperty(IdeConfiguration.HEADLESS_PROPERTY)

        then:
        !configuration.headlessRequested

        cleanup:
        System.clearProperty(IdeConfiguration.HEADLESS_PROPERTY)
    }

    def "runs headless when the profiler JVM is headless, whatever the request"() {
        expect:
        configuration(headless, null).isHeadless(profilerJvmHeadless) == expected

        where:
        headless | profilerJvmHeadless | expected
        true     | false               | true
        false    | false               | false
        true     | true                | true
        false    | true                | true
    }

    def "warns when a window request is ignored, naming the input that requested it"() {
        expect:
        configuration(headless, property).windowRequestIgnoredWarning(IdeType.INTELLIJ_IDEA, true) ==
            "WARNING: IntelliJ IDEA will run headless. The Gradle Profiler JVM cannot show windows, " +
            "because no display is available or java.awt.headless=true is set. " +
            "The request for a window ($source) is ignored."

        where:
        headless | property | source
        false    | null     | "--ide-headless false, or headless=false in IdeConfiguration"
        null     | "false"  | "-Dide.tests.headless=false"
        null     | ""       | "-Dide.tests.headless="
    }

    def "does not warn when the request is fulfilled"() {
        expect:
        configuration(headless, null).windowRequestIgnoredWarning(IdeType.INTELLIJ_IDEA, profilerJvmHeadless) == null

        where:
        headless | profilerJvmHeadless
        false    | false
        true     | true
        true     | false
        null     | true
    }

    private static IdeConfiguration configuration(Boolean headless, String headlessProperty) {
        new IdeConfiguration(new File("ide"), null, headless, headlessProperty)
    }
}
