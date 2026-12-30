package org.gradle.profiler;

import joptsimple.AbstractOptionSpec;
import joptsimple.ArgumentAcceptingOptionSpec;
import joptsimple.OptionException;
import joptsimple.OptionParser;
import joptsimple.OptionSet;
import joptsimple.OptionSpecBuilder;
import joptsimple.ValueConversionException;
import joptsimple.ValueConverter;
import org.gradle.profiler.buildops.BuildOperationMeasurement;
import org.gradle.profiler.buildops.BuildOperationMeasurementKind;
import org.gradle.profiler.gradle.GradleBuildInvoker;
import org.gradle.profiler.report.Format;
import org.gradle.profiler.ide.IdeConfiguration;

import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

class CommandLineParser {

    public static class SettingsNotAvailableException extends RuntimeException {
    }

    private static final class BuildOperationMeasurementValueConverter implements ValueConverter<BuildOperationMeasurement> {
        @Override
        public BuildOperationMeasurement convert(String value) {
            String[] parts = value.split(":", 2);
            String buildOperationType = parts[0];
            BuildOperationMeasurementKind measurementKind = BuildOperationMeasurementKind.DEFAULT;
            if (parts.length > 1) {
                measurementKind = BuildOperationMeasurementKind.fromString(parts[1]);
            }
            return new BuildOperationMeasurement(buildOperationType, measurementKind);
        }

        @Override
        public Class<BuildOperationMeasurement> valueType() {
            return BuildOperationMeasurement.class;
        }

        @Override
        public String valuePattern() {
            return "operation[:metric]";
        }
    }

    /**
     * Accepts only {@code true} or {@code false}, unlike {@link Boolean#valueOf(String)}.
     */
    private static final class StrictBooleanValueConverter implements ValueConverter<Boolean> {
        @Override
        public Boolean convert(String value) {
            if ("true".equalsIgnoreCase(value)) {
                return true;
            }
            if ("false".equalsIgnoreCase(value)) {
                return false;
            }
            throw new ValueConversionException("Expected true or false, but was '" + value + "'");
        }

        @Override
        public Class<Boolean> valueType() {
            return Boolean.class;
        }

        @Override
        public String valuePattern() {
            return "true|false";
        }
    }

    /**
     * Returns null on parse failure.
     */
    @Nullable
    public InvocationSettings parseSettings(String[] args) throws IOException, SettingsNotAvailableException {
        OptionParser parser = new OptionParser();
        AbstractOptionSpec<Void> helpOption = parser.acceptsAll(Arrays.asList("h", "help"), "Show this usage information")
            .forHelp();
        AbstractOptionSpec<Void> versionOption = parser.acceptsAll(Arrays.asList("v", "version"), "Display version information");
        parser.nonOptions("The scenarios or task names to run");
        ArgumentAcceptingOptionSpec<File> projectOption = parser.accepts("project-dir", "The directory containing the build to run (default: working directory)")
            .withRequiredArg().ofType(File.class);
        ArgumentAcceptingOptionSpec<String> gradleVersionOption = parser.accepts("gradle-version", "Gradle version, distribution or installation to use to run build")
            .withRequiredArg();
        ArgumentAcceptingOptionSpec<File> gradleUserHomeOption = parser.accepts("gradle-user-home", "The Gradle user home to use")
            .withRequiredArg()
            .ofType(File.class)
            .defaultsTo(new File("gradle-user-home"));
        ArgumentAcceptingOptionSpec<File> ideaInstallDirOption = parser.accepts("idea-install-dir", "The IntelliJ IDEA installation to use").withRequiredArg().ofType(File.class);
        ArgumentAcceptingOptionSpec<File> ideaSandboxDirOption = parser.accepts("idea-sandbox-dir", "The IntelliJ IDEA sandbox dir to use").withRequiredArg().ofType(File.class);
        OptionSpecBuilder disableIdeaSandbox = parser.accepts("no-idea-sandbox", "Marks that IntelliJ IDEA should not use a sandbox");
        ArgumentAcceptingOptionSpec<File> studioInstallDirOption = parser.accepts("studio-install-dir", "The Android Studio installation to use").withRequiredArg().ofType(File.class);
        ArgumentAcceptingOptionSpec<File> studioSandboxDirOption = parser.accepts("studio-sandbox-dir", "The Android Studio sandbox dir to use").withRequiredArg().ofType(File.class);
        OptionSpecBuilder disableStudioSandbox = parser.accepts("no-studio-sandbox", "Marks that Android Studio should not use a sandbox");
        ArgumentAcceptingOptionSpec<Boolean> ideHeadlessOption = parser.accepts("ide-headless", "Whether to run the IDE headless during IDE sync. Default is true, unless a system property changes it, see the README.")
            .withRequiredArg()
            .withValuesConvertedBy(new StrictBooleanValueConverter());
        ArgumentAcceptingOptionSpec<File> scenarioFileOption = parser.accepts("scenario-file", "Scenario definition file to use").withRequiredArg().ofType(File.class);
        ArgumentAcceptingOptionSpec<String> sysPropOption = parser.accepts("D", "Defines a system property").withRequiredArg();
        ArgumentAcceptingOptionSpec<File> outputDirOption = parser.accepts("output-dir", "Directory to write results to (default: new directory with 'profile-out' prefix)")
            .withRequiredArg()
            .ofType(File.class);
        ArgumentAcceptingOptionSpec<Integer> warmupsOption = parser.accepts("warmups", "Number of warm-up build to run for each scenario").withRequiredArg().ofType(Integer.class);
        ArgumentAcceptingOptionSpec<Integer> iterationsOption = parser.accepts("iterations", "Number of builds to run for each scenario").withRequiredArg().ofType(Integer.class);
        ArgumentAcceptingOptionSpec<String> profilerOption = parser.accepts("profile",
                "Collect profiling information using profiler (" + String.join(", ", ProfilerFactory.getAvailableProfilers()) + ")")
            .withRequiredArg()
            .defaultsTo("jfr");
        ProfilerFactory.configureParser(parser);
        OptionSpecBuilder noDifferentialFlamegraphOption = parser.accepts("no-diffs", "Do not generate differential flame graphs");
        OptionSpecBuilder benchmarkOption = parser.accepts("benchmark", "Collect benchmark metrics");
        OptionSpecBuilder singleShotOption = parser.accepts("single-shot", "Run a single measured build with zero warm-ups (implies --cold-daemon, can be combined with --no-daemon)");
        ArgumentAcceptingOptionSpec<BuildOperationMeasurement> measuredBuildOps = parser.accepts(
            "measure-build-op",
            "Build operation type to measure by a given metric" +
                " (default: " + BuildOperationMeasurementKind.DEFAULT.toValueString() + ";" +
                " options: " + String.join(", ", BuildOperationMeasurementKind.getValidValues()) +
                ")"
        ).withRequiredArg().withValuesConvertedBy(new BuildOperationMeasurementValueConverter());
        OptionSpecBuilder noDaemonOption = parser.accepts("no-daemon", "Do not use the Gradle daemon");
        OptionSpecBuilder coldDaemonOption = parser.accepts("cold-daemon", "Use a cold Gradle daemon");
        OptionSpecBuilder cliOption = parser.accepts("cli", "Uses the command-line client to connect to the daemon");
        OptionSpecBuilder measureGarbageCollectionOption = parser.accepts("measure-gc", "Measure the GC time during each invocation");
        OptionSpecBuilder measureLocalBuildCacheOption = parser.accepts("measure-local-build-cache", "Measure the size of the local build cache");
        OptionSpecBuilder measureConfigTimeOption = parser.accepts("measure-config-time", "Include a breakdown of configuration time in benchmark results");
        OptionSpecBuilder buildOpsTraceOption = parser.accepts("build-ops-trace", "Enable Gradle build operations trace");
        OptionSpecBuilder dryRunOption = parser.accepts("dry-run", "Verify configuration");
        OptionSpecBuilder dumpScenariosOption = parser.accepts("dump-scenarios", "Dump resolved config for scenario(s) without running");
        OptionSpecBuilder bazelOption = parser.accepts("bazel", "Benchmark scenarios using Bazel");
        OptionSpecBuilder buckOption = parser.accepts("buck", "Benchmark scenarios using buck");
        OptionSpecBuilder mavenOption = parser.accepts("maven", "Benchmark scenarios using Maven");
        ArgumentAcceptingOptionSpec<String> csvFormatOption = parser.accepts("csv-format",
                "The CSV format produced (" + Stream.of(Format.values()).map(Format::toString).collect(Collectors.joining(", ")) + ")")
            .withRequiredArg()
            .defaultsTo("wide");
        ArgumentAcceptingOptionSpec<String> benchmarkTitleOption = parser.accepts("title", "Title to show on benchmark report")
            .withOptionalArg()
            .ofType(String.class);
        ArgumentAcceptingOptionSpec<String> groupOption = parser.accepts("group", "Run scenarios from a group")
            .withRequiredArg()
            .ofType(String.class);

        OptionSet parsedOptions;
        try {
            parsedOptions = parser.parse(args);
        } catch (OptionException e) {
            return fail(parser, e.getMessage());
        }

        Boolean ideHeadless;
        try {
            ideHeadless = parsedOptions.valueOf(ideHeadlessOption);
        } catch (OptionException e) {
            return fail(parser, e.getMessage());
        }

        if (parsedOptions.has(helpOption)) {
            showHelp(parser);
            return null;
        }

        if (parsedOptions.has(versionOption)) {
            showVersion();
            return null;
        }

        File projectDir = toAbsoluteFileOrElse(parsedOptions.valueOf(projectOption), () -> new File("."));
        boolean hasProfiler = parsedOptions.has(profilerOption);
        ProfilerFactory profilerFactory = ProfilerFactory.NONE;
        if (hasProfiler) {
            List<String> profilersList = parsedOptions.valuesOf(profilerOption);
            profilerFactory = ProfilerFactory.of(profilersList);
        }
        Profiler profiler = profilerFactory.createFromOptions(parsedOptions);
        boolean generateDiffs = !parsedOptions.has(noDifferentialFlamegraphOption) && hasProfiler && profiler.isCreatesStacksFiles();
        boolean singleShot = parsedOptions.has(singleShotOption);
        boolean benchmark = parsedOptions.has(benchmarkOption);
        boolean dumpScenarios = parsedOptions.has(dumpScenariosOption);
        if (!benchmark && !hasProfiler && !dumpScenarios) {
            return fail(parser, "Neither --profile or --benchmark specified.");
        }

        if (singleShot) {
            if (parsedOptions.has(warmupsOption)) {
                return fail(parser, "Cannot use both --single-shot and --warmups.");
            }
            if (parsedOptions.has(iterationsOption)) {
                return fail(parser, "Cannot use both --single-shot and --iterations.");
            }
        }

        File outputDir = toAbsoluteFileOrElse(parsedOptions.valueOf(outputDirOption), this::findOutputDir);
        File gradleUserHome = toAbsoluteFileOrNull(parsedOptions.valueOf(gradleUserHomeOption));
        Integer warmups = singleShot ? 0 : parsedOptions.valueOf(warmupsOption);
        Integer iterations = singleShot ? 1 : parsedOptions.valueOf(iterationsOption);
        boolean measureGarbageCollection = parsedOptions.has(measureGarbageCollectionOption);
        boolean measureLocalBuildCache = parsedOptions.has(measureLocalBuildCacheOption);
        boolean measureConfig = parsedOptions.has(measureConfigTimeOption);
        boolean buildOperationsTrace = parsedOptions.has(buildOpsTraceOption);

        List<BuildOperationMeasurement> buildOperationMeasurements = parsedOptions.valuesOf(measuredBuildOps);

        List<String> targetNames = parsedOptions.nonOptionArguments().stream().map(Object::toString).collect(Collectors.toList());
        List<String> gradleVersions = parsedOptions.valuesOf(gradleVersionOption);
        File scenarioFile = toAbsoluteFileOrNull(parsedOptions.valueOf(scenarioFileOption));
        IdeConfiguration ideaConfiguration = parseIdeConfiguration(
            parsedOptions,
            ideaInstallDirOption,
            ideaSandboxDirOption,
            disableIdeaSandbox,
            ideHeadless,
            outputDir,
            "idea-sandbox"
        );
        IdeConfiguration studioConfiguration = parseIdeConfiguration(
            parsedOptions,
            studioInstallDirOption,
            studioSandboxDirOption,
            disableStudioSandbox,
            ideHeadless,
            outputDir,
            "studio-sandbox"
        );

        // TODO - should validate the various combinations of invocation options
        GradleBuildInvoker gradleInvoker = GradleBuildInvoker.ToolingApi;
        if (parsedOptions.has(cliOption)) {
            gradleInvoker = GradleBuildInvoker.Cli;
        }
        if (parsedOptions.has(coldDaemonOption) || singleShot) {
            gradleInvoker = gradleInvoker.withColdDaemon();
        }
        if (parsedOptions.has(noDaemonOption)) {
            gradleInvoker = GradleBuildInvoker.CliNoDaemon;
        }
        BuildInvoker invoker = gradleInvoker;
        if (parsedOptions.has(bazelOption)) {
            invoker = BuildInvoker.Bazel;
        }
        if (parsedOptions.has(buckOption)) {
            invoker = BuildInvoker.Buck;
        }
        if (parsedOptions.has(mavenOption)) {
            invoker = BuildInvoker.Maven;
        }

        boolean dryRun = parsedOptions.has(dryRunOption);
        Map<String, String> sysProperties = new LinkedHashMap<>();
        for (String value : parsedOptions.valuesOf(sysPropOption)) {
            int sep = value.indexOf("=");
            if (sep < 0) {
                sysProperties.put(value, "true");
            } else {
                sysProperties.put(value.substring(0, sep), value.substring(sep + 1));
            }
        }
        Format csvFormat = Format.parse(parsedOptions.valueOf(csvFormatOption));
        String benchmarkTitle = parsedOptions.valueOf(benchmarkTitleOption);
        String scenarioGroup = parsedOptions.valueOf(groupOption);

        return new InvocationSettings.InvocationSettingsBuilder()
            .setProjectDir(projectDir)
            .setProfiler(profiler)
            .setGenerateDiffs(generateDiffs)
            .setBenchmark(benchmark)
            .setSingleShot(singleShot)
            .setOutputDir(outputDir)
            .setInvoker(invoker)
            .setDryRun(dryRun)
            .setDumpScenarios(dumpScenarios)
            .setScenarioFile(scenarioFile)
            .setVersions(gradleVersions)
            .setTargets(targetNames)
            .setSysProperties(sysProperties)
            .setGradleUserHome(gradleUserHome)
            .setIdeaConfiguration(ideaConfiguration)
            .setStudioConfiguration(studioConfiguration)
            .setWarmupCount(warmups)
            .setIterations(iterations)
            .setMeasureGarbageCollection(measureGarbageCollection)
            .setMeasureLocalBuildCache(measureLocalBuildCache)
            .setMeasureConfigTime(measureConfig)
            .setBuildOperationMeasurements(buildOperationMeasurements)
            .setBuildOperationsTrace(buildOperationsTrace)
            .setCsvFormat(csvFormat)
            .setBenchmarkTitle(benchmarkTitle)
            .setScenarioGroup(scenarioGroup)
            .build();
    }

    private File findOutputDir() {
        File outputDir = new File("profile-out");
        if (!outputDir.exists()) {
            return outputDir;
        }
        for (int i = 2; ; i++) {
            outputDir = new File("profile-out-" + i);
            if (!outputDir.exists()) {
                return outputDir;
            }
        }
    }

    private InvocationSettings fail(OptionParser parser, String message) throws IOException {
        System.out.println(message);
        System.out.println();
        showHelp(parser);
        throw new SettingsNotAvailableException();
    }

    private void showHelp(OptionParser parser) throws IOException {
        parser.printHelpOn(System.out);
    }

    private void showVersion() {
        System.out.printf("Gradle Profiler version %s%n", CommandLineParser.class.getPackage().getImplementationVersion());
    }

    private IdeConfiguration parseIdeConfiguration(
        OptionSet parsedOptions,
        ArgumentAcceptingOptionSpec<File> installDirOption,
        ArgumentAcceptingOptionSpec<File> sandboxDirOption,
        OptionSpecBuilder disableSandboxOption,
        @Nullable Boolean headless,
        File outputDir,
        String defaultSandboxDirName
    ) {
        File installDir = toAbsoluteFileOrNull(parsedOptions.valueOf(installDirOption));
        File sandboxDir = toAbsoluteFileOrNull(parsedOptions.valueOf(sandboxDirOption));
        if (parsedOptions.has(disableSandboxOption)) {
            sandboxDir = null;
        } else if (sandboxDir == null && installDir != null) {
            sandboxDir = new File(outputDir, defaultSandboxDirName);
        }
        return new IdeConfiguration(installDir, sandboxDir, headless);
    }

    private File toAbsoluteFileOrNull(@Nullable File file) {
        return file == null ? null : file.getAbsoluteFile();
    }

    private File toAbsoluteFileOrElse(@Nullable File file, Supplier<File> orElse) {
        file = file != null ? file : orElse.get();
        return file == null ? null : file.getAbsoluteFile();
    }
}
