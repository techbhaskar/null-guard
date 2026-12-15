package com.nullguard.suggestions.rules;

import com.nullguard.analysis.lattice.NullState;
import com.nullguard.analysis.risk.RiskModel;
import com.nullguard.analysis.summary.MethodSummary;
import com.nullguard.callgraph.model.GlobalCallGraph;
import com.nullguard.core.model.*;
import com.nullguard.core.risk.RiskLevel;
import com.nullguard.scoring.model.AdjustedRiskModel;
import com.nullguard.suggestions.engine.DefaultSuggestionEngine;
import com.nullguard.suggestions.model.Suggestion;
import com.nullguard.suggestions.model.SuggestionType;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class SuggestionRulesTest {

    @Test
    void returnContractRuleTriggersForNullableAndUnknownHighRiskReturns() {
        ReturnContractRule rule = new ReturnContractRule();
        AdjustedRiskModel high = new AdjustedRiskModel(45.0, 0.0, 45.0, RiskLevel.MEDIUM);
        AdjustedRiskModel low = new AdjustedRiskModel(10.0, 0.0, 10.0, RiskLevel.LOW);

        MethodSummary nullable = summary(NullState.NULL, 45);
        MethodSummary unknown = summary(NullState.UNKNOWN, 45);
        MethodSummary nonNull = summary(NullState.NON_NULL, 45);

        assertEquals(SuggestionType.STRENGTHEN_CONTRACT, rule.evaluate("demo.S#find()", nullable, high).orElseThrow().getSuggestionType());
        assertEquals(SuggestionType.STRENGTHEN_CONTRACT, rule.evaluate("demo.S#find()", unknown, high).orElseThrow().getSuggestionType());
        assertTrue(rule.evaluate("demo.S#find()", nonNull, high).isEmpty());
        assertTrue(rule.evaluate("demo.S#find()", nullable, low).isEmpty());
    }

    @Test
    void nullGuardAndBlastRadiusAndExternalAndRiskIsolationRulesEvaluateThresholds() {
        LinkedHashMap<String, LinkedHashSet<String>> outgoing = new LinkedHashMap<>();
        LinkedHashMap<String, LinkedHashSet<String>> incoming = new LinkedHashMap<>();
        LinkedHashSet<String> externals = new LinkedHashSet<>(List.of("ext#remote#call()"));
        outgoing.put("demo.S#hub()", new LinkedHashSet<>(List.of("d1", "d2", "d3", "d4", "d5", "d6")));
        incoming.put("demo.S#hub()", new LinkedHashSet<>(List.of("c1", "c2", "c3", "c4", "c5")));
        GlobalCallGraph graph = new GlobalCallGraph(outgoing, incoming, externals);

        MethodSummary summary = summary(NullState.NULL, 55);
        AdjustedRiskModel risk = new AdjustedRiskModel(55.0, 45.0, 75.0, RiskLevel.HIGH);

        assertTrue(new NullGuardRule().evaluate("demo.S#hub()", summary, risk).isPresent());
        assertTrue(new BlastRadiusRefactorRule().evaluate("demo.S#hub()", summary, risk).isPresent());
        assertTrue(new RiskIsolationRule(graph).evaluate("demo.S#hub()", summary, risk).isPresent());
        assertTrue(new ExternalValidationRule(graph).evaluate("ext#remote#call()", null, risk).isPresent());
        assertTrue(new ExternalValidationRule(graph).evaluate("demo.S#hub()", summary, risk).isEmpty());
    }

    @Test
    void defaultSuggestionEngineAcceptsCustomRules() {
        MethodModel m = MethodModel.builder().methodName("work").signature("work()").build();
        m.setMethodSummary(summary(NullState.NULL, 50));
        ProjectModel project = ProjectModel.builder().projectName("p")
                .addModule(ModuleModel.builder().moduleName("m")
                        .addPackage(PackageModel.builder().packageName("demo")
                                .addClass(ClassModel.builder().className("S").addMethod(m).build())
                                .build())
                        .build())
                .build();
        GlobalCallGraph graph = new GlobalCallGraph(new LinkedHashMap<>(), new LinkedHashMap<>(), new LinkedHashSet<>());
        Map<String, AdjustedRiskModel> risks = Map.of("demo.S#work()", new AdjustedRiskModel(50, 0, 50, RiskLevel.MEDIUM));

        DefaultSuggestionEngine engine = new DefaultSuggestionEngine(List.of(new ReturnContractRule()));
        List<Suggestion> results = engine.generate(project, risks, graph);
        assertEquals(1, results.size());
        assertEquals(SuggestionType.STRENGTHEN_CONTRACT, results.get(0).getSuggestionType());
    }

    private static MethodSummary summary(NullState returnState, int score) {
        return MethodSummary.builder()
                .returnNullability(returnState)
                .intrinsicRiskProfile(new RiskModel(score, RiskLevel.from(score)))
                .build();
    }
}
