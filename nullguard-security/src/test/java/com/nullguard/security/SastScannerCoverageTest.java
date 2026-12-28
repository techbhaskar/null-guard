package com.nullguard.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SastScannerCoverageTest {
    @TempDir Path root;

    @Test
    void skipsAbsentInputsAndIgnoresNonClassFiles() throws IOException {
        Files.createDirectory(root.resolve("folder.class"));
        Files.writeString(root.resolve("Example.java"), "class Example {}");
        assertSkipped(SastScanner.scan(null, null), "No compiled class directories");
        assertSkipped(SastScanner.scan(List.of(root), null), "no compiled .class files");
        Path missing = root.resolve("missing");
        assertSkipped(SastScanner.scan(List.of(root, missing), List.of()), missing.toString());
    }

    private static void assertSkipped(Map<String, Object> report, String reason) {
        assertEquals("NOT_RUN", report.get("status"));
        assertTrue(report.get("reason").toString().contains(reason));
        assertEquals(0, report.get("scannedClassCount"));
        assertEquals(0, report.get("findingCount"));
        assertEquals(List.of(), report.get("findings"));
        assertEquals(Map.of("HIGH", 0, "MEDIUM", 0, "LOW", 0), report.get("severityCounts"));
    }

    @Test
    void reportsMissingSuperclassAndRecoversWithAuxiliaryClasspath() throws Exception {
        Path classes = compileFixture();
        Path dependencies = Files.createDirectories(root.resolve("deps/demo"));
        Files.move(classes.resolve("demo/Base.class"), dependencies.resolve("Base.class"));

        var partial = SastScanner.scan(List.of(classes), null);
        assertEquals("PARTIAL", partial.get("status"), partial::toString);
        assertTrue((int) partial.get("missingClassCount") > 0);
        assertTrue(partial.get("warnings").toString().contains("could not resolve"));

        var complete = SastScanner.scan(List.of(classes), List.of(root.resolve("missing"), root.resolve("deps")));
        assertEquals("COMPLETED", complete.get("status"), complete::toString);
        assertEquals(0, complete.get("missingClassCount"));
        assertEquals(1, complete.get("scannedClassCount"));
        assertEquals(List.of(), complete.get("warnings"));
    }

    @Test
    void loadsBundledPluginAndAggregatesFindingsInSourceOrder() throws Exception {
        Path classes = compileFixture();
        var descriptors = Collections.list(getClass().getClassLoader().getResources("findbugs.xml"));
        URL plugin = descriptors.stream().filter(url -> url.toString().contains("findsecbugs-plugin"))
                .findFirst().orElseThrow();
        URL jar = ((JarURLConnection) plugin.openConnection()).getJarFileURL();
        var report = scanWithBundledPlugin(classes, jar);
        assertEquals("COMPLETED", report.get("status"), report::toString);
        assertEquals(2, report.get("scannedClassCount"));
        List<?> findings = (List<?>) report.get("findings");
        assertEquals(findings.size(), report.get("findingCount"));
        assertTrue(findings.size() >= 2, report::toString);
        var counts = (Map<?, ?>) report.get("severityCounts");
        for (String severity : List.of("HIGH", "MEDIUM", "LOW")) {
            long expected = findings.stream().filter(f -> severity.equals(((Map<?, ?>) f).get("severity"))).count();
            assertEquals(expected, ((Number) counts.get(severity)).longValue());
        }
        var lines = findings.stream().map(f -> (Map<?, ?>) f)
                .filter(f -> "NP_ALWAYS_NULL".equals(f.get("type")))
                .map(f -> (Integer) f.get("line")).toList();
        assertEquals(List.of(4, 5), lines, report::toString);
    }

    @Test
    void distinguishesMissingPluginFromUnreadableBundle() throws Exception {
        Path classes = compileFixture();
        var absent = assertThrows(IllegalStateException.class, () -> scanWithBundledPlugin(classes, null));
        assertTrue(absent.getMessage().contains("plugin JAR is not available"));
        URL missing = root.resolve("missing.jar").toUri().toURL();
        var unreadable = assertThrows(IllegalStateException.class, () -> scanWithBundledPlugin(classes, missing));
        assertInstanceOf(IOException.class, unreadable.getCause());
    }

    // Simulate the CLI layout while leaving unrelated classpath resources available to SpotBugs.
    private Map<String, Object> scanWithBundledPlugin(Path classes, URL bundle) {
        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        try {
            thread.setContextClassLoader(new ClassLoader(original) {
                @Override public Enumeration<URL> getResources(String name) throws IOException {
                    return name.equals("findbugs.xml") ? Collections.emptyEnumeration() : super.getResources(name);
                }

                @Override public URL getResource(String name) {
                    return name.equals("META-INF/nullguard/findsecbugs-plugin.jar") ? bundle : super.getResource(name);
                }
            });
            return SastScanner.scan(List.of(classes), null);
        } finally {
            thread.setContextClassLoader(original);
        }
    }

    private Path compileFixture() throws IOException {
        Path classes = Files.createDirectory(root.resolve("classes"));
        Path source = Files.writeString(root.resolve("Example.java"), """
                package demo;
                class Base {}
                public class Example extends Base {
                    public int second() { String s = null; return s.length(); }
                    public int first() { String s = null; return s.length(); }
                }
                """);
        assertEquals(0, ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "-proc:none", "-g", "-d", classes.toString(), source.toString()));
        return classes;
    }
}
