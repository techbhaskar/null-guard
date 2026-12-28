package com.nullguard.plugin;

import org.apache.maven.model.Build;
import org.apache.maven.project.MavenProject;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.MojoExecutionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class MojoIntegrationTest {
    @TempDir Path output;
    private NullGuardMojo mojo(boolean fail) throws Exception {
        return mojo(fail, Path.of("../examples/orders-service/src/main/java").toAbsolutePath().normalize());
    }
    private NullGuardMojo mojo(boolean fail, Path sources) throws Exception {
        var project = new MavenProject();
        project.setName("sample-orders-service");
        var build = new Build();
        build.setSourceDirectory(sources.toString());
        build.setDirectory(output.toString());
        build.setOutputDirectory(output.resolve("classes").toString());
        project.setBuild(build);
        project.addCompileSourceRoot(sources.toString());
        var mojo = new NullGuardMojo();
        set(mojo, "cveOnline", false);
        set(mojo, "project", project); set(mojo, "failBuild", fail); set(mojo, "failThreshold", "HIGH");
        set(mojo, "scoringDecayFactor", 0.85); set(mojo, "externalPenaltyMultiplier", 1.2);
        set(mojo, "convergenceThreshold", 0.001); set(mojo, "maxScoringIterations", 100); set(mojo, "highRiskThreshold", 60);
        return mojo;
    }
    private static void set(NullGuardMojo mojo, String name, Object value) throws Exception {
        var field = NullGuardMojo.class.getDeclaredField(name); field.setAccessible(true); field.set(mojo, value);
    }
    @Test void actualMojoFailsRiskyServiceAfterWritingAllArtifacts() throws Exception {
        assertThrows(MojoFailureException.class, () -> mojo(true).execute());
        assertTrue(Files.exists(output.resolve("nullguard/nullguard-dashboard-latest.html")));
        assertTrue(Files.exists(output.resolve("nullguard/nullguard-report-latest.json")));
        assertTrue(Files.exists(output.resolve("nullguard/nullguard-results.sarif")));
    }
    @Test void missingSourcesAreSkippedUnlessCompletenessIsRequired() throws Exception {
        var mojo = mojo(false, output.resolve("missing"));
        assertDoesNotThrow(mojo::execute);
        set(mojo, "failOnIncomplete", true);
        var failure = assertThrows(MojoFailureException.class, mojo::execute);
        assertTrue(failure.getMessage().contains("NO_SOURCE"));
        assertFalse(Files.exists(output.resolve("nullguard")));
    }

    @Test void invalidBaselinePreservesConfigurationFailure() throws Exception {
        var mojo = mojo(false);
        set(mojo, "baseline", Files.writeString(output.resolve("baseline.json"), "{}").toFile());
        var failure = assertThrows(MojoExecutionException.class, mojo::execute);
        assertInstanceOf(IllegalArgumentException.class, failure.getCause());
        assertTrue(failure.getMessage().contains("version 1 baseline"));
        assertFalse(Files.exists(output.resolve("nullguard")));
    }

    @Test void emptySourceTreeStillProducesReportsWithConfiguredInputs() throws Exception {
        var mojo = mojo(false, Files.createDirectory(output.resolve("src")));
        set(mojo, "openApiConfig", Files.writeString(output.resolve("api.json"), "{\"title\":\"Empty API\"}").toFile());
        set(mojo, "cveInput", Files.writeString(output.resolve("cve.json"), "{\"vulnerabilities\":[]}").toFile());
        set(mojo, "jacocoReport", Files.writeString(output.resolve("jacoco.xml"), "<report name='empty'/>").toFile());
        mojo.execute();
        var json = new com.fasterxml.jackson.databind.ObjectMapper();
        var spec = json.readTree(output.resolve("nullguard/nullguard-openapi.json").toFile());
        assertEquals("Empty API", spec.at("/info/title").asText());
        assertTrue(spec.path("paths").isObject());
        assertTrue(spec.path("paths").isEmpty());
    }
    @Test void actualMojoSupportsReportOnlyMode() throws Exception {
        assertDoesNotThrow(() -> mojo(false).execute());
        var report = new com.fasterxml.jackson.databind.ObjectMapper().readTree(output.resolve("nullguard/nullguard-report-latest.json").toFile());
        assertTrue(report.has("analysisCompleteness"));
        assertFalse(report.path("analysisCompleteness").path("runtimeObserved").asBoolean(true));
    }
}
