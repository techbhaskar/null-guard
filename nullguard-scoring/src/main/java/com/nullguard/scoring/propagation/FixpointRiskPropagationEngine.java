package com.nullguard.scoring.propagation;


import com.nullguard.callgraph.model.GlobalCallGraph;
import com.nullguard.core.model.ClassModel;
import com.nullguard.core.model.MethodIds;
import com.nullguard.core.model.MethodModel;
import com.nullguard.core.model.ModuleModel;
import com.nullguard.core.model.PackageModel;
import com.nullguard.core.model.ProjectModel;
import com.nullguard.scoring.config.ScoringConfig;
import com.nullguard.scoring.model.AdjustedRiskModel;
import com.nullguard.core.risk.RiskLevel;
import com.nullguard.scoring.analysis.FailureImpactAnalyzer;
import com.nullguard.analysis.lattice.NullState;
import com.nullguard.analysis.model.ApiEndpointModel;
import com.nullguard.analysis.summary.MethodSummary;
import com.nullguard.scoring.model.ImpactChain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class FixpointRiskPropagationEngine implements RiskPropagationEngine {

    private record CalleeContribution(String callee, double contribution) {}

    /**
     * After propagate() completes, this map holds the per-method explanation:
     * methodId → ordered list of "callee (contributed +N.NN pts)" strings,
     * top-3 contributors only.
     */
    private Map<String, List<String>> riskContributors = new LinkedHashMap<>();

    public Map<String, List<String>> getRiskContributors() {
        return Collections.unmodifiableMap(riskContributors);
    }

    @Override
    public Map<String, AdjustedRiskModel> propagate(ProjectModel project, GlobalCallGraph callGraph, ScoringConfig config) {
        return propagate(project, callGraph, config, Collections.emptyList());
    }

    @Override
    public Map<String, AdjustedRiskModel> propagate(ProjectModel project, GlobalCallGraph callGraph, ScoringConfig config, List<ApiEndpointModel> endpoints) {
        // Build impact map (Failure Impact Analyzer)
        FailureImpactAnalyzer impactAnalyzer = new FailureImpactAnalyzer();
        Map<String, List<ImpactChain>> fullImpactMap = impactAnalyzer.analyze(callGraph, endpoints);

        Map<String, MethodModel> methodModelIndex = project.indexMethods();
        Map<String, Double> intrinsicRiskMap = new LinkedHashMap<>();

        for (Map.Entry<String, MethodModel> entry : methodModelIndex.entrySet()) {
            String methodId = entry.getKey();
            entry.getValue().getMethodSummary().ifPresent(summary -> {
                double risk = summary.getIntrinsicRiskScore();
                if (risk > 0.0) {
                    intrinsicRiskMap.put(methodId, risk);
                }
            });
        }
        
        Set<String> allMethods = getAllMethods(callGraph);
        
        LinkedHashMap<String, Double> intrinsicRisk = new LinkedHashMap<>();
        LinkedHashMap<String, Double> propagatedRisk = new LinkedHashMap<>();
        
        // Step 1: Initialize
        for (String methodId : allMethods) {
            double risk = intrinsicRiskMap.getOrDefault(methodId, 0.0);
            intrinsicRisk.put(methodId, risk);
            propagatedRisk.put(methodId, 0.0);
        }

        double decayFactor = config.getDecayFactor();
        double externalPenaltyMultiplier = config.getExternalPenaltyMultiplier();
        double convergenceThreshold = config.getConvergenceThreshold();
        int maxIterations = config.getMaxIterations();
        
        // Step 2: Iterate
        for (int iteration = 0; iteration < maxIterations; iteration++) {
            double delta = 0.0;
            LinkedHashMap<String, Double> tempStore = new LinkedHashMap<>();
            
            for (String methodId : allMethods) {
                // ── Mean, not sum ────────────────────────────────────────────
                // This used to accumulate `childAdjusted * decay` over every callee. With
                // average fan-out f the per-hop amplification is decay × f, so at the default
                // decay of 0.6 anything with fan-out above ~1.67 diverged and pinned at the
                // clamp ceiling of 100. It also meant a method calling ten harmless methods
                // outranked one calling a single catastrophic method — risk was treated as an
                // extensive quantity with no normalisation by out-degree, which is not
                // defensible for a 0-100 index.
                //
                // Averaging makes propagated risk "how risky are my dependencies", bounded by
                // decay × max(childAdjusted), so the fixpoint converges for any decay < 1
                // regardless of graph shape.
                double calleeRiskTotal = 0.0;
                int calleeCount = 0;

                for (String callee : callGraph.getCallees(methodId)) {
                    // Skip self-loops: a method calling itself in a cycle must not
                    // feed its own propagated risk back into itself.  Without this guard
                    // the fixpoint equation p = (p * decay + rest) solves to
                    // p = rest / (1 – decay), inflating scores by up to 6.7× for
                    // decay=0.85 and producing propagated values that no contributor
                    // explanation can account for.
                    if (callee.equals(methodId)) continue;
                    double childIntrinsic  = intrinsicRisk.getOrDefault(callee, 0.0);
                    double childPropagated = propagatedRisk.getOrDefault(callee, 0.0);
                    double childAdjusted   = childIntrinsic + childPropagated;
                    calleeRiskTotal += childAdjusted;
                    calleeCount++;
                }

                double newPropagated = calleeCount == 0
                        ? 0.0
                        : decayFactor * (calleeRiskTotal / calleeCount);

                if (callGraph.isExternal(methodId)) {
                    newPropagated *= externalPenaltyMultiplier;
                }
                
                newPropagated = clamp(newPropagated);
                
                double oldPropagated = propagatedRisk.get(methodId);
                delta = Math.max(delta, Math.abs(newPropagated - oldPropagated));
                
                tempStore.put(methodId, newPropagated);
            }
            
            propagatedRisk.putAll(tempStore);
            
            if (delta < convergenceThreshold) {
                break;
            }
        }
        
        // Step 3: Build models + collect contributor explanations
        // Also wire ApiRiskAggregator for the v1.1 APIExposureWeight term
        //   AdjustedRisk = IntrinsicRisk + PropagatedRisk + APIExposureWeight + ContractPenalty
        Map<String, AdjustedRiskModel> finalModels = new LinkedHashMap<>();
        Map<String, List<String>> contributors = new LinkedHashMap<>();

        for (String methodId : allMethods) {
            double intrinsic  = intrinsicRisk.get(methodId);
            double propagated = propagatedRisk.get(methodId);

            // v1.1 APIExposureWeight: BaseRisk × log(1 + N) where N = number of unique affected APIs
            List<ImpactChain> impactChains = fullImpactMap.getOrDefault(methodId, List.of());
            int    apiReachCount    = impactChains.size();
            double baseRisk         = clamp(intrinsic + propagated);
            double apiExposureWeight = baseRisk > 0.001
                                        ? Math.min(baseRisk * Math.log1p(apiReachCount), 100.0)
                                        : 0.0;

            // ContractPenalty from ContractModel attached to MethodModel (if any)
            double contractPenalty = 0.0;
            MethodModel mm = methodModelIndex.get(methodId);
            if (mm != null) {
                contractPenalty = mm.getContractModel()
                        .map(contract -> (double) contract.getContractPenalty())
                        .orElse(0.0);
            }

            double adjusted = clamp(intrinsic + propagated + apiExposureWeight + contractPenalty);
            AdjustedRiskModel arm = new AdjustedRiskModel(
                    intrinsic, propagated, apiExposureWeight, contractPenalty,
                    adjusted, RiskLevel.from(adjusted), impactChains);
            finalModels.put(methodId, arm);

            // Build contributor list: which callees drove the propagated risk the most
            List<CalleeContribution> calleeScores = new ArrayList<>();
            boolean hasSelfLoop = false;
            int nonSelfCallees = 0;
            for (String callee : callGraph.getCallees(methodId)) {
                if (callee.equals(methodId)) {
                    hasSelfLoop = true;
                } else {
                    nonSelfCallees++;
                }
            }
            for (String callee : callGraph.getCallees(methodId)) {
                if (callee.equals(methodId) || callee.contains("#$nullguard$clinit(")) {
                    continue; // skip self-loops and synthetic static initializers
                }
                double calleeAdj = clamp(
                    intrinsicRisk.getOrDefault(callee, 0.0)
                    + propagatedRisk.getOrDefault(callee, 0.0));
                double contribution = nonSelfCallees == 0
                    ? 0.0
                    : (calleeAdj * decayFactor) / nonSelfCallees;
                if (contribution >= 2.0) {
                    calleeScores.add(new CalleeContribution(callee, contribution));
                }
            }
            // Sort descending by contribution magnitude
            calleeScores.sort(Comparator.comparingDouble(CalleeContribution::contribution).reversed());
            List<String> reasons = new ArrayList<>();

            // ── Own intrinsic null-risk ──────────────────────────────────────
            if (intrinsic > 0.001) {
                reasons.add("Own intrinsic null-risk: +" + String.format(Locale.ROOT, "%.1f", intrinsic));
            }

            // ── Top-3 meaningful callee contributors (>= 2.0 pts) ────────────
            int shown = 0;
            for (CalleeContribution cs : calleeScores) {
                if (shown++ >= 3) break;
                String shortCallee;
                String fullCallee = cs.callee();
                String formattedContribution = String.format(Locale.ROOT, "%.1f", cs.contribution());
                int hash = fullCallee.lastIndexOf('#');
                if (hash >= 0) {
                    String classSimple = fullCallee.substring(fullCallee.lastIndexOf('.', hash) + 1, hash);
                    String methodSig   = fullCallee.substring(hash + 1);
                    if (methodSig.length() > 40) {
                        int paren = methodSig.indexOf('(');
                        if (paren > 0) methodSig = methodSig.substring(0, paren) + "(\u2026)";
                    }
                    shortCallee = classSimple + "#" + methodSig;
                } else {
                    shortCallee = fullCallee;
                }

                MethodModel calleeModel = methodModelIndex.get(fullCallee);
                boolean calleeNullableReturn = calleeModel != null
                        && calleeModel.getMethodSummary().filter(MethodSummary.class::isInstance)
                                .map(MethodSummary.class::cast)
                                .map(ms -> ms.getReturnNullability() == NullState.NULL)
                                .orElse(false);
                double calleeIntrinsic = intrinsicRisk.getOrDefault(fullCallee, 0.0);
                String note = calleeNullableReturn
                        ? ", nullable return"
                        : (calleeIntrinsic >= 5.0 ? ", own risk " + String.format(Locale.ROOT, "%.1f", calleeIntrinsic) : "");
                reasons.add("\u2190 calls " + shortCallee + " (+" + formattedContribution + note + ")");
            }

            if (calleeScores.size() > 3) {
                reasons.add("\u2026 +" + (calleeScores.size() - 3) + " more high-risk callees");
            }

            // ── Self-loop / cycle note ───────────────────────────────────────
            if (hasSelfLoop) {
                double denominator = Math.max(1.0e-6, 1.0 - decayFactor);
                double inflatedScore = propagated / denominator;
                reasons.add("\u26A0 Cyclic self-call excluded from fixpoint amplification (unclamped: "
                    + String.format(Locale.ROOT, "%.1f", inflatedScore) + ")");
            }
            contributors.put(methodId, Collections.unmodifiableList(reasons));


        }

        this.riskContributors = contributors;
        return Map.copyOf(finalModels);
    }
    
    private Set<String> getAllMethods(GlobalCallGraph callGraph) {
        Set<String> allMethods = new LinkedHashSet<>();
        
        // The reflective probe for a hypothetical GlobalCallGraph.getAllMethods() is gone.
        // No such method has ever existed on that class, so the probe threw NoSuchMethodException
        // on every single call and fell through to exactly the union computed below.
        allMethods.addAll(callGraph.getOutgoing().keySet());
        allMethods.addAll(callGraph.getIncoming().keySet());
        allMethods.addAll(callGraph.getExternalNodes());
        
        for (Set<String> callees : callGraph.getOutgoing().values()) {
            if (callees != null) allMethods.addAll(callees);
        }
        for (Set<String> callers : callGraph.getIncoming().values()) {
            if (callers != null) allMethods.addAll(callers);
        }
        
        return allMethods;
    }
    
    private double clamp(double value) {
        if (value < 0.0) return 0.0;
        if (value > 100.0) return 100.0;
        return value;
    }
}
