package com.nullguard.callgraph.builder;

import com.nullguard.callgraph.model.GlobalCallGraph;
import com.nullguard.core.model.ProjectModel;
import com.nullguard.core.parser.JavaParserAstParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class GetterCallEdgeRetentionTest {

    @Test
    void retainsResolvedProjectServiceCallsNamedGetOrIs(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("UserService.java"), """
                package demo;
                public class UserService {
                    public String getUserById(String id) {
                        return id == null ? null : id.trim();
                    }
                    public boolean isAuthorized(String id) {
                        return id != null;
                    }
                }
                """);
        Files.writeString(dir.resolve("UserController.java"), """
                package demo;
                public class UserController {
                    private final UserService userService = new UserService();
                    public String handle(String id) {
                        if (!userService.isAuthorized(id)) return "";
                        return userService.getUserById(id);
                    }
                }
                """);

        ProjectModel project = new JavaParserAstParser().parse(dir);
        GlobalCallGraph graph = new BasicCallGraphBuilder().build(project);
        Set<String> callees = graph.getCallees("demo.UserController#handle(String)");

        assertTrue(callees.contains("demo.UserService#getUserById(String)"),
                "Resolved project call getUserById must not be dropped");
        assertTrue(callees.contains("demo.UserService#isAuthorized(String)"),
                "Resolved project call isAuthorized must not be dropped");
    }
}
