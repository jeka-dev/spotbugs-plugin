package _dev;

import dev.jeka.plugins.spotbugs.JkSpotBugs;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JkSpotBugsTest {

    @Test
    void of_defaultVersion_createsInstance() {
        JkSpotBugs spotBugs = JkSpotBugs.of();
        assertNotNull(spotBugs);
    }

    @Test
    void of_specificVersion_setsVersion() {
        JkSpotBugs spotBugs = JkSpotBugs.of("4.9.3");
        assertNotNull(spotBugs);
    }

    @Test
    void setters_returnThis_forFluentChaining() {
        JkSpotBugs spotBugs = JkSpotBugs.of()
                .setEffort("max")
                .setReportLevel("high")
                .setHtmlReport(false)
                .setXmlReport(true)
                .setFailOnViolation(true);
        assertNotNull(spotBugs);
    }

    @Test
    void defaultVersion_matchesConstant() {
        assertNotNull(JkSpotBugs.DEFAULT_VERSION);
        assertFalse(JkSpotBugs.DEFAULT_VERSION.isBlank());
    }

    @Test
    void reportRelativePath_isNonEmpty() {
        assertFalse(JkSpotBugs.REPORT_RELATIVE_PATH.isBlank());
    }

    // Compares strings with '==': bug pattern ES_COMPARING_STRINGS_WITH_EQ, reported at level 'low'
    private static final String BUGGY = "public class Buggy { public boolean same(String a, String b) "
            + "{ String c = a.trim(); String d = b.trim(); return c == d; } }";

    @Test
    void run_bugFound_failsByDefault(@TempDir Path dir) throws Exception {
        Path classes = compile(dir, "Buggy", BUGGY, null);
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> spotBugs().run(classes, dir.resolve("report")));
        assertTrue(e.getMessage().startsWith("SpotBugs found bugs."), e.getMessage());
        assertTrue(Files.readString(dir.resolve("report/spotbugs.xml")).contains("ES_COMPARING"));
    }

    @Test
    void run_bugFoundWithoutReport_fails(@TempDir Path dir) throws Exception {
        Path classes = compile(dir, "Buggy", BUGGY, null);
        assertThrows(IllegalStateException.class,
                () -> spotBugs().setXmlReport(false).run(classes, dir.resolve("report")));
    }

    @Test
    void run_bugFoundAndFailOnViolationFalse_passes(@TempDir Path dir) throws Exception {
        Path classes = compile(dir, "Buggy", BUGGY, null);
        spotBugs().setFailOnViolation(false).run(classes, dir.resolve("report"));
    }

    // SpotBugs exits with a non-zero code when the class of a library is missing: this is not a bug of the code
    @Test
    void run_libraryClassMissing_passes(@TempDir Path dir) throws Exception {
        Path lib = compile(dir.resolve("lib"), "Lib", "public class Lib { public int size() { return 1; } }", null);
        Path classes = compile(dir.resolve("app"), "App", "public class App extends Lib { }", lib);
        spotBugs().run(classes, dir.resolve("report"));
        spotBugs().setAuxClasspath(List.of(lib)).run(classes, dir.resolve("report"));
    }

    private static JkSpotBugs spotBugs() {
        return JkSpotBugs.of().setReportLevel("low").setHtmlReport(false);
    }

    private static Path compile(Path dir, String className, String source, Path classpath) throws Exception {
        Path classes = Files.createDirectories(dir.resolve("classes"));
        Path file = Files.writeString(dir.resolve(className + ".java"), source);
        String cp = classpath == null ? "." : classpath.toString();
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-cp", cp, "-d", classes.toString(), file.toString()));
        return classes;
    }

}
