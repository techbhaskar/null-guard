package com.nullguard.bootstrap;

import com.nullguard.analysis.config.AnalysisConfig;
import com.nullguard.openapi.OpenApiOptions;
import com.nullguard.scoring.config.ScoringConfig;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Objects;
import java.util.List;

/**
 * Unified NullGuard configuration loaded once and passed into all modules
 * via constructor injection. No module reads configuration statically.
 */
public final class NullGuardConfig {

    // Analysis parameters
    private final int propagationDepthLimit;
    private final double propagationDecayExponent;
    private final double apiRiskWeights;
    private final double hotspotRiskThreshold;
    private final int hotspotReachThreshold;

    // Scoring parameters
    private final double scoringDecayFactor;
    private final double externalPenaltyMultiplier;
    private final double convergenceThreshold;
    private final int maxScoringIterations;
    private final int highRiskThreshold;

    // Policy parameters
    private final boolean failBuild;
    private final String failThreshold;    // e.g. "CRITICAL", "HIGH", "MODERATE"

    // Output & CVE parameters
    private final Path outputDirectory;
    private final List<Path> sourceRoots;
    private final List<Path> selectedSourceFiles;
    private final List<Path> classpathEntries;
    private final List<Path> sastClassDirectories;
    private final Path cveInputFile;
    private final Path jacocoReport;
    private final boolean osvOnlineLookup;
    private final OpenApiOptions openApiOptions;

    /** Derive a project-specific file selection without changing scoring, runtime or output options. */
    public NullGuardConfig withSelectedSourceFiles(List<Path> files) {
        return new NullGuardConfig(this, files);
    }

    private NullGuardConfig(NullGuardConfig original, List<Path> files) {
        this.propagationDepthLimit = original.propagationDepthLimit;
        this.propagationDecayExponent = original.propagationDecayExponent;
        this.apiRiskWeights = original.apiRiskWeights;
        this.hotspotRiskThreshold = original.hotspotRiskThreshold;
        this.hotspotReachThreshold = original.hotspotReachThreshold;
        this.scoringDecayFactor = original.scoringDecayFactor;
        this.externalPenaltyMultiplier = original.externalPenaltyMultiplier;
        this.convergenceThreshold = original.convergenceThreshold;
        this.maxScoringIterations = original.maxScoringIterations;
        this.highRiskThreshold = original.highRiskThreshold;
        this.failBuild = original.failBuild;
        this.failThreshold = original.failThreshold;
        this.outputDirectory = original.outputDirectory;
        this.sourceRoots = original.sourceRoots;
        this.selectedSourceFiles = List.copyOf(files);
        this.classpathEntries = original.classpathEntries;
        this.sastClassDirectories = original.sastClassDirectories;
        this.cveInputFile = original.cveInputFile;
        this.jacocoReport = original.jacocoReport;
        this.osvOnlineLookup = original.osvOnlineLookup;
        this.openApiOptions = original.openApiOptions;
    }

    private NullGuardConfig(Builder builder) {
        this.propagationDepthLimit   = builder.propagationDepthLimit;
        this.propagationDecayExponent = builder.propagationDecayExponent;
        this.apiRiskWeights          = builder.apiRiskWeights;
        this.hotspotRiskThreshold    = builder.hotspotRiskThreshold;
        this.hotspotReachThreshold   = builder.hotspotReachThreshold;
        this.scoringDecayFactor      = builder.scoringDecayFactor;
        this.externalPenaltyMultiplier = builder.externalPenaltyMultiplier;
        this.convergenceThreshold    = builder.convergenceThreshold;
        this.maxScoringIterations    = builder.maxScoringIterations;
        this.highRiskThreshold       = builder.highRiskThreshold;
        this.failBuild               = builder.failBuild;
        this.failThreshold           = Objects.requireNonNull(builder.failThreshold);
        this.outputDirectory         = builder.outputDirectory;
        this.sourceRoots             = List.copyOf(builder.sourceRoots);
        this.selectedSourceFiles = List.copyOf(builder.selectedSourceFiles);
        this.classpathEntries        = List.copyOf(builder.classpathEntries);
        this.sastClassDirectories   = List.copyOf(builder.sastClassDirectories);
        this.cveInputFile            = builder.cveInputFile;
        this.jacocoReport = builder.jacocoReport;
        this.osvOnlineLookup         = builder.osvOnlineLookup;
        this.openApiOptions = OpenApiOptions.load(builder.openApiConfigFile);
    }

    // ── Analysis config projection ──────────────────────────────────────────

    public AnalysisConfig toAnalysisConfig() {
        return new AnalysisConfig(
                propagationDepthLimit,
                propagationDecayExponent,
                apiRiskWeights,
                hotspotRiskThreshold,
                hotspotReachThreshold
        );
    }

    // ── Scoring config projection ───────────────────────────────────────────

    /**
     * Projects the scoring settings.
     *
     * <p>{@code ScoringConfig.build()} validates, and it is called lazily from inside the
     * pipeline — so a bad {@code --decay-factor=1.0} used to surface as an analysis error
     * mid-run rather than as a bad-arguments error at startup. {@code NullGuardConfig.build()}
     * now calls this once eagerly so invalid values fail before any work begins.
     */
    public ScoringConfig toScoringConfig() {
        return ScoringConfig.builder()
                .decayFactor(scoringDecayFactor)
                .externalPenaltyMultiplier(externalPenaltyMultiplier)
                .convergenceThreshold(convergenceThreshold)
                .maxIterations(maxScoringIterations)
                .highRiskThreshold(highRiskThreshold)
                .build();
    }

    // ── Getters ─────────────────────────────────────────────────────────────

    public boolean isFailBuild()       { return failBuild; }
    public String getFailThreshold()   { return failThreshold; }
    public Path getOutputDirectory()   { return outputDirectory; }
    public List<Path> getSelectedSourceFiles() { return selectedSourceFiles; }
    public List<Path> getSourceRoots() { return sourceRoots; }
    public List<Path> getClasspathEntries() { return classpathEntries; }
    public List<Path> getSastClassDirectories() { return sastClassDirectories; }
    public Path getJacocoReport() { return jacocoReport; }
    public Path getCveInputFile()      { return cveInputFile; }
    public boolean isOsvOnlineLookup() { return osvOnlineLookup; }
    public OpenApiOptions getOpenApiOptions() { return openApiOptions; }

    // ── Builder ─────────────────────────────────────────────────────────────

    public static Builder defaults() {
        return new Builder();
    }

    public static final class Builder {
        // Analysis defaults
        private int    propagationDepthLimit   = 10;
        private double propagationDecayExponent = 2.0;
        private double apiRiskWeights          = 0.3;
        private double hotspotRiskThreshold    = 70.0;
        private int    hotspotReachThreshold   = 5;

        // Scoring defaults
        private double scoringDecayFactor        = 0.85;
        private double externalPenaltyMultiplier = 1.2;
        private double convergenceThreshold      = 0.001;
        private int    maxScoringIterations      = 100;
        /**
         * Must agree with {@link com.nullguard.core.risk.RiskLevel#HIGH}'s lower bound. This was
         * 70 while RiskLevel.HIGH starts at 60, so a method scoring 65 was coloured HIGH in the
         * graph yet excluded from highRiskMethods and highRiskRatio — two contradictory
         * definitions of "high risk" in the same report.
         */
        private int    highRiskThreshold         = com.nullguard.core.risk.RiskLevel.HIGH.getMin();

        // Policy defaults
        private boolean failBuild      = false;
        private String  failThreshold  = "CRITICAL";

        // Output & CVE
        private Path outputDirectory = null;
        private List<Path> sourceRoots = List.of();
        private List<Path> selectedSourceFiles = List.of();
        private List<Path> classpathEntries = List.of();
        private List<Path> sastClassDirectories = List.of();
        private Path cveInputFile = null;
        private Path jacocoReport = null;
        private boolean osvOnlineLookup = true;
        private Path openApiConfigFile;

        public Builder propagationDepthLimit(int v)    { this.propagationDepthLimit   = v; return this; }
        public Builder propagationDecayExponent(double v){ this.propagationDecayExponent = v; return this; }
        public Builder apiRiskWeights(double v)        { this.apiRiskWeights          = v; return this; }
        public Builder hotspotRiskThreshold(double v)  { this.hotspotRiskThreshold    = v; return this; }
        public Builder hotspotReachThreshold(int v)    { this.hotspotReachThreshold   = v; return this; }
        public Builder scoringDecayFactor(double v)    { this.scoringDecayFactor      = v; return this; }
        public Builder externalPenaltyMultiplier(double v){ this.externalPenaltyMultiplier = v; return this; }
        public Builder convergenceThreshold(double v)  { this.convergenceThreshold    = v; return this; }
        public Builder maxScoringIterations(int v)     { this.maxScoringIterations    = v; return this; }
        public Builder highRiskThreshold(int v)        { this.highRiskThreshold       = v; return this; }
        public Builder failBuild(boolean v)            { this.failBuild               = v; return this; }
        public Builder failThreshold(String v)         { this.failThreshold           = normalizeThreshold(v); return this; }
        public Builder outputDirectory(Path v)         { this.outputDirectory         = v; return this; }
        public Builder selectedSourceFiles(List<Path> v) { selectedSourceFiles = List.copyOf(v); return this; }
        public Builder sourceRoots(List<Path> v) {
            this.sourceRoots = v == null ? List.of() : List.copyOf(v);
            return this;
        }
        public Builder classpathEntries(List<Path> v) {
            this.classpathEntries = v == null ? List.of() : List.copyOf(v);
            return this;
        }
        public Builder sastClassDirectories(List<Path> v) {
            this.sastClassDirectories = v == null ? List.of() : List.copyOf(v);
            return this;
        }
        public Builder jacocoReport(Path v) { this.jacocoReport = v; return this; }
        public Builder cveInputFile(Path v)            { this.cveInputFile            = v; return this; }
        public Builder osvOnlineLookup(boolean v)      { this.osvOnlineLookup         = v; return this; }
        public Builder openApiConfigFile(Path v) { this.openApiConfigFile = v; return this; }

        public NullGuardConfig build() {
            if (!Double.isFinite(hotspotRiskThreshold) || hotspotRiskThreshold < 0 || hotspotRiskThreshold > 100)
                throw new IllegalArgumentException("hotspotRiskThreshold must be within [0, 100]");
            if (hotspotReachThreshold < 1) throw new IllegalArgumentException("hotspotReachThreshold must be >= 1");
            this.failThreshold = normalizeThreshold(this.failThreshold);
            if (!List.of("LOW", "MODERATE", "HIGH", "CRITICAL").contains(failThreshold))
                throw new IllegalArgumentException("Unknown failThreshold: " + failThreshold);
            NullGuardConfig config = new NullGuardConfig(this);
            // Fail fast. ScoringConfig.build() validates, but it is only invoked lazily from
            // inside AnalysisPipeline, so an invalid --decay-factor=1.0 surfaced as an analysis
            // error part-way through a run rather than as a bad-arguments error at startup.
            config.toScoringConfig();
            return config;
        }

        public static String normalizeThreshold(String value) {
            if (value == null) return null;
            String normalized = value.trim().toUpperCase(Locale.ROOT);
            return "MEDIUM".equals(normalized) ? "MODERATE" : normalized;
        }
    }
}
