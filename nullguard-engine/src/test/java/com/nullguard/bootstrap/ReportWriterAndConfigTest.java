package com.nullguard.bootstrap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ReportWriterAndConfigTest {

    @Test
    void normalizesThresholdCaseAndMediumAlias() {
        assertEquals("HIGH", NullGuardConfig.defaults().osvOnlineLookup(false).failThreshold("high").build().getFailThreshold());
        assertEquals("MODERATE", NullGuardConfig.defaults().osvOnlineLookup(false).failThreshold("medium").build().getFailThreshold());
        assertEquals("MODERATE", NullGuardConfig.defaults().osvOnlineLookup(false).failThreshold("MEDIUM").build().getFailThreshold());
        assertEquals("CRITICAL", NullGuardConfig.defaults().osvOnlineLookup(false).failThreshold(" critical ").build().getFailThreshold());
        assertThrows(IllegalArgumentException.class,
                () -> NullGuardConfig.defaults().osvOnlineLookup(false).failThreshold("INVALID").build());
    }

    @Test
    void reportWriterAndConsoleSummaryProduceCompleteArtifacts(@TempDir Path dir) throws Exception {
        Path src = Files.createDirectories(dir.resolve("src"));
        Path out = dir.resolve("reports");
        Files.writeString(src.resolve("Sample.java"), """
                package demo;
                public class Sample {
                    public int len(String value) {
                        return value == null ? 0 : value.length();
                    }
                }
                """);

        FinalAnalysisResult result = new EngineBootstrap(
                NullGuardConfig.defaults().osvOnlineLookup(false).build()).run(src);

        ReportWriter.WrittenReports written = ReportWriter.writeAll(result, out, "sample-project", true);
        assertTrue(Files.isRegularFile(written.jsonLatest()));
        assertTrue(Files.isRegularFile(written.openApiLatest()));
        assertTrue(Files.isRegularFile(written.dotLatest()));
        assertTrue(Files.isRegularFile(written.sarifLatest()));
        assertTrue(Files.isRegularFile(written.htmlLatest()));
        assertTrue(Files.isRegularFile(out.resolve("nullguard-history.html")));
        assertTrue(Files.isRegularFile(out.resolve("nullguard-swagger.html")));

        List<String> lines = ConsoleSummaryPrinter.formatSummary(result, 5, 3, true);
        String joined = String.join("\n", lines);
        assertTrue(joined.contains("Stability Index"));
        assertTrue(joined.contains("Max Risk"));
        assertTrue(joined.contains("Blast Radius"));
        assertTrue(joined.contains("Step Timings:"));
    }
}
