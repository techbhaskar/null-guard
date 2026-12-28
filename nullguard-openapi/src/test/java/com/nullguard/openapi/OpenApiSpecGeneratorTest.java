package com.nullguard.openapi;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nullguard.analysis.lattice.NullState;
import com.nullguard.analysis.model.ApiEndpointModel;
import com.nullguard.analysis.risk.RiskModel;
import com.nullguard.analysis.summary.MethodSummary;
import com.nullguard.core.model.*;
import com.nullguard.core.risk.RiskLevel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class OpenApiSpecGeneratorTest {
    private static ApiEndpointModel route(String id, String verb, String path) {
        return new ApiEndpointModel(id, verb, path, List.of());
    }

    private static ProjectModel project(MethodModel... methods) {
        var controller = ClassModel.builder().className("Orders").addAnnotation("RestController");
        for (var method : methods) controller.addMethod(method);
        var pkg = PackageModel.builder().packageName("shop").addClass(controller.build())
                .addClass(ClassModel.builder().className("Store").addAnnotation("Repository").build())
                .build();
        return ProjectModel.builder().projectName("Shop")
                .addModule(ModuleModel.builder().moduleName("app").addPackage(pkg).build()).build();
    }

    private static JsonNode paths(ProjectModel project, ApiEndpointModel... endpoints) {
        JsonNode spec = new ObjectMapper().valueToTree(
                OpenApiSpecGenerator.generate(project, List.of(endpoints), Map.of()));
        return spec.get("paths");
    }

    @Test void derivesNamesAndRequiredPathParametersWithoutMethodMetadata() {
        var lookup = route("shop.Orders#get(java.lang.String)", "Get", "orders/{id}");
        lookup.setApiRiskScore(12.345);
        var paths = paths(project(), lookup, route("Orders#ping()", "HEAD", ""),
                route("health", "GET", null));
        var operation = paths.path("/orders/{id}").path("get");
        assertEquals("Orders.get", operation.path("summary").asText());
        assertEquals(12.35, operation.path("x-nullguard-risk-score").asDouble());
        var id = operation.at("/parameters/0");
        assertEquals("id", id.path("name").asText());
        assertEquals("path", id.path("in").asText());
        assertTrue(id.path("required").asBoolean());
        assertEquals("string", id.at("/schema/type").asText());
        assertEquals("Orders.ping", paths.path("/").at("/head/summary").asText());
        assertFalse(paths.path("/").at("/head/responses/200").has("content"));
        assertEquals("Controller.health", paths.path("/").at("/get/summary").asText());
    }

    @Test void rejectsUnsupportedVerbsAndDuplicateNormalizedRoutes() {
        var invalid = assertThrows(IllegalArgumentException.class,
                () -> paths(project(), route("read", "FETCH", "/orders")));
        assertTrue(invalid.getMessage().contains("FETCH"));
        var conflict = assertThrows(IllegalArgumentException.class, () -> paths(project(),
                route("read", "GET", "orders"), route("other", "get", "/orders")));
        assertTrue(conflict.getMessage().contains("get /orders"));
    }

    private static ParameterModel parameter(String name, String type) {
        return new ParameterModel(name, false, true, false, type, "", name, true, false);
    }

    @Test void infersPathAndQueryParametersWithoutExposingFrameworkObjectsOrRepositorySchemas() {
        var method = MethodModel.builder().methodName("update").signature("update()")
                .parameters(List.of(parameter("user", "java.security.Principal"),
                        parameter("id", "java.util.UUID"), parameter("limit", "int")))
                .responseStatus(202).returnType("CompletableFuture<ResponseEntity<Store>>").build();
        var op = paths(project(method), route("shop.Orders#update()", "PATCH", "/{id}"))
                .path("/{id}").path("patch");
        assertEquals(2, op.path("parameters").size());
        assertEquals("path", op.at("/parameters/0/in").asText());
        assertEquals("uuid", op.at("/parameters/0/schema/format").asText());
        assertEquals("query", op.at("/parameters/1/in").asText());
        assertEquals("int32", op.at("/parameters/1/schema/format").asText());
        var response = op.at("/responses/202");
        assertEquals("Accepted", response.path("description").asText());
        assertEquals("Store", response.at("/content/application~1json/schema/x-java-type").asText());
    }

    @Test void mapsNestedContainersAndOmitsContentForBodylessResponses() {
        var error = MethodModel.builder().methodName("error").signature("error()")
                .returnType("Map<List<String>, Set<LocalDate[]>>").responseStatus(400).build();
        var cached = MethodModel.builder().methodName("cached").signature("cached()")
                .returnType("String").responseStatus(304).build();
        var paths = paths(project(error, cached), route("shop.Orders#error()", "POST", "/error"),
                route("shop.Orders#cached()", "GET", "/cached"));
        var response = paths.path("/error").at("/post/responses/400");
        assertEquals("Bad Request", response.path("description").asText());
        var schema = response.at("/content/application~1json/schema/additionalProperties");
        assertEquals("array", schema.path("type").asText());
        assertEquals("date", schema.at("/items/items/format").asText());
        var noBody = paths.path("/cached").at("/get/responses/304");
        assertEquals("HTTP 304", noBody.path("description").asText());
        assertFalse(noBody.has("content"));
    }

    @Test void flagsOnlyUnvalidatedBodiesAndUnexpectedNullReturns() {
        var location = new SourceLocation("Orders.java", 8, 1, 10, 2);
        var method = MethodModel.builder().methodName("save").signature("save()")
                .sourceLocation(location).returnType("String").nonNullReturn(true)
                .parameters(List.of(new ParameterModel("input", false, true, false, "Order", "body", "input", true, false)))
                .build();
        var safe = MethodModel.builder().methodName("check").signature("check()")
                .sourceLocation(location).returnType("Optional<String>")
                .parameters(List.of(new ParameterModel("input", false, true, false, "Order", "body", "input", true, true)))
                .build();
        var summary = MethodSummary.builder().returnNullability(NullState.NULL)
                .intrinsicRiskProfile(new RiskModel(0, RiskLevel.LOW)).build();
        method.setMethodSummary(summary);
        safe.setMethodSummary(summary);
        var findings = OpenApiSpecGenerator.collectContractDriftFindings(project(method, safe), List.of(
                route("shop.Orders#save()", "POST", "/save"), route("shop.Orders#check()", "POST", "/check"),
                route("unknown", "GET", "/missing")));
        assertEquals(List.of("NG301", "NG302"), findings.stream().map(Finding::ruleId).sorted().toList());
        for (var finding : findings) {
            assertEquals("shop.Orders#save()", finding.methodId());
            assertEquals(location, finding.location());
        }
    }
}
