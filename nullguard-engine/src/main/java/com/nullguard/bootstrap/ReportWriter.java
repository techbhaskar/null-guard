package com.nullguard.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Objects;

/**
 * Shared report writer used by CLI and Maven entrypoints so all Java report outputs
 * (JSON, OpenAPI, DOT, SARIF, HTML dashboard, timestamped archives, and run history)
 * stay consistent.
 */
public final class ReportWriter {

    private static final DateTimeFormatter TIMESTAMP_FORMAT =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private ReportWriter() {}

    public record WrittenReports(
            Path jsonLatest,
            Path openApiLatest,
            Path dotLatest,
            Path sarifLatest,
            Path htmlLatest,
            String timestamp) {}

    public static WrittenReports writeAll(
            FinalAnalysisResult result,
            Path outputDir,
            String projectName,
            boolean archiveDot) throws IOException {
        Objects.requireNonNull(result, "result must not be null");
        Objects.requireNonNull(outputDir, "outputDir must not be null");
        Files.createDirectories(outputDir);

        String timestamp = LocalDateTime.now().format(TIMESTAMP_FORMAT);
        VisualizationBundle viz = result.getVisualizations();

        Path jsonLatest = outputDir.resolve("nullguard-report-latest.json");
        viz.writeJson(jsonLatest);

        Path openApiLatest = outputDir.resolve("nullguard-openapi.json");
        viz.writeOpenApiJson(openApiLatest);

        Path dotLatest = outputDir.resolve("nullguard-graph-latest.dot");
        String dotContent = viz.getDotGraph();
        Files.writeString(dotLatest, dotContent);
        if (archiveDot) {
            Files.writeString(outputDir.resolve("nullguard-graph-" + timestamp + ".dot"), dotContent);
        }

        Path sarifLatest = outputDir.resolve("nullguard-results.sarif");
        Files.writeString(sarifLatest, viz.getSarif());

        Path htmlLatest = outputDir.resolve("nullguard-dashboard-latest.html");
        String safeName = (projectName == null || projectName.isBlank()) ? "project" : projectName;
        HtmlDashboardRenderer.write(htmlLatest, result, timestamp, safeName);

        Files.copy(jsonLatest, outputDir.resolve("nullguard-report-" + timestamp + ".json"),
                StandardCopyOption.REPLACE_EXISTING);
        Files.copy(htmlLatest, outputDir.resolve("nullguard-dashboard-" + timestamp + ".html"),
                StandardCopyOption.REPLACE_EXISTING);

        RunHistory.write(outputDir);
        return new WrittenReports(jsonLatest, openApiLatest, dotLatest, sarifLatest, htmlLatest, timestamp);
    }
}
