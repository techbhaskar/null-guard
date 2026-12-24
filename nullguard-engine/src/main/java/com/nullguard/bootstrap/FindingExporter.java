package com.nullguard.bootstrap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nullguard.analysis.contract.ContractModel;
import com.nullguard.analysis.engine.NullAnalysisModel;
import com.nullguard.analysis.extractor.BasicInstructionExtractor;
import com.nullguard.analysis.ir.DereferenceInstruction;
import com.nullguard.analysis.lattice.NullState;
import com.nullguard.analysis.model.ArchitecturalHotspot;
import com.nullguard.core.model.*;
import com.nullguard.suggestions.model.Suggestion;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Builds a shared finding list and SARIF 2.1.0 without framework dependencies. */
public final class FindingExporter {
    public static final Map<String, String> RULES = Collections.unmodifiableMap(new TreeMap<>(Map.ofEntries(
            Map.entry("NG001", "Possible null dereference"), Map.entry("NG002", "Unchecked nullable parameter"),
            Map.entry("NG003", "Non-null return contract violation"), Map.entry("NG004", "Caller argument contract violation"),
            Map.entry("NG005", "Architectural hotspot"), Map.entry("NG101", "Add null guard"),
            Map.entry("NG006", "Local object lifecycle null field"),
            Map.entry("NG102", "Strengthen contract"), Map.entry("NG103", "Validate external return"),
            Map.entry("NG104", "Refactor high blast radius"), Map.entry("NG105", "Break risk chain"),
            Map.entry("NG201", "External or database call inside loop (N+1 risk)"),
            Map.entry("NG202", "Swallowed exception in empty catch block"),
            Map.entry("NG203", "Stateful mutable field in singleton bean"),
            Map.entry("NG204", "Architectural layer bypass (Controller to Repository)"),
            Map.entry("NG205", "Cyclic call dependency"),
            Map.entry("NG206", "Unclosed AutoCloseable resource"),
            Map.entry("NG301", "Undocumented nullable API response (OpenAPI drift)"),
            Map.entry("NG302", "Unvalidated request body input (OpenAPI drift)"),
            Map.entry("NG401", "API-reachable dependency vulnerability (CVE)"),
            Map.entry("NG402", "Code-reachable dependency vulnerability (CVE)"),
            Map.entry("NG403", "Unreachable dependency vulnerability (CVE)"))));
    public List<Finding> collect(ProjectModel project, List<ArchitecturalHotspot> hotspots, List<Suggestion> suggestions) {
        return collect(project, hotspots, suggestions, List.of());
    }
    public List<Finding> collect(ProjectModel project, List<ArchitecturalHotspot> hotspots, List<Suggestion> suggestions, List<Finding> additionalFindings) {
        List<Finding> findings = new ArrayList<>();
        Map<String, MethodModel> methods = new TreeMap<>();
        project.getModules().values().forEach(mod -> mod.getPackages().values().forEach(pkg ->
                pkg.getClasses().values().forEach(cls -> cls.getMethods().values().forEach(m -> methods.put(MethodIds.of(pkg, cls, m), m)))));
        methods.forEach((id, method) -> {
            method.getLifecycleIssues().forEach(i -> findings.add(new Finding(i.ruleId(), i.severity(), id, i.message(), at(method, i.line()))));
            method.getNullAnalysisModel().filter(NullAnalysisModel.class::isInstance).map(NullAnalysisModel.class::cast).ifPresent(model ->
                    method.getControlFlowModel().ifPresent(cfg -> {
                        for (var inst : new BasicInstructionExtractor().extract(cfg)) {
                            if (inst instanceof DereferenceInstruction d && com.nullguard.analysis.engine.ExpressionNullability.evaluate(
                                    d.variableName(), com.nullguard.analysis.engine.ExpressionNullability.atReceiver(
                                            cfg.getNodes().get(d.cfgNodeId()).getSourceCode(), d.variableName(), model.getInStates().getOrDefault(d.id(), Map.of())),
                                    com.nullguard.analysis.summary.MethodSummaryEngine.callReturns(method, methods)) != NullState.NON_NULL)
                                findings.add(new Finding("NG001", "warning", id, "Receiver '" + d.variableName() + "' may be null",
                                        atNode(method, cfg.getNodes().get(inst.cfgNodeId()), inst.lineNumber())));
                        }
                    }));
            method.getContractModel().filter(ContractModel.class::isInstance).map(ContractModel.class::cast).ifPresent(contract ->
                    contract.getIssues().forEach(i -> findings.add(new Finding(i.ruleId(), "warning", id, i.message(), at(method, i.line())))));
        });
        hotspots.forEach(h -> findings.add(new Finding("NG005", h.getSeverity().equals("CRITICAL") ? "error" : "warning",
                h.getMethodRef(), "Architectural hotspot: " + h.getSeverity()
                + " (impact score " + String.format(Locale.ROOT, "%.1f", h.getHotspotScore()) + ")",
                at(methods.get(h.getMethodRef()), 0))));
        suggestions.forEach(s -> {
            String rule = switch (s.getSuggestionType()) {
                case ADD_NULL_GUARD -> "NG101";
                case STRENGTHEN_CONTRACT -> "NG102";
                case VALIDATE_EXTERNAL_RETURN -> "NG103";
                case REFACTOR_HIGH_BLAST_RADIUS -> "NG104";
                case BREAK_RISK_CHAIN -> "NG105";
            };
            findings.add(new Finding(rule, "note", s.getMethodId(), s.getMessage(), at(methods.get(s.getMethodId()), 0)));
        });
        if (additionalFindings != null) {
            findings.addAll(additionalFindings);
        }
        return findings.stream().distinct().sorted(Comparator.comparing(Finding::methodId).thenComparing(Finding::ruleId)
                .thenComparingInt(f -> f.location() == null ? 0 : f.location().startLine()).thenComparing(Finding::message)).toList();
    }
    private static SourceLocation at(MethodModel method, int line) {
        if (method == null) return null;
        if (line > 0 && method.getControlFlowModel().isPresent()) {
            var node = method.getControlFlowModel().get().getNodes().values().stream().filter(n -> n.getLineNumber() == line && n.getSourceRange().isPresent()).findFirst();
            if (node.isPresent()) return atNode(method, node.get(), line);
        }
        return method.getSourceLocation().map(l -> line > 0 ? new SourceLocation(l.path(), line, 1, line, 1) : l).orElse(null);
    }
    private static SourceLocation atNode(MethodModel method, com.nullguard.core.cfg.ControlFlowNode node, int line) {
        if (node == null || node.getSourceRange().isEmpty())
            return method.getSourceLocation().map(l -> new SourceLocation(l.path(), line, 1, line, 1)).orElse(null);
        var span = node.getSourceRange().get();
        return method.getSourceLocation().map(l -> new SourceLocation(l.path(), span.startLine(), span.startColumn(), span.endLine(), span.endColumn())).orElse(null);
    }
    public static Map<String, Map<String, Object>> extractSourceSnippets(
            Path projectRoot, List<Path> sourceRoots, List<Finding> findings) {
        return extractSourceSnippets(projectRoot, sourceRoots, findings, null, null);
    }

    /**
     * Extracts deduplicated 5-line source code windows around findings, memory review sites,
     * and SAST findings so the dashboard can display offending code inline across all tabs.
     */
    public static Map<String, Map<String, Object>> extractSourceSnippets(
            Path projectRoot, List<Path> sourceRoots, List<Finding> findings,
            Map<String, Object> memoryInsights, Map<String, Object> sastSummary) {
        Map<String, Map<String, Object>> snippets = new LinkedHashMap<>();
        Map<String, List<String>> fileCache = new HashMap<>();
        List<Path> roots = new ArrayList<>();
        if (projectRoot != null) roots.add(projectRoot.toAbsolutePath().normalize());
        if (sourceRoots != null) {
            for (Path sr : sourceRoots) {
                if (sr != null) roots.add(sr.toAbsolutePath().normalize());
            }
        }
        // Extract memory and SAST snippets first so they are never crowded out on large repos
        if (memoryInsights != null && memoryInsights.get("reviewSites") instanceof List<?> sites) {
            for (Object item : sites) {
                if (snippets.size() >= 800) break;
                if (item instanceof Map<?, ?> map && map.get("location") instanceof String loc) {
                    int colon = loc.lastIndexOf(':');
                    if (colon > 0) {
                        try {
                            addSnippet(snippets, fileCache, roots, loc.substring(0, colon), Integer.parseInt(loc.substring(colon + 1)));
                        } catch (NumberFormatException ignored) {}
                    }
                }
            }
        }
        if (sastSummary != null && sastSummary.get("findings") instanceof List<?> sastFindings) {
            for (Object item : sastFindings) {
                if (snippets.size() >= 800) break;
                if (item instanceof Map<?, ?> map && map.get("path") instanceof String path && map.get("line") instanceof Number line) {
                    addSnippet(snippets, fileCache, roots, path, line.intValue());
                }
            }
        }
        for (Finding f : findings) {
            if (snippets.size() >= 800) break;
            SourceLocation loc = f.location();
            if (loc != null) addSnippet(snippets, fileCache, roots, loc.path(), loc.startLine());
        }
        return snippets;
    }

    private static void addSnippet(Map<String, Map<String, Object>> snippets,
                                   Map<String, List<String>> fileCache,
                                   List<Path> roots,
                                   String path,
                                   int startLine) {
        if (path == null || path.isBlank() || startLine <= 0) return;
        String key = path + ":" + startLine;
        if (snippets.containsKey(key)) return;
        List<String> lines = fileCache.computeIfAbsent(path, p -> readSourceLines(roots, p));
        if (lines.isEmpty() || startLine > lines.size()) return;
        int from = Math.max(1, startLine - 2);
        int to = Math.min(lines.size(), startLine + 2);
        List<String> window = new ArrayList<>(to - from + 1);
        for (int ln = from; ln <= to; ln++) {
            String text = lines.get(ln - 1);
            window.add(text.length() > 220 ? text.substring(0, 220) + "…" : text);
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("startLine", from);
        entry.put("highlightLine", startLine);
        entry.put("lines", window);
        snippets.put(key, entry);
    }

    private static List<String> readSourceLines(List<Path> roots, String relativePath) {
        String normalized = relativePath.replace('\\', '/');
        for (Path root : roots) {
            Path candidate = root.resolve(normalized).normalize();
            if (candidate.startsWith(root) && Files.isRegularFile(candidate)) {
                try {
                    return Files.readAllLines(candidate, StandardCharsets.UTF_8);
                } catch (IOException unreadable) {
                    return List.of();
                }
            }
        }
        return List.of();
    }

    public String sarif(List<Finding> findings, Path root) {
        List<Object> rules = RULES.entrySet().stream().map(e -> (Object) Map.of("id", e.getKey(), "name", e.getValue().replace(" ", ""),
                "shortDescription", Map.of("text", e.getValue()))).toList();
        List<Object> results = new ArrayList<>();
        for (Finding finding : findings) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ruleId", finding.ruleId());
            result.put("level", finding.severity());
            result.put("message", Map.of("text", finding.message()));
            result.put("properties", Map.of("methodId", finding.methodId()));
            SourceLocation location = finding.location();
            if (location != null) {
                try {
                    String uri = new java.net.URI(null, null, location.path(), null).toASCIIString();
                    Map<String, Object> region = new LinkedHashMap<>();
                    region.put("startLine", location.startLine()); region.put("startColumn", location.startColumn());
                    region.put("endLine", location.endLine());
                    if (location.endColumn() > location.startColumn() || location.endLine() > location.startLine()) region.put("endColumn", location.endColumn() + 1);
                    result.put("locations", List.of(Map.of("physicalLocation", Map.of("artifactLocation", Map.of("uri", uri, "uriBaseId", "SOURCE_ROOT"), "region", region))));
                } catch (java.net.URISyntaxException invalidPath) { throw new IllegalArgumentException(invalidPath); }
            }
            results.add(result);
        }
        String base = root.toAbsolutePath().normalize().toUri().toASCIIString();
        if (!base.endsWith("/")) base += "/";
        var run = Map.of("tool", Map.of("driver", Map.of("name", "NullGuard", "version", "2.0.0", "rules", rules)),
                "originalUriBaseIds", Map.of("SOURCE_ROOT", Map.of("uri", base)), "columnKind", "utf16CodeUnits", "results", results);
        try { return new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(Map.of(
                "$schema", "https://docs.oasis-open.org/sarif/sarif/v2.1.0/os/schemas/sarif-schema-2.1.0.json", "version", "2.1.0", "runs", List.of(run))); }
        catch (java.io.IOException failure) { throw new IllegalStateException("Cannot serialize SARIF", failure); }
    }
}
