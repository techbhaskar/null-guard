package com.nullguard.plugin;

import com.nullguard.analysis.model.ArchitecturalHotspot;
import com.nullguard.bootstrap.BuildPolicy;
import com.nullguard.bootstrap.EngineBootstrap;
import com.nullguard.bootstrap.FinalAnalysisResult;
import com.nullguard.bootstrap.HtmlDashboardRenderer;
import com.nullguard.bootstrap.NullGuardConfig;
import com.nullguard.suggestions.model.Suggestion;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.plugins.annotations.ResolutionScope;
import org.apache.maven.project.MavenProject;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * NullGuardMojo – Maven plugin entry point for the NullGuard Stability Intelligence Engine.
 *
 * <p><strong>Bound phase:</strong> {@code verify}
 * <p><strong>Goal:</strong> {@code analyze}
 *
 * <h3>Responsibilities</h3>
 * <ul>
 *   <li>Bind to the {@code verify} lifecycle phase</li>
 *   <li>Load project source path from Maven project model</li>
 *   <li>Build a {@link NullGuardConfig} from plugin parameters</li>
 *   <li>Delegate to {@link EngineBootstrap} – NO pipeline logic here</li>
 *   <li>Write HTML dashboard + JSON report to {@code target/nullguard/}</li>
 *   <li>Apply hotspot fail policy and exit with correct Maven failure code</li>
 * </ul>
 */
@Mojo(name = "analyze", defaultPhase = LifecyclePhase.VERIFY,
        requiresDependencyResolution = ResolutionScope.COMPILE)
public class NullGuardMojo extends AbstractMojo {

    // ── Maven-injected parameters ─────────────────────────────────────────────

    @Parameter(defaultValue = "${project}", required = true, readonly = true)
    private MavenProject project;

    /** Hotspot severity level at which the build fails (CRITICAL, HIGH, MODERATE, LOW). */
    @Parameter(property = "nullguard.failThreshold", defaultValue = "CRITICAL")
    private String failThreshold;

    /** Whether to fail the build when the threshold is breached. */
    @Parameter(property = "nullguard.failBuild", defaultValue = "false")
    private boolean failBuild;

    @Parameter(property = "nullguard.failOnApiCve", defaultValue = "false")
    private boolean failOnApiCve;

    @Parameter(property = "nullguard.failOnIncomplete", defaultValue = "false")
    private boolean failOnIncomplete;

    @Parameter(property = "nullguard.baseline")
    private File baseline;

    /** Scoring: decay factor for risk propagation (0–1). */
    @Parameter(property = "nullguard.scoringDecayFactor", defaultValue = "0.85")
    private double scoringDecayFactor;

    /** Scoring: penalty multiplier for external method calls. */
    @Parameter(property = "nullguard.externalPenaltyMultiplier", defaultValue = "1.2")
    private double externalPenaltyMultiplier;

    /** Scoring: convergence threshold for fixpoint iteration. */
    @Parameter(property = "nullguard.convergenceThreshold", defaultValue = "0.001")
    private double convergenceThreshold;

    /** Scoring: maximum fixpoint iterations. */
    @Parameter(property = "nullguard.maxScoringIterations", defaultValue = "100")
    private int maxScoringIterations;

    /**
     * Scoring: risk score at or above which a method is classified as high-risk.
     *
     * <p>Default is 60 to match {@code RiskLevel.HIGH}'s lower bound. It was 70, which
     * contradicted the band used to colour the graph.
     */
    @Parameter(property = "nullguard.highRiskThreshold", defaultValue = "60")
    private int highRiskThreshold;
    @Parameter(property = "nullguard.openapiConfig")
    private File openApiConfig;

    /** Current OSV lookup; sends dependency names and versions to OSV unless disabled. */
    @Parameter(property = "nullguard.cveOnline", defaultValue = "true")
    private boolean cveOnline = true;

    @Parameter(property = "nullguard.cveInput")
    private File cveInput;

    @Parameter(property = "nullguard.jacocoReport")
    private File jacocoReport;

    // ── Mojo entry point ──────────────────────────────────────────────────────

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {

        getLog().info("-------------------------------------------------------");
        getLog().info(" NullGuard: Stability Intelligence Engine (v2.0.1)");
        getLog().info("-------------------------------------------------------");
        getLog().info("Analyzing project : " + project.getName());
        getLog().info("Source directory  : " + project.getBuild().getSourceDirectory());

        Path sourcePath = Paths.get(project.getBuild().getSourceDirectory());
        if (!Files.exists(sourcePath)) {
            if (failOnIncomplete) throw new MojoFailureException("NullGuard source analysis status: NO_SOURCE");
            getLog().info("Source directory does not exist – skipping analysis: " + sourcePath);
            return;
        }

        try {
            // ── 1. Build configuration ──────────────────────────────────────
            Path outputDir = Paths.get(project.getBuild().getDirectory(), "nullguard");
            BuildPolicy policy = new BuildPolicy(failBuild, failThreshold, failOnApiCve, failOnIncomplete,
                    baseline == null ? null : baseline.toPath());
            NullGuardConfig config = NullGuardConfig.defaults()
                    .failBuild(failBuild)
                    .failThreshold(failThreshold)
                    .scoringDecayFactor(scoringDecayFactor)
                    .externalPenaltyMultiplier(externalPenaltyMultiplier)
                    .convergenceThreshold(convergenceThreshold)
                    .maxScoringIterations(maxScoringIterations)
                    .highRiskThreshold(highRiskThreshold)
                    .outputDirectory(outputDir)
                    .openApiConfigFile(openApiConfig == null ? null : openApiConfig.toPath())
                    .jacocoReport(jacocoReport == null ? null : jacocoReport.toPath())
                    .osvOnlineLookup(cveOnline)
                    .cveInputFile(cveInput == null ? null : cveInput.toPath())
                    .sourceRoots(project.getCompileSourceRoots().stream()
                            .map(Paths::get)
                            .toList())
                    .classpathEntries(project.getCompileClasspathElements().stream()
                            .map(Paths::get)
                            .toList())
                    .sastClassDirectories(java.util.List.of(Paths.get(project.getBuild().getOutputDirectory())))
                    .build();

            // ── 2. Run pipeline via bootstrap ───────────────────────────────
            getLog().info("Initialising NullGuard engine...");
            EngineBootstrap bootstrap = new EngineBootstrap(config);

            getLog().info("Running analysis pipeline...");
            FinalAnalysisResult result = bootstrap.run(sourcePath);

            // ── 3. Write outputs ────────────────────────────────────────────
            writeOutputs(result, outputDir);

            // ── 4. Print concise summary ────────────────────────────────────
            printSummary(result);

            // ── 5. Apply hotspot fail policy ────────────────────────────────
            var violations = policy.violations(result);
            if (!violations.isEmpty()) {
                throw new MojoFailureException("NullGuard policy violations:\n  " + String.join("\n  ", violations));
            }

        } catch (MojoFailureException policyFailure) {
            throw policyFailure;
        } catch (Exception e) {
            getLog().error("NullGuard analysis failed", e);
            throw new MojoExecutionException("NullGuard analysis failed: " + e.getMessage(), e);
        }

        getLog().info("NullGuard analysis completed successfully.");
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private void writeOutputs(FinalAnalysisResult result, Path outputDir) throws Exception {
        var written = com.nullguard.bootstrap.ReportWriter.writeAll(
                result, outputDir, project.getName(), true);
        getLog().info("JSON report    → " + written.jsonLatest().toAbsolutePath());
        getLog().info("OpenAPI spec   → " + written.openApiLatest().toAbsolutePath());
        getLog().info("HTML dashboard → " + written.htmlLatest().toAbsolutePath());
    }

    private void printSummary(FinalAnalysisResult result) {
        if (!result.getRiskSummary().isAvailable()) {
            getLog().warn("NullGuard produced no data: no methods were scored. This usually means "
                        + "sources failed to parse or no CFGs were built - it does NOT mean the "
                        + "project is risk-free.");
        }
        com.nullguard.bootstrap.ConsoleSummaryPrinter.formatSummary(result, 5, 3, false)
                .forEach(getLog()::info);
    }

}
