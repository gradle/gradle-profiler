package org.gradle.profiler.jfr;

import org.gradle.profiler.CommandExec;
import org.gradle.profiler.InstrumentingProfiler;
import org.gradle.profiler.flamegraph.*;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;

public class JFRControl implements InstrumentingProfiler.SnapshotCapturingProfilerController {

    private final JcmdRunner jcmd;
    private final JFRArgs jfrArgs;
    private final File jfrFile;
    private final boolean generateFlameGraphs;
    private final JfrToStacksConverter stacksConverter = new JfrToStacksConverter(new LinkedHashMap<DetailLevel, FlameGraphSanitizer>() {{
        put(DetailLevel.RAW, FlameGraphSanitizer.raw());
        put(DetailLevel.SIMPLIFIED, FlameGraphSanitizer.simplified());
    }});

    private final FlameGraphGenerator flameGraphGenerator = new FlameGraphGenerator();
    private int counter;

    public JFRControl(JFRArgs args, File jfrFile, boolean generateFlameGraphs) {
        this.jcmd = new JcmdRunner();
        this.jfrArgs = args;
        this.jfrFile = jfrFile;
        this.generateFlameGraphs = generateFlameGraphs;
    }

    @Override
    public void startRecording(String pid) throws IOException, InterruptedException {
        jcmd.run(pid, "JFR.start", "name=profile", "settings=" + jfrArgs.getJfrSettings());
    }

    @Override
    public void stopRecording(String pid) {
        File outputFile = jfrFile.isDirectory()
            ? new File(jfrFile, "jfr-" + (counter++) + ".jfr")
            : jfrFile;
        jcmd.run(pid, "JFR.stop", "name=profile", "filename=" + outputFile.getAbsolutePath());
    }

    @Override
    public void stopSession() {
        if (generateFlameGraphs) {
            generateFlameGraphs();
        }
        System.out.println("Wrote profiling data to " + jfrFile.getPath());
    }

    private void generateFlameGraphs() {
        String jfrFileName = jfrFile.getName();
        String outputBaseName = jfrFileName.substring(0, jfrFileName.length() - 4);
        List<Stacks> stackFiles = stacksConverter.generateStacks(jfrFile, outputBaseName);
        if (stackFiles.isEmpty()) {
            throw new RuntimeException("No stacks have been captured by JFR. The profiled builds may have been too short to collect any samples.");
        }
        flameGraphGenerator.generateGraphs(jfrFile.getParentFile(), stackFiles);
    }

    public String getName() {
        return "jfr";
    }

    private void run(String... commandLine) {
        new CommandExec().run(commandLine);
    }
}
