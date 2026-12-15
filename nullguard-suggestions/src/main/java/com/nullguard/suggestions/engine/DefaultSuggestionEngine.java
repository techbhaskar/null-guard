package com.nullguard.suggestions.engine;

import com.nullguard.analysis.summary.MethodSummary;
import com.nullguard.callgraph.model.GlobalCallGraph;
import com.nullguard.core.model.ClassModel;
import com.nullguard.core.model.MethodIds;
import com.nullguard.core.model.MethodModel;
import com.nullguard.core.model.ModuleModel;
import com.nullguard.core.model.PackageModel;
import com.nullguard.core.model.ProjectModel;
import com.nullguard.scoring.model.AdjustedRiskModel;
import com.nullguard.suggestions.model.Suggestion;
import com.nullguard.suggestions.ranking.SuggestionRanker;
import com.nullguard.suggestions.rules.BlastRadiusRefactorRule;
import com.nullguard.suggestions.rules.ExternalValidationRule;
import com.nullguard.suggestions.rules.NullGuardRule;
import com.nullguard.suggestions.rules.ReturnContractRule;
import com.nullguard.suggestions.rules.RiskIsolationRule;
import com.nullguard.suggestions.rules.SuggestionRule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class DefaultSuggestionEngine implements SuggestionEngine {

    private final List<SuggestionRule> customRules;

    public DefaultSuggestionEngine() {
        this.customRules = null;
    }

    public DefaultSuggestionEngine(List<SuggestionRule> rules) {
        this.customRules = List.copyOf(rules);
    }

    @Override
    public List<Suggestion> generate(ProjectModel project, Map<String, AdjustedRiskModel> riskMap, GlobalCallGraph callGraph) {
        Map<String, MethodSummary> summaries = new HashMap<>();

        for (Map.Entry<String, MethodModel> entry : project.indexMethods().entrySet()) {
            entry.getValue().getMethodSummary().ifPresent(obj -> {
                if (obj instanceof MethodSummary summary) {
                    summaries.put(entry.getKey(), summary);
                }
            });
        }

        List<SuggestionRule> rules = customRules != null
                ? customRules
                : Arrays.asList(
                        new NullGuardRule(),
                        new ReturnContractRule(),
                        new ExternalValidationRule(callGraph),
                        new BlastRadiusRefactorRule(),
                        new RiskIsolationRule(callGraph)
                );
        
        List<Suggestion> rawSuggestions = new ArrayList<>();
        
        // Iterate method IDs deterministically (sort riskMap keys)
        List<String> sortedMethodIds = new ArrayList<>(riskMap.keySet());
        Collections.sort(sortedMethodIds);
        
        for (String methodId : sortedMethodIds) {
            AdjustedRiskModel riskModel = riskMap.get(methodId);
            if (riskModel == null) continue;

            // May be null for external nodes (ext#...), which are present in riskMap but are
            // not methods of the analysed project and therefore carry no summary.
            MethodSummary summary = summaries.get(methodId);

            for (SuggestionRule rule : rules) {
                if (summary == null && rule.requiresSummary()) continue;
                Optional<Suggestion> opt = rule.evaluate(methodId, summary, riskModel);
                opt.ifPresent(rawSuggestions::add);
            }
        }
        
        SuggestionRanker ranker = new SuggestionRanker();
        return ranker.rank(rawSuggestions);
    }
}
