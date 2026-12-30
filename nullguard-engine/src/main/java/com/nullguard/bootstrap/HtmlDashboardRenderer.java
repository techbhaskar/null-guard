package com.nullguard.bootstrap;

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Renders the self-contained, 100% offline, CSP-safe interactive HTML dashboard from a
 * {@link FinalAnalysisResult}. Shared across Maven, Gradle, and the standalone CLI.
 */
public final class HtmlDashboardRenderer {

    private static final String CSS = loadResource("/dashboard/dashboard.css");
    private static final String JS = loadResource("/dashboard/dashboard.js");

    private HtmlDashboardRenderer() {}

    /** Builds the dashboard in memory. Prefer {@link #write} for real projects. */
    public static String render(FinalAnalysisResult result, String timestamp, String ignoredJson, String projectName) {
        StringWriter out = new StringWriter();
        try {
            write(out, result, timestamp, projectName);
        } catch (IOException impossible) {
            throw new UncheckedIOException(impossible);
        }
        return out.toString();
    }

    /** Streams the dashboard to {@code file} without materialising the report as a String. */
    public static void write(Path file, FinalAnalysisResult result, String timestamp, String projectName)
            throws IOException {
        com.nullguard.openapi.SwaggerUiReport.write(
                file.toAbsolutePath().getParent(), result.getVisualizations().getOpenApiSpec());
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            write(out, result, timestamp, projectName);
        }
    }

    /**
     * Streams the dashboard. The report is embedded exactly once inside a single script block
     * as script-safe JSON, followed by the externalized dashboard controller script.
     */
    public static void write(Writer out, FinalAnalysisResult result, String timestamp, String projectName)
            throws IOException {
        String safeProject = sanitize(projectName == null || projectName.isBlank() ? "Java Service" : projectName);
        String safeTimestamp = sanitize(timestamp == null ? "" : timestamp);

        StringBuilder cycleSection = new StringBuilder();
        if (!result.getCycleWarnings().isEmpty()) {
            cycleSection.append("<div class=\"alert-banner alert-warning\" role=\"alert\">")
                    .append("<div class=\"alert-title\">Call Graph Cycle Detected (Handled Safely by Fixpoint Engine)</div>")
                    .append("<ul class=\"alert-list\">");
            for (String w : result.getCycleWarnings()) {
                cycleSection.append("<li><code>").append(sanitize(w)).append("</code></li>");
            }
            cycleSection.append("</ul></div>\n");
        }

        out.write("<!DOCTYPE html>\n<html lang=\"en\" data-theme=\"dark\">\n<head>\n");
        out.write("<meta charset=\"UTF-8\">\n");
        out.write("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n");
        out.write("<meta name=\"referrer\" content=\"no-referrer\">\n");
        out.write("<title>NullGuard Intelligence — " + safeProject + "</title>\n");
        out.write("<style>\n");
        out.write(CSS);
        out.write("\n</style>\n</head>\n<body>\n");
        out.write("""
            <a class="skip-link" href="#dashboard-workspace">Skip to dashboard content</a>
            """);
        out.write("""
            <div class="sidebar-backdrop" id="sidebarBackdrop" data-action="close-menu"></div>
            <aside class="sidebar" aria-label="Dashboard navigation">
              <div class="brand">
                <div class="brand-logo" aria-hidden="true">NG</div>
                <div>
                  <div class="brand-title">NullGuard</div>
                  <div class="brand-sub">Static Intelligence v2.0.1</div>
                </div>
              </div>

              <div class="nav-group-label">Executive &amp; Findings</div>
              <nav class="nav" role="tablist" aria-orientation="vertical">
                <button type="button" role="tab" aria-selected="true" data-nav="overview" class="nav-item active" id="nav-overview">
                  <span>Overview</span>
                  <span class="nav-count" id="cnt-overview">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="quality" class="nav-item" id="nav-quality">
                  <span>Code Quality &amp; Arch</span>
                  <span class="nav-count" id="cnt-quality">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="qualityfixes" class="nav-item" id="nav-qualityfixes">
                  <span>Code Quality &amp; Fixes</span>
                  <span class="nav-count" id="cnt-qualityfixes">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="cves" class="nav-item" id="nav-cves">
                  <span>Reachable CVEs</span>
                  <span class="nav-count" id="cnt-cves">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="sast" class="nav-item" id="nav-sast">
                  <span>SAST Scan</span>
                  <span class="nav-count" id="cnt-sast">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="memory" class="nav-item" id="nav-memory">
                  <span>Memory &amp; retention</span>
                  <span class="nav-count" id="cnt-memory">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="coverage" class="nav-item" id="nav-coverage">
                  <span>JaCoCo Coverage</span>
                  <span class="nav-count" id="cnt-coverage">0</span>
                </button>
              </nav>

              <div class="nav-group-label">API &amp; Contracts</div>
              <nav class="nav" role="tablist" aria-orientation="vertical">
                <button type="button" role="tab" aria-selected="false" data-nav="swagger" class="nav-item" id="nav-swagger">
                  <span>Swagger / OpenAPI</span>
                  <span class="nav-count" id="cnt-swagger">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="apis" class="nav-item" id="nav-apis">
                  <span>API Flow Mapping</span>
                  <span class="nav-count" id="cnt-apis">0</span>
                </button>
              </nav>

              <div class="nav-group-label">Deep Graph Analysis</div>
              <nav class="nav" role="tablist" aria-orientation="vertical">
                <button type="button" role="tab" aria-selected="false" data-nav="hotspots" class="nav-item" id="nav-hotspots">
                  <span>Architectural Hotspots</span>
                  <span class="nav-count" id="cnt-hotspots">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="explorer" class="nav-item" id="nav-explorer">
                  <span>Method Explorer</span>
                  <span class="nav-count" id="cnt-explorer">0</span>
                </button>
                <button type="button" role="tab" aria-selected="false" data-nav="raw" class="nav-item" id="nav-raw">
                  <span>JSON Telemetry</span>
                  <span class="nav-count">JSON</span>
                </button>
              </nav>

              <div class="sidebar-footer">
                <div class="project-pill">
                  <div style="font-size:0.68rem;text-transform:uppercase;color:var(--text-muted);margin-bottom:2px;">Analyzed Target</div>
                  <div style="color:var(--text-main);font-weight:600;">%s</div>
                </div>
                <div>Run ID: <span class="mono">%s</span></div>
              </div>
            </aside>

            <main class="main">
              <header class="topbar">
                <div class="topbar-left">
                  <button type="button" class="btn btn-ghost menu-btn" data-action="menu" aria-label="Toggle navigation">Menu</button>
                  <div>
                    <h1 id="pageTitle" class="page-title">Overview</h1>
                    <div id="pageSub" class="page-subtitle">Unified null-safety, architecture reliability, OpenAPI 3.0 contracts, SAST, and reachable CVE posture</div>
                  </div>
                </div>
                <div class="topbar-actions">
                  <input type="search" id="gSearch" class="search-bar" aria-label="Filter active tab" placeholder="Filter active tab (method, path, rule, CVE)...">
                  <button type="button" class="btn btn-ghost" data-action="theme" id="themeBtn" aria-pressed="false" title="Switch Light / Dark Theme">Light Theme</button>
                  <button type="button" class="btn btn-ghost" data-action="print" title="Print or Save as PDF">Print / PDF</button>
                  <a class="btn btn-ghost" href="nullguard-openapi.json" download="nullguard-openapi.json">OpenAPI JSON</a>
                  <a class="btn" id="fullReportJson" href="nullguard-report-latest.json" download="nullguard-report-latest.json">Full Report JSON</a>
                  <a class="btn btn-ghost" href="nullguard-history.html">Run History</a>
                </div>
              </header>

              <div class="workspace" id="dashboard-workspace" tabindex="-1">
                <section id="overview" class="content active" role="tabpanel">
                  %s
                  <div id="gateBanner"></div>
                  <div class="card" id="fixFirstCard" style="display:none;"></div>
                  <div class="pillars-grid" id="pillarsGrid"></div>
                  <div class="charts-grid" id="executiveCharts"></div>
                  <div class="card" id="topClassesCard" style="display:none;"></div>
                  <div class="kpi-grid" id="summaryGrid"></div>
                  <div class="card" id="analysisCompleteness"></div>

                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">All Actionable Findings (NG0xx – NG4xx)</h3>
                        <p class="card-subtitle">Source-linked static findings across Null-Safety, Reliability/Architecture, OpenAPI Contract Drift, and Reachable CVEs</p>
                      </div>
                      <div class="card-actions">
                        <div class="filter-pills" id="findingFilterPills">
                          <button type="button" class="pill active" aria-pressed="true" data-filter-group="finding" data-filter-val="ALL">All</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="finding" data-filter-val="NULL">Null-Safety (NG0xx)</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="finding" data-filter-val="ARCH">Architecture (NG2xx)</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="finding" data-filter-val="OAS">OpenAPI Drift (NG3xx)</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="finding" data-filter-val="CVE">Reachable CVEs (NG4xx)</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="finding" data-filter-val="SUGG">Remediation (NG1xx)</button>
                        </div>
                        <div class="filter-pills" id="findingSeverityPills">
                          <button type="button" class="pill active" aria-pressed="true" data-filter-group="findingSev" data-filter-val="ALL">All Severities</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="findingSev" data-filter-val="ERROR">Critical / Error</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="findingSev" data-filter-val="WARNING">Warning / High</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="findingSev" data-filter-val="NOTE">Note / Low</button>
                        </div>
                        <button type="button" class="btn btn-ghost btn-xs" data-export="findings">Export CSV</button>
                      </div>
                    </div>
                    <div class="table-wrap"><table id="allFindingsTable"></table></div>
                    <div class="pager-bar" id="findingsPager"></div>
                  </div>

                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Prioritized Remediation Suggestions</h3>
                        <p class="card-subtitle">Ranked by downstream blast-radius reduction and fixpoint risk containment</p>
                      </div>
                    </div>
                    <div class="table-wrap"><table id="sTable"></table></div>
                  </div>
                </section>

                <section id="memory" class="content" role="tabpanel">
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Memory &amp; retention</h3>
                        <p class="card-subtitle">Source analysis · Heap used: unmeasured · GC activity: unmeasured · Confirmed leaks: unmeasured. Source sites are not live object counts or allocation rates; runtime profiling is required to confirm leaks and retained bytes.</p>
                      </div>
                    </div>
                  </div>
                  <div class="card" id="memoryVisual"></div>
                  <div class="card"><div class="card-header"><h3 class="card-title">Retention review map</h3></div><div id="memoryMap"></div></div>
                  <div class="card"><div class="card-header"><h3 class="card-title">Source locations &amp; review guidance</h3></div><div class="table-wrap"><table id="memoryTable"></table></div></div>
                </section>

                <section id="coverage" class="content" role="tabpanel">
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">JaCoCo Coverage</h3>
                        <p id="coverageStatus" class="card-subtitle"></p>
                      </div>
                    </div>
                    <div class="kpi-grid" id="coverageTotals"></div>
                    <div class="table-wrap"><table id="coverageTable"></table></div>
                  </div>
                </section>

                <section id="qualityfixes" class="content" role="tabpanel">
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Code Quality &amp; Fixes</h3>
                        <p class="card-subtitle">Categorized remediation checklist for NullGuard and SpotBugs findings. These are review suggestions, not SonarQube results or applied fixes.</p>
                      </div>
                      <div class="card-actions">
                        <div class="filter-pills" id="fixCategoryPills">
                          <button type="button" class="pill active" aria-pressed="true" data-filter-group="fixCat" data-filter-val="ALL">All Categories</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="fixCat" data-filter-val="Security">Security</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="fixCat" data-filter-val="Reliability">Reliability</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="fixCat" data-filter-val="Maintainability">Maintainability</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="fixCat" data-filter-val="Bug">Bug</button>
                        </div>
                        <button type="button" class="btn btn-ghost btn-xs" data-export="fixes">Export CSV</button>
                      </div>
                    </div>
                    <div class="kpi-grid" id="fixCounts"></div>
                    <div class="table-wrap"><table id="fixTable"></table></div>
                    <div class="pager-bar" id="fixesPager"></div>
                  </div>
                </section>

                <section id="quality" class="content" role="tabpanel">
                  <div class="kpi-grid" id="qualityGrid"></div>
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Architecture, Reliability &amp; Contract Drift (NG201–NG206, NG301–NG302)</h3>
                        <p class="card-subtitle">Detects N+1 loop calls, swallowed exceptions, stateful singletons, layer bypasses, cycles, unclosed resources, and OpenAPI drift</p>
                      </div>
                      <div class="filter-pills" id="qualityFilterPills">
                        <button type="button" class="pill active" aria-pressed="true" data-filter-group="quality" data-filter-val="ALL">All Rules</button>
                        <button type="button" class="pill" aria-pressed="false" data-filter-group="quality" data-filter-val="NG201">NG201 Loop I/O</button>
                        <button type="button" class="pill" aria-pressed="false" data-filter-group="quality" data-filter-val="NG202">NG202 Empty Catch</button>
                        <button type="button" class="pill" aria-pressed="false" data-filter-group="quality" data-filter-val="NG203">NG203 Stateful Bean</button>
                        <button type="button" class="pill" aria-pressed="false" data-filter-group="quality" data-filter-val="NG204">NG204 Layer Bypass</button>
                        <button type="button" class="pill" aria-pressed="false" data-filter-group="quality" data-filter-val="NG205">NG205 Call Cycle</button>
                        <button type="button" class="pill" aria-pressed="false" data-filter-group="quality" data-filter-val="NG206">NG206 Resource Leak</button>
                        <button type="button" class="pill" aria-pressed="false" data-filter-group="quality" data-filter-val="NG3">NG301/302 OpenAPI Drift</button>
                      </div>
                    </div>
                    <div class="table-wrap"><table id="qualityTable"></table></div>
                  </div>
                </section>

                <section id="cves" class="content" role="tabpanel">
                  <div class="kpi-grid" id="cveGrid"></div>
                  <div class="card" id="cveScanStatus"></div>
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">3-Tier Call-Graph Reachable Vulnerability Scanner (NG401–NG403)</h3>
                        <p class="card-subtitle">Static call-path evidence helps prioritize dependency advisories; reachability does not prove exploitability.</p>
                      </div>
                      <div class="card-actions">
                        <div class="filter-pills" id="cveFilterPills">
                          <button type="button" class="pill active" aria-pressed="true" data-filter-group="cve" data-filter-val="ALL">All CVEs</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="cve" data-filter-val="API_REACHABLE">NG401 API-Reachable</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="cve" data-filter-val="CODE_REACHABLE">NG402 Code-Reachable</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="cve" data-filter-val="UNREACHABLE">NG403 Unreachable</button>
                        </div>
                        <button type="button" class="btn btn-ghost btn-xs" data-export="cves">Export CSV</button>
                      </div>
                    </div>
                    <div class="table-wrap"><table id="cveTable"></table></div>
                  </div>
                </section>

                <section id="sast" class="content" role="tabpanel">
                  <div class="kpi-grid" id="sastGrid"></div>
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">SpotBugs + FindSecBugs Static Application Security Testing</h3>
                        <p class="card-subtitle">Bytecode-based security findings. Review each result; a clean scan is not proof of security.</p>
                      </div>
                    </div>
                    <div id="sastStatus" class="card-subtitle" style="margin-bottom:0.85rem;"></div>
                    <div class="table-wrap"><table id="sastTable"></table></div>
                  </div>
                </section>

                <section id="swagger" class="content" role="tabpanel">
                  <div class="card" id="swaggerHeader"></div>
                  <div id="swaggerPaths"></div>
                  <div class="card" id="swaggerSchemas"></div>
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Interactive Swagger UI</h3>
                        <p class="card-subtitle">Live requests are disabled unless explicitly enabled in OpenAPI configuration.</p>
                      </div>
                      <a class="btn btn-ghost btn-xs" href="nullguard-swagger.html" target="_blank" rel="noopener">Open Standalone Swagger UI</a>
                    </div>
                    <details>
                      <summary style="cursor:pointer;font-size:0.82rem;color:var(--primary);font-weight:600;">Load embedded Swagger UI frame</summary>
                      <iframe title="NullGuard Swagger UI" src="nullguard-swagger.html" loading="lazy" style="width:100%%;height:720px;border:1px solid var(--border);border-radius:8px;margin-top:0.75rem;background:white"></iframe>
                    </details>
                  </div>
                </section>

                <section id="apis" class="content" role="tabpanel">
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Downstream API Breach &amp; Blast-Radius Chains</h3>
                        <p class="card-subtitle">Traces every controller endpoint through service, client, and repository call paths</p>
                      </div>
                    </div>
                    <div class="table-wrap"><table id="apiTable"></table></div>
                  </div>
                </section>

                <section id="hotspots" class="content" role="tabpanel">
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Critical Architectural Hotspots (NG005)</h3>
                        <p class="card-subtitle">High-fan-in methods that amplify failure across multiple callers and REST endpoints</p>
                      </div>
                    </div>
                    <div class="table-wrap"><table id="hsTable"></table></div>
                    <div class="pager-bar" id="hotspotsPager"></div>
                  </div>
                </section>

                <section id="explorer" class="content" role="tabpanel">
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Method Risk &amp; Contract Explorer</h3>
                        <p class="card-subtitle">Inspect intrinsic vs. propagated risk scores, nullability contracts, and API blast radius per method</p>
                      </div>
                      <div class="card-actions">
                        <div class="filter-pills" id="methodFilterPills">
                          <button type="button" class="pill active" aria-pressed="true" data-filter-group="methodLevel" data-filter-val="ALL">All Levels</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="methodLevel" data-filter-val="CRITICAL">Critical</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="methodLevel" data-filter-val="HIGH">High</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="methodLevel" data-filter-val="MEDIUM">Medium</button>
                          <button type="button" class="pill" aria-pressed="false" data-filter-group="methodLevel" data-filter-val="LOW">Low</button>
                        </div>
                        <button type="button" class="pill" aria-pressed="false" data-action="toggle-external">Include External</button>
                      </div>
                    </div>
                    <div class="table-wrap"><table id="riskTable"></table></div>
                    <div class="pager-bar" id="methodsPager"></div>
                  </div>
                </section>

                <section id="raw" class="content" role="tabpanel">
                  <div class="card">
                    <div class="card-header">
                      <div>
                        <h3 class="card-title">Machine-Readable Telemetry</h3>
                        <p class="card-subtitle">Inspect or copy the embedded JSON payload or OpenAPI 3.0.3 document</p>
                      </div>
                      <div class="card-actions">
                        <button type="button" class="btn btn-ghost btn-xs" data-action="raw-oas">Preview OpenAPI 3.0 JSON</button>
                        <button type="button" class="btn btn-xs" data-action="raw-full">Preview Full Report JSON</button>
                      </div>
                    </div>
                    <pre id="rawDump" class="code-block" style="max-height:70vh;">Click a button above to format and inspect the embedded JSON payload.</pre>
                  </div>
                </section>
              </div>
            </main>
            <div id="toast" class="toast" role="status" aria-live="polite"></div>
            <script>
            const data = """.formatted(safeProject, safeTimestamp, cycleSection.toString()));

        result.getVisualizations().writeJsonForScript(out);
        out.write(";\nconst reasons = ");
        VisualizationBundle.writeValueForScript(result.getRiskReasonMap(), out);
        out.write(";\n");
        out.write(RunHistory.fixOptionsScript());
        out.write(";\n");
        out.write(JS);
        out.write("\n</script>\n</body>\n</html>\n");
    }

    private static String loadResource(String path) {
        try (InputStream in = HtmlDashboardRenderer.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("Missing dashboard resource: " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to load dashboard resource: " + path, e);
        }
    }

    private static String sanitize(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
    }
}
