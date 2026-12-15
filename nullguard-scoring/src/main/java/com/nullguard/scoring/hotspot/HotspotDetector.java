package com.nullguard.scoring.hotspot;

import com.nullguard.analysis.config.AnalysisConfig;
import com.nullguard.analysis.model.ArchitecturalHotspot;
import com.nullguard.analysis.model.ReachData;
import com.nullguard.core.model.ClassModel;
import com.nullguard.core.model.MethodIds;
import com.nullguard.core.model.MethodModel;
import com.nullguard.core.model.ModuleModel;
import com.nullguard.core.model.PackageModel;
import com.nullguard.core.model.ProjectModel;
import com.nullguard.scoring.model.AdjustedRiskModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * HotspotDetector – identifies architectural hotspots where a method:
 *  (a) has high propagated risk, AND
 *  (b) is reachable from many API entry points.
 *
 * <p>Triggered condition:
 * <pre>
 *   methodUsedByAPIs >= threshold  AND  adjustedRisk >= threshold
 * </pre>
 *
 * <p>Hotspot score formula: score = adjustedRisk × log(1 + apiReachCount)
 */
public class HotspotDetector {

    private final AnalysisConfig config;
    private final List<ArchitecturalHotspot> hotspots;

    public HotspotDetector(AnalysisConfig config) {
        this.config   = config;
        this.hotspots = new ArrayList<>();
    }

    /**
     * Identifies architectural hotspots across the project using the composed
     * {@link AdjustedRiskModel} map produced by risk propagation and {@link ReachData}
     * attached during API flow analysis.
     */
    public void detect(ProjectModel project, Map<String, AdjustedRiskModel> riskMap) {
        hotspots.clear();

        for (Map.Entry<String, MethodModel> entry : project.indexMethods().entrySet()) {
            String methodId = entry.getKey();
            MethodModel method = entry.getValue();
            AdjustedRiskModel riskModel = riskMap.get(methodId);
            double adjustedRisk = riskModel == null ? 0.0 : riskModel.getAdjustedRisk();
            int apiReachCount = extractApiReachCount(method);

            if (isHotspotCandidate(adjustedRisk, apiReachCount)) {
                double score    = computeHotspotScore(adjustedRisk, apiReachCount);
                String severity = determineSeverity(score);
                hotspots.add(new ArchitecturalHotspot(methodId, score, severity));
            }
        }

        hotspots.sort(Comparator.comparingDouble(ArchitecturalHotspot::getHotspotScore)
                .reversed().thenComparing(ArchitecturalHotspot::getMethodRef));
    }

    public List<ArchitecturalHotspot> getArchitecturalHotspots() {
        return Collections.unmodifiableList(hotspots);
    }

    public boolean isHotspotCandidate(double adjustedRisk, int apiReachCount) {
        return adjustedRisk  >= config.getHotspotRiskThreshold()
            && apiReachCount >= config.getHotspotReachThreshold();
    }

    /** score = adjustedRisk × ln(1 + apiReachCount) */
    public double computeHotspotScore(double adjustedRisk, int apiReachCount) {
        return adjustedRisk * Math.log1p(apiReachCount);
    }

    /** Blended global stability: 70% method-level + 30% API-level. */
    public double computeGlobalStability(double methodStability, double apiStability) {
        return (methodStability * 0.70) + (apiStability * 0.30);
    }

    public String determineSeverity(double hotspotScore) {
        if (hotspotScore >= 80.0) return "CRITICAL";
        if (hotspotScore >= 60.0) return "HIGH";
        if (hotspotScore >= 40.0) return "MODERATE";
        return "LOW";
    }

    private static int extractApiReachCount(MethodModel method) {
        return method.getReachData()
                .map(com.nullguard.core.spi.MethodAnalysisArtifacts.ReachCountSource::getCount)
                .orElse(0);
    }
}
