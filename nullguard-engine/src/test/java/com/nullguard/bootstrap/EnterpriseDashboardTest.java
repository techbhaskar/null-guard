package com.nullguard.bootstrap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class EnterpriseDashboardTest {

    @Test
    void renderedDashboardIsOfflineCspSafeAccessibleAndEnterpriseFeatured(@TempDir Path dir) throws Exception {
        Path src = Files.createDirectories(dir.resolve("src"));
        Files.writeString(src.resolve("Service.java"), """
                package demo;
                public class Service {
                    public int count(String value) {
                        return value.length();
                    }
                }
                """);

        FinalAnalysisResult result = new EngineBootstrap(
                NullGuardConfig.defaults().osvOnlineLookup(false).build()).run(src);

        Path htmlPath = dir.resolve("reports/nullguard-dashboard-latest.html");
        Files.createDirectories(htmlPath.getParent());
        HtmlDashboardRenderer.write(htmlPath, result, "20261215_210000", "corp\"'&<app>");
        String html = Files.readString(htmlPath);

        // 1. Offline / air-gap compliance: zero external Google Fonts / CDN requests
        assertFalse(html.contains("fonts.googleapis.com"), "Dashboard must not load external Google Fonts");
        assertFalse(html.contains("fonts.gstatic.com"), "Dashboard must not connect to external font hosts");

        // 2. CSP safety: zero inline onclick handlers
        assertFalse(html.contains("onclick="), "Dashboard must use delegated event listeners instead of inline onclick");

        // 3. Complete HTML escaping of quotes and angle brackets
        assertTrue(html.contains("corp&quot;&#39;&amp;&lt;app&gt;"));

        // 4. Accessibility & enterprise controls
        assertTrue(html.contains("role=\"tablist\""));
        assertTrue(html.contains("role=\"tab\""));
        assertTrue(html.contains("aria-selected=\"true\""));
        assertTrue(html.contains("class=\"skip-link\""));
        assertTrue(html.contains("id=\"dashboard-workspace\""));
        assertTrue(html.contains("aria-live=\"polite\""));
        assertTrue(html.contains("id=\"gateBanner\""));
        assertTrue(html.contains("id=\"fixFirstCard\""));
        assertTrue(html.contains("id=\"executiveCharts\""));
        assertTrue(html.contains("id=\"findingsPager\""));
        assertTrue(html.contains("data-export=\"findings\""));
        assertTrue(html.contains("@media print"));
        assertTrue(html.contains("nullguard-theme"));
        assertTrue(html.contains("\"sourceSnippets\""));
        assertTrue(html.contains("return value.length();"));

        // 5. Streaming / single script contract
        assertEquals(1, html.split("</script>", -1).length - 1);
        assertEquals(1, html.split("\"schemaVersion\"", -1).length - 1);
    }
}
