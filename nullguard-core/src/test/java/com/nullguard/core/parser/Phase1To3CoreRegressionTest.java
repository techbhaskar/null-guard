package com.nullguard.core.parser;

import com.nullguard.core.cfg.ControlFlowEdge;
import com.nullguard.core.cfg.ControlFlowModel;
import com.nullguard.core.model.MethodModel;
import com.nullguard.core.model.ProjectModel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class Phase1To3CoreRegressionTest {

    @Test
    void parsesNonLiteralSpringRouteAndExtendedResponseStatusWithoutCrashing(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("Routes.java"), """
                package demo;
                public final class Routes {
                    public static final String USERS = "/users";
                }
                """);
        Files.writeString(dir.resolve("UserController.java"), """
                package demo;
                @interface GetMapping { String value() default ""; }
                @interface ResponseStatus { String value() default ""; }
                public class UserController {
                    @GetMapping(Routes.USERS)
                    @ResponseStatus("TOO_MANY_REQUESTS")
                    public String list() {
                        return "ok";
                    }
                }
                """);

        ProjectModel project = new JavaParserAstParser().parse(dir);
        Map<String, MethodModel> methods = project.indexMethods();
        MethodModel list = methods.get("demo.UserController#list()");
        assertNotNull(list);
        assertEquals(429, list.getResponseStatus());
        assertEquals(java.util.List.of(""), list.getHttpPaths());
    }

    @Test
    void arrowSwitchCasesDoNotFallThroughInCfg(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("SwitchDemo.java"), """
                package demo;
                public class SwitchDemo {
                    public int classify(int code) {
                        int out = 0;
                        switch (code) {
                            case 1 -> out = 10;
                            case 2 -> out = 20;
                            default -> out = 30;
                        }
                        return out;
                    }
                }
                """);

        ProjectModel project = new JavaParserAstParser().parse(dir);
        MethodModel classify = project.indexMethods().get("demo.SwitchDemo#classify(int)");
        assertNotNull(classify);
        ControlFlowModel cfg = classify.getControlFlowModel().orElseThrow();
        String case1 = cfg.getNodes().values().stream()
                .filter(n -> n.getSourceCode().contains("out = 10"))
                .findFirst().orElseThrow().getId();
        String case2 = cfg.getNodes().values().stream()
                .filter(n -> n.getSourceCode().contains("out = 20"))
                .findFirst().orElseThrow().getId();

        boolean fallsThrough = cfg.getEdges().stream()
                .anyMatch(e -> e.getFromNodeId().equals(case1) && e.getToNodeId().equals(case2));
        assertFalse(fallsThrough, "Arrow switch case 1 must not fall through into case 2");
    }

    @Test
    void sourceExpressionsParsesJava21BlockSyntax() {
        var block = SourceExpressions.parseBlock("""
                {
                    if (obj instanceof String s) {
                        int n = switch (s.length()) {
                            case 0 -> 1;
                            default -> 2;
                        };
                    }
                }
                """);
        assertEquals(1, block.getStatements().size());
    }
}
