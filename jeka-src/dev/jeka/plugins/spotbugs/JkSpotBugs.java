package dev.jeka.plugins.spotbugs;

import dev.jeka.core.api.depmanagement.JkDepSuggest;
import dev.jeka.core.api.depmanagement.JkRepo;
import dev.jeka.core.api.depmanagement.resolution.JkDependencyResolver;
import dev.jeka.core.api.depmanagement.resolution.JkResolveResult;
import dev.jeka.core.api.file.JkPathSequence;
import dev.jeka.core.api.java.JkJavaProcess;
import dev.jeka.core.api.project.JkProject;
import dev.jeka.core.api.system.JkLog;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Provides a fluent API to run SpotBugs static analysis on compiled Java bytecode.
 * <p>
 * SpotBugs is the actively maintained successor to FindBugs.
 * See <a href="https://spotbugs.readthedocs.io/">SpotBugs documentation</a>.
 */
public final class JkSpotBugs {

    /** Default SpotBugs version used when none is specified. */
    public static final String DEFAULT_VERSION = "4.10.5";

    /** Relative path (from the project output dir) of the SpotBugs report directory. */
    public static final String REPORT_RELATIVE_PATH = "spotbugs-report";

    private static final String SPOTBUGS_MAIN = "edu.umd.cs.findbugs.FindBugs2";

    private final JkDependencyResolver dependencyResolver;

    // Flags of the exit code, with '-exitcode'. The other one, 2, tells that classes of the libraries are missing.
    private static final int BUGS_FOUND = 1;

    private static final int ERROR = 4;

    private final String version;

    private String effort = "default";

    private String reportLevel = "medium";

    private boolean htmlReport = true;

    private boolean xmlReport = true;

    private boolean failOnViolation = true;

    private List<Path> auxClasspath = List.of();

    private Path excludeFilterFile;

    private JkSpotBugs(JkDependencyResolver dependencyResolver, String version) {
        this.dependencyResolver = dependencyResolver;
        this.version = version;
    }

    /**
     * Creates a {@link JkSpotBugs} instance using the specified dependency resolver and SpotBugs version.
     */
    public static JkSpotBugs of(JkDependencyResolver dependencyResolver,
                                @JkDepSuggest(versionOnly = true, hint = "com.github.spotbugs:spotbugs")
                                String version) {
        return new JkSpotBugs(dependencyResolver, version);
    }

    /**
     * Creates a {@link JkSpotBugs} instance using Maven Central and the specified version.
     */
    public static JkSpotBugs of(
            @JkDepSuggest(versionOnly = true, hint = "com.github.spotbugs:spotbugs") String version) {
        return of(JkDependencyResolver.of(JkRepo.ofMavenCentral().toSet()), version);
    }

    /**
     * Creates a {@link JkSpotBugs} instance using Maven Central and the default version.
     *
     * @see #DEFAULT_VERSION
     */
    public static JkSpotBugs of() {
        return of(DEFAULT_VERSION);
    }

    /**
     * Sets the analysis effort level: {@code min}, {@code default}, or {@code max}.
     * Higher effort produces more accurate results but takes more time.
     */
    public JkSpotBugs setEffort(String effort) {
        this.effort = effort;
        return this;
    }

    /**
     * Sets the minimum bug priority to report: {@code low}, {@code medium}, or {@code high}.
     * {@code low} reports all bugs; {@code high} reports only the most severe ones.
     */
    public JkSpotBugs setReportLevel(String reportLevel) {
        this.reportLevel = reportLevel;
        return this;
    }

    /**
     * If {@code true}, generates an HTML report at {@code <reportDir>/spotbugs.html}.
     */
    public JkSpotBugs setHtmlReport(boolean htmlReport) {
        this.htmlReport = htmlReport;
        return this;
    }

    /**
     * If {@code true}, generates an XML report at {@code <reportDir>/spotbugs.xml}.
     */
    public JkSpotBugs setXmlReport(boolean xmlReport) {
        this.xmlReport = xmlReport;
        return this;
    }

    /**
     * If {@code true} (the default), the build fails when SpotBugs finds bugs or can't complete its analysis.
     * If {@code false}, they are only logged.
     */
    public JkSpotBugs setFailOnViolation(boolean failOnViolation) {
        this.failOnViolation = failOnViolation;
        return this;
    }

    /**
     * Sets the libraries used by the analyzed classes. They are not analyzed, but make the analysis more accurate.
     */
    public JkSpotBugs setAuxClasspath(List<Path> auxClasspath) {
        this.auxClasspath = List.copyOf(auxClasspath);
        return this;
    }

    /**
     * Sets the path to an XML exclude filter file.
     * See <a href="https://spotbugs.readthedocs.io/en/stable/filter.html">SpotBugs filter documentation</a>.
     */
    public JkSpotBugs setExcludeFilterFile(Path excludeFilterFile) {
        this.excludeFilterFile = excludeFilterFile;
        return this;
    }

    /**
     * Runs SpotBugs on the production classes of the specified project, compiling them first if needed.
     * Reports are written to {@code <project.outputDir>/spotbugs-report/}.
     */
    public void runOn(JkProject project) {
        project.compilation.runIfNeeded();
        if (auxClasspath.isEmpty()) {
            setAuxClasspath(project.compilation.resolveDependenciesAsFiles());
        }
        Path classDir = project.compilation.layout.resolveClassDir();
        Path reportDir = project.getOutputDir().resolve(REPORT_RELATIVE_PATH);
        run(classDir, reportDir);
    }

    /**
     * Runs SpotBugs on the specified class directory and writes reports to {@code reportDir}.
     * <p>
     * When both HTML and XML reports are requested, SpotBugs is invoked twice (once per format).
     *
     * @param classDir  the directory containing compiled {@code .class} files to analyse
     * @param reportDir the directory where reports will be written
     */
    public void run(Path classDir, Path reportDir) {
        if (!Files.exists(classDir)) {
            JkLog.warn("SpotBugs: class directory not found: %s — analysis skipped.", classDir);
            return;
        }

        // Resolve SpotBugs and all its transitive dependencies
        JkLog.verbose("Resolving SpotBugs %s ...", version);
        JkResolveResult resolveResult = dependencyResolver.resolve(
                "com.github.spotbugs:spotbugs:" + version);
        JkPathSequence cp = resolveResult.getFiles();

        try {
            Files.createDirectories(reportDir);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        JkLog.info("Running SpotBugs on %s ...", classDir);

        int exitCode = 0;

        if (xmlReport) {
            Path xmlFile = reportDir.resolve("spotbugs.xml");
            exitCode |= execSpotBugs(cp, "-xml", xmlFile, classDir);
            if (Files.exists(xmlFile)) {
                JkLog.info("SpotBugs XML report: %s", xmlFile);
            }
        }
        if (htmlReport) {
            Path htmlFile = reportDir.resolve("spotbugs.html");
            exitCode |= execSpotBugs(cp, "-html", htmlFile, classDir);
            if (Files.exists(htmlFile)) {
                JkLog.info("SpotBugs HTML report: %s", htmlFile);
            }
        }

        if (!xmlReport && !htmlReport) {
            // No output format requested — run analysis without report output
            exitCode |= execSpotBugs(cp, null, null, classDir);
        }

        if ((exitCode & (BUGS_FOUND | ERROR)) == 0) {
            return;
        }
        String message = ((exitCode & ERROR) != 0 ? "SpotBugs could not complete its analysis." : "SpotBugs found bugs.")
                + (xmlReport || htmlReport ? " See the report in " + reportDir + "." : "");
        if (failOnViolation) {
            throw new IllegalStateException(message);
        }
        JkLog.warn("%s", message);
    }

    /**
     * Runs SpotBugs once for a single output format.
     *
     * @param cp         classpath containing SpotBugs and its dependencies
     * @param formatFlag output format flag, e.g. {@code "-xml"} or {@code "-html"}, or {@code null}
     * @param outputFile file to write the report to, or {@code null}
     * @param classDir   compiled class directory to analyse
     * @return the exit code of SpotBugs: a combination of flags, 0 when it found nothing
     */
    private int execSpotBugs(JkPathSequence cp, String formatFlag, Path outputFile, Path classDir) {
        List<String> args = new ArrayList<>();
        args.add("-effort:" + effort);
        args.add("-" + reportLevel);  // -low, -medium, or -high

        if (formatFlag != null) {
            args.add(formatFlag);
            if (outputFile != null) {
                args.add("-output");
                args.add(outputFile.toAbsolutePath().toString());
            }
        }

        if (excludeFilterFile != null) {
            args.add("-exclude");
            args.add(excludeFilterFile.toAbsolutePath().toString());
        }

        if (!auxClasspath.isEmpty()) {
            args.add("-auxclasspath");
            args.add(auxClasspath.stream().map(path -> path.toAbsolutePath().toString())
                    .collect(Collectors.joining(File.pathSeparator)));
        }
        args.add("-exitcode");

        args.add(classDir.toAbsolutePath().toString());

        return JkJavaProcess.ofJava(SPOTBUGS_MAIN)
                .setClasspath(cp)
                .setFailOnError(false)
                .setLogCommand(JkLog.isVerbose())
                .addParams(args)
                .exec()
                .getExitCode();
    }
}
