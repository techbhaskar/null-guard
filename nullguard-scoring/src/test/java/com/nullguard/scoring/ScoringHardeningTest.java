package com.nullguard.scoring;

import com.nullguard.analysis.lattice.NullState;
import com.nullguard.analysis.risk.RiskModel;
import com.nullguard.analysis.summary.MethodSummary;
import com.nullguard.callgraph.model.GlobalCallGraph;
import com.nullguard.core.model.*;
import com.nullguard.core.risk.RiskLevel;
import com.nullguard.scoring.config.ScoringConfig;
import com.nullguard.scoring.model.AdjustedRiskModel;
import com.nullguard.scoring.model.ProjectRiskSummary;
import com.nullguard.scoring.propagation.FixpointRiskPropagationEngine;
import com.nullguard.scoring.scoring.DefaultStabilityScorer;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ScoringHardeningTest {

    @Test
    void fixpointPropagationWorksUnderCommaDecimalLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.GERMANY);

            MethodModel risky = MethodModel.builder().methodName("risky").signature("risky()").build();
            risky.setMethodSummary(MethodSummary.builder()
                    .returnNullability(NullState.NULL)
                    .intrinsicRiskProfile(new RiskModel(45, RiskLevel.MEDIUM))
                    .build());
            MethodModel caller = MethodModel.builder().methodName("caller").signature("caller()").build();
            caller.setMethodSummary(MethodSummary.builder()
                    .returnNullability(NullState.NON_NULL)
                    .intrinsicRiskProfile(new RiskModel(0, RiskLevel.LOW))
                    .build());

            ProjectModel project = ProjectModel.builder()
                    .projectName("locale-test")
                    .addModule(ModuleModel.builder().moduleName("m")
                            .addPackage(PackageModel.builder().packageName("demo")
                                    .addClass(ClassModel.builder().className("A")
                                            .addMethod(risky)
                                            .addMethod(caller)
                                            .build())
                                    .build())
                            .build())
                    .build();

            LinkedHashMap<String, LinkedHashSet<String>> outgoing = new LinkedHashMap<>();
            LinkedHashMap<String, LinkedHashSet<String>> incoming = new LinkedHashMap<>();
            outgoing.put("demo.A#caller()", new LinkedHashSet<>(List.of("demo.A#risky()")));
            outgoing.put("demo.A#risky()", new LinkedHashSet<>());
            incoming.put("demo.A#risky()", new LinkedHashSet<>(List.of("demo.A#caller()")));
            incoming.put("demo.A#caller()", new LinkedHashSet<>());
            GlobalCallGraph graph = new GlobalCallGraph(outgoing, incoming, new LinkedHashSet<>());

            FixpointRiskPropagationEngine engine = new FixpointRiskPropagationEngine();
            Map<String, AdjustedRiskModel> result = engine.propagate(project, graph, ScoringConfig.builder().build());

            assertTrue(result.get("demo.A#caller()").getPropagatedRisk() > 0.0);
            assertFalse(engine.getRiskContributors().get("demo.A#caller()").isEmpty());
        } finally {
            Locale.setDefault(original);
        }
    }

    @Test
    void stabilityScorerExcludesExternalNodesFromProjectDenominator() {
        LinkedHashMap<String, LinkedHashSet<String>> outgoing = new LinkedHashMap<>();
        LinkedHashMap<String, LinkedHashSet<String>> incoming = new LinkedHashMap<>();
        LinkedHashSet<String> externals = new LinkedHashSet<>(List.of("ext#java.lang.String#trim()", "ext#java.util.Objects#toString()"));
        outgoing.put("demo.A#run()", new LinkedHashSet<>(externals));
        GlobalCallGraph graph = new GlobalCallGraph(outgoing, incoming, externals);

        Map<String, AdjustedRiskModel> models = new LinkedHashMap<>();
        models.put("demo.A#run()", new AdjustedRiskModel(60.0, 0.0, 60.0, RiskLevel.HIGH));
        models.put("ext#java.lang.String#trim()", new AdjustedRiskModel(0.0, 0.0, 0.0, RiskLevel.LOW));
        models.put("ext#java.util.Objects#toString()", new AdjustedRiskModel(0.0, 0.0, 0.0, RiskLevel.LOW));

        ProjectRiskSummary summary = new DefaultStabilityScorer().score(models, graph, ScoringConfig.builder().build());
        assertEquals(1, summary.getTotalMethods());
        assertEquals(2, summary.getTotalExternalMethods());
        assertEquals(60.0, summary.getAverageRisk(), 1e-6);
        assertEquals(40.0, summary.getStabilityIndex(), 1e-6);
    }
}
