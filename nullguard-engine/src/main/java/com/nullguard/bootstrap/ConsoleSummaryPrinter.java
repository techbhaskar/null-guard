package com.nullguard.bootstrap;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Shared summary formatter for CLI and Maven console output.
 */
public final class ConsoleSummaryPrinter {

    private ConsoleSummaryPrinter() {}

    public static List<String> formatSummary(
            FinalAnalysisResult result,
            int hotspotLimit,
            int suggestionLimit,
            boolean includeStepTimings) {
        List<String> lines = new ArrayList<>();
        var s = result.getRiskSummary();
        lines.add("┌─────────────────────────────────────────┐");
        lines.add("│  NullGuard Analysis Summary              │");
        lines.add("├─────────────────────────────────────────┤");
        if (!s.isAvailable()) {
            lines.add(String.format(Locale.ROOT, "│  %-38s │", "ANALYSIS PRODUCED NO DATA"));
            lines.add(String.format(Locale.ROOT, "│  %-38s │", "No methods were scored - check that"));
            lines.add(String.format(Locale.ROOT, "│  %-38s │", "sources parsed and CFGs were built."));
            lines.add("└─────────────────────────────────────────┘");
            return lines;
        }
        lines.add(String.format(Locale.ROOT, "│  Grade           : %-20s │", s.getGrade()));
        lines.add(String.format(Locale.ROOT, "│  Stability Index : %-20.2f │", s.getStabilityIndex()));
        lines.add(String.format(Locale.ROOT, "│  Total Methods   : %-20d │", s.getTotalMethods()));
        lines.add(String.format(Locale.ROOT, "│  High Risk Meth. : %-20d │", s.getHighRiskMethods()));
        lines.add(String.format(Locale.ROOT, "│  Max Risk        : %-20.2f │", s.getMaxRisk()));
        lines.add(String.format(Locale.ROOT, "│  Blast Radius    : %-20.2f │", s.getBlastRadiusScore()));
        lines.add(String.format(Locale.ROOT, "│  API Endpoints   : %-20d │", result.getApiEndpoints().size()));
        lines.add(String.format(Locale.ROOT, "│  Hotspots        : %-20d │", result.getHotspots().size()));
        lines.add(String.format(Locale.ROOT, "│  Suggestions     : %-20d │", result.getSuggestions().size()));
        lines.add(String.format(Locale.ROOT, "│  Pipeline time   : %-18dms │", result.getTiming().getTotalPipelineDurationMs()));
        lines.add("└─────────────────────────────────────────┘");

        if (!result.getHotspots().isEmpty() && hotspotLimit > 0) {
            lines.add("");
            lines.add("Top Architectural Hotspots:");
            result.getHotspots().stream().limit(hotspotLimit).forEach(h ->
                    lines.add(String.format(Locale.ROOT, "  [%-8s] %s  (score=%.2f)",
                            h.getSeverity(), h.getMethodRef(), h.getHotspotScore())));
        }

        if (!result.getSuggestions().isEmpty() && suggestionLimit > 0) {
            lines.add("");
            lines.add("Top Suggestions:");
            result.getSuggestions().stream().limit(suggestionLimit).forEach(sug ->
                    lines.add("  → [" + sug.getSuggestionType() + "] " + sug.getMessage()));
        }

        if (includeStepTimings) {
            lines.add("");
            lines.add("Step Timings:");
            result.getTiming().getStepDurationsMs().forEach((step, ms) ->
                    lines.add(String.format(Locale.ROOT, "  %-28s %4d ms", step, ms)));
            lines.add("");
        }

        return lines;
    }
}
