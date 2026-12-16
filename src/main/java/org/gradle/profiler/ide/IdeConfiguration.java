package org.gradle.profiler.ide;

import javax.annotation.Nullable;
import java.io.File;
import java.util.Optional;

/**
 * User-facing configuration for an IDE installation: where it is installed, which sandbox to use,
 * and whether to run it headless.
 */
public final class IdeConfiguration {

    /**
     * System property on the Gradle Profiler JVM that sets the mode when no explicit value is
     * given.
     */
    public static final String HEADLESS_PROPERTY = "ide.tests.headless";

    private final File installDir;
    private final File sandboxDir;
    private final boolean headlessRequested;
    @Nullable
    private final String windowRequestSource;

    public IdeConfiguration(File installDir, @Nullable File sandboxDir) {
        this(installDir, sandboxDir, null);
    }

    /**
     * @param headless whether to run the IDE headless, or {@code null} to use
     *     {@link #HEADLESS_PROPERTY}, and headless when that is not set either
     */
    public IdeConfiguration(File installDir, @Nullable File sandboxDir, @Nullable Boolean headless) {
        this(installDir, sandboxDir, headless, System.getProperty(HEADLESS_PROPERTY));
    }

    IdeConfiguration(File installDir, @Nullable File sandboxDir, @Nullable Boolean headless, @Nullable String headlessProperty) {
        this.installDir = installDir;
        this.sandboxDir = sandboxDir;
        if (headless != null) {
            this.headlessRequested = headless;
            this.windowRequestSource = headless ? null : "--ide-headless false, or headless=false in IdeConfiguration";
        } else if (headlessProperty != null) {
            this.headlessRequested = Boolean.parseBoolean(headlessProperty);
            this.windowRequestSource = headlessRequested ? null : "-D" + HEADLESS_PROPERTY + "=" + headlessProperty;
        } else {
            this.headlessRequested = true;
            this.windowRequestSource = null;
        }
    }

    public File getInstallDir() {
        return installDir;
    }

    public Optional<File> getSandboxDir() {
        return Optional.ofNullable(sandboxDir);
    }

    /**
     * Whether a headless IDE is requested: the explicit value, then the property, then
     * {@code true}.
     */
    public boolean isHeadlessRequested() {
        return headlessRequested;
    }

    /**
     * Whether the IDE runs headless: as requested, and always when the Gradle Profiler JVM is
     * headless.
     */
    public boolean isHeadless(boolean profilerJvmHeadless) {
        return profilerJvmHeadless || headlessRequested;
    }

    /**
     * The warning for a window request that is ignored because the Gradle Profiler JVM is headless,
     * or {@code null}.
     */
    @Nullable
    public String windowRequestIgnoredWarning(IdeType ideType, boolean profilerJvmHeadless) {
        if (!profilerJvmHeadless || headlessRequested) {
            return null;
        }
        return "WARNING: " + ideType.getDisplayName() + " will run headless. The Gradle Profiler JVM cannot show windows, "
            + "because no display is available or java.awt.headless=true is set. "
            + "The request for a window (" + windowRequestSource + ") is ignored.";
    }
}
