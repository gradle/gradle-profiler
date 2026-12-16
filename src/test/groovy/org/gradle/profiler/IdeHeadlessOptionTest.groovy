package org.gradle.profiler

import org.gradle.profiler.ide.IdeType
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import spock.lang.Specification

class IdeHeadlessOptionTest extends Specification {

    @Rule
    TemporaryFolder tmpDir = new TemporaryFolder()

    def "--ide-headless sets the mode of both IDEs"() {
        when:
        def settings = parse(*args, "assemble")

        then:
        settings.getIdeConfiguration(IdeType.INTELLIJ_IDEA).headlessRequested == expected
        settings.getIdeConfiguration(IdeType.ANDROID_STUDIO).headlessRequested == expected
        settings.targets == ["assemble"]

        where:
        args                        | expected
        []                          | true
        ["--ide-headless", "true"]  | true
        ["--ide-headless", "TRUE"]  | true
        ["--ide-headless=true"]     | true
        ["--ide-headless", "false"] | false
        ["--ide-headless=false"]    | false
    }

    def "--ide-headless rejects a value other than true or false"() {
        when:
        parse(*args)

        then:
        thrown(CommandLineParser.SettingsNotAvailableException)

        where:
        args << [
            ["--ide-headless=yes", "assemble"],
            ["--ide-headless", "my-scenario"],
            ["assemble", "--ide-headless"],
        ]
    }

    private InvocationSettings parse(String... args) {
        new CommandLineParser().parseSettings([
            "--project-dir", tmpDir.newFolder().absolutePath,
            "--output-dir", tmpDir.newFolder().absolutePath,
            "--benchmark",
            *args
        ] as String[])
    }
}
