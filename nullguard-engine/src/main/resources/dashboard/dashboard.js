(function () {
  'use strict';

  const archive = location.pathname.split('/').pop().match(/^nullguard-dashboard-([0-9]{8}_[0-9]{6}(?:_[0-9]+)?)[.]html$/);
  if (archive) {
    const link = document.getElementById('fullReportJson');
    if (link) {
      link.download = 'nullguard-report-' + archive[1] + '.json';
      link.href = link.download;
    }
  }

  data.apiEndpoints = data.apiEndpoints || [];
  data.suggestions = data.suggestions || [];
  data.hotspots = data.hotspots || [];
  data.findings = data.findings || [];
  const snippets = data.sourceSnippets || {};

  const s = data.summary || {};
  const nodes = (data.graph && data.graph.nodes) || {};
  const edges = (data.graph && data.graph.edges) || [];
  const oas = data.openApiSpec || {};
  const arch = data.architectureSummary || {};
  const cve = data.cveSummary || {};
  const sast = data.sastSummary || { status: 'NOT_RUN', reason: 'No SAST scan result is present in this report.', findings: [] };
  const inDegree = {};
  edges.forEach(e => { inDegree[e.to] = (inDegree[e.to] || 0) + 1; });

  const state = {
    tab: 'overview',
    search: '',
    findingFilter: 'ALL',
    findingSev: 'ALL',
    fixCat: 'ALL',
    qualityFilter: 'ALL',
    cveFilter: 'ALL',
    swaggerVerb: 'ALL',
    methodLevel: 'ALL',
    includeExternal: false,
    pageSize: 50,
    pages: { findings: 1, methods: 1, hotspots: 1, fixes: 1 },
    sort: {
      findings: { col: 'severity', dir: 'desc' },
      hotspots: { col: 'score', dir: 'desc' },
      methods: { col: 'score', dir: 'desc' }
    }
  };

  const SEV_RANK = { CRITICAL: 5, error: 4, HIGH: 4, warning: 3, MEDIUM: 2, MODERATE: 2, LOW: 1, note: 1 };
  const RULE_TITLES = {
    NG001: 'Possible Null Dereference',
    NG002: 'Unchecked Nullable Parameter',
    NG003: 'Non-Null Return Violation',
    NG004: 'Caller Argument Contract Violation',
    NG005: 'Architectural Risk Hotspot',
    NG006: 'Local Object Lifecycle Null Field',
    NG101: 'Add Null Guard',
    NG102: 'Strengthen Nullability Contract',
    NG103: 'Validate External Call Return',
    NG104: 'Isolate High-Risk Call Chain',
    NG105: 'Refactor Shared Hotspot',
    NG201: 'External / DB Call Inside Loop (N+1)',
    NG202: 'Swallowed or Empty Catch Block',
    NG203: 'Stateful Mutable Singleton Field',
    NG204: 'Controller -> Repository Layer Bypass',
    NG205: 'Cyclic Call Graph Dependency',
    NG206: 'Unclosed AutoCloseable Resource',
    NG301: 'Undocumented Nullable API Response',
    NG302: 'Unvalidated @RequestBody DTO',
    NG401: 'API-Reachable Dependency CVE',
    NG402: 'Code-Reachable Dependency CVE',
    NG403: 'Unreachable Dependency CVE'
  };

  function esc(v) {
    if (v === null || v === undefined) return '';
    return String(v)
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function safeToken(v, fallback) {
    const clean = String(v || '').replace(/[^A-Za-z0-9_-]/g, '');
    return clean || (fallback || 'neutral');
  }

  function num(v) {
    return typeof v === 'number' && Number.isFinite(v) ? v.toFixed(2) : 'N/A';
  }

  function splitMethod(id) {
    if (!id) return { pkg: '', short: 'project' };
    if (id.includes('#')) {
      const idx = id.indexOf('#');
      const owner = id.substring(0, idx);
      const sig = id.substring(idx + 1);
      const lastDot = owner.lastIndexOf('.');
      const cls = lastDot >= 0 ? owner.substring(lastDot + 1) : owner;
      const pkg = lastDot >= 0 ? owner.substring(0, lastDot) : '';
      return { pkg, short: cls + '#' + sig };
    }
    return { pkg: '', short: id };
  }

  function riskColor(score) {
    if (score >= 80) return 'var(--danger)';
    if (score >= 60) return 'var(--warning)';
    if (score >= 40) return 'var(--primary)';
    return 'var(--success)';
  }

  function panel(id, fn) {
    try {
      fn();
    } catch (err) {
      const el = document.getElementById(id);
      if (el) el.innerHTML = '<div class="empty-state">Unable to render this section: ' + esc(err && err.message || err) + '</div>';
    }
  }

  function showToast(msg) {
    const el = document.getElementById('toast');
    if (!el) return;
    el.textContent = msg;
    el.classList.add('show');
    clearTimeout(showToast._t);
    showToast._t = setTimeout(() => el.classList.remove('show'), 2000);
  }

  function csvCell(v) {
    const text = v === null || v === undefined ? '' : String(v);
    return /[",\r\n]/.test(text) ? '"' + text.replace(/"/g, '""') + '"' : text;
  }

  function downloadCsv(filename, headers, rows) {
    const lines = [headers.map(csvCell).join(',')].concat(rows.map(r => r.map(csvCell).join(',')));
    const blob = new Blob([lines.join('\r\n')], { type: 'text/csv;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
    showToast('Exported ' + rows.length + ' rows to ' + filename);
  }

  /* Theme persistence */
  function applyTheme(theme) {
    const normalized = theme === 'light' ? 'light' : 'dark';
    document.documentElement.setAttribute('data-theme', normalized);
    const btn = document.getElementById('themeBtn');
    if (btn) {
      btn.textContent = normalized === 'dark' ? 'Light Theme' : 'Dark Theme';
      btn.setAttribute('aria-pressed', String(normalized === 'light'));
    }
    try { localStorage.setItem('nullguard-theme', normalized); } catch (e) {}
  }

  (function initTheme() {
    let saved = null;
    try { saved = localStorage.getItem('nullguard-theme'); } catch (e) {}
    if (!saved && window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches) {
      saved = 'light';
    }
    applyTheme(saved || 'dark');
  })();

  /* Pre-indexed call & endpoint maps */
  const pathEntries = [];
  for (const [p, verbs] of Object.entries((oas && oas.paths) || {})) {
    for (const [v, op] of Object.entries(verbs || {})) {
      pathEntries.push({ path: p, verb: v.toUpperCase(), op });
    }
  }
  const callsByMethod = new Map();
  for (const edge of edges) {
    if (!callsByMethod.has(edge.from)) callsByMethod.set(edge.from, new Set());
    callsByMethod.get(edge.from).add(edge.to);
  }
  const endpointsByMethod = new Map(data.apiEndpoints.map(ep => [ep.endpointId, ep]));
  const affectedApisByMethod = new Map();
  for (const ep of data.apiEndpoints) {
    const label = [ep.httpMethod || 'HTTP', ep.path || ep.endpointId].filter(Boolean).join(' ');
    for (const mId of (ep.propagationChain || [])) {
      if (!affectedApisByMethod.has(mId)) affectedApisByMethod.set(mId, []);
      affectedApisByMethod.get(mId).push({ label, verb: ep.httpMethod || 'GET', path: ep.path || '', chain: ep.propagationChain || [] });
    }
  }
  const evidenceByMethod = new Map();
  for (const finding of data.findings) {
    if (!/^NG00[1-6]$/.test(finding.ruleId) || !finding.methodId) continue;
    if (!evidenceByMethod.has(finding.methodId)) evidenceByMethod.set(finding.methodId, []);
    evidenceByMethod.get(finding.methodId).push(finding);
  }

  /* Update sidebar badges on all tabs and dim empty tabs */
  function setBadge(id, value) {
    const el = document.getElementById(id);
    if (el) {
      el.textContent = String(value);
      const navBtn = el.closest('.nav-item');
      if (navBtn && id !== 'cnt-overview') {
        navBtn.classList.toggle('nav-empty', Number(value) === 0);
      }
    }
  }
  setBadge('cnt-overview', data.findings.length);
  setBadge('cnt-memory', (data.memoryInsights && data.memoryInsights.reviewSites ? data.memoryInsights.reviewSites.length : 0));
  setBadge('cnt-coverage', (data.coverageSummary && data.coverageSummary.sources ? data.coverageSummary.sources.length : 0));
  setBadge('cnt-qualityfixes', data.findings.length + (sast.findings || []).length);
  setBadge('cnt-quality', ((arch && arch.findings) || []).length);
  setBadge('cnt-cves', ((cve && cve.vulnerabilities) || []).length);
  setBadge('cnt-sast', ((sast && sast.findings) || []).length);
  setBadge('cnt-swagger', pathEntries.length);
  setBadge('cnt-apis', data.apiEndpoints.length);
  setBadge('cnt-hotspots', data.hotspots.length);
  const projectMethodCount = Object.values(nodes).filter(n => !String(n.methodId || '').startsWith('ext#')).length;
  setBadge('cnt-explorer', projectMethodCount);

  /* Completeness card */
  const completeness = data.analysisCompleteness;
  const completenessEl = document.getElementById('analysisCompleteness');
  if (completenessEl) {
    completenessEl.innerHTML = !completeness
      ? '<div class="card-header"><div><h3 class="card-title">Analysis completeness: unavailable</h3><p class="card-subtitle">No completeness metadata in this report. Risk scores are not proof of safety.</p></div></div>'
      : `<div class="card-header"><div>
          <h3 class="card-title">Analysis completeness: ${esc(completeness.status)}</h3>
          <p class="card-subtitle">${esc(completeness.scope)}. Runtime observed: No.</p>
        </div></div>
        <div class="kpi-grid" style="margin-bottom:0.75rem;">
          <div class="kpi-box"><span class="kpi-label">Sources Parsed</span><span class="kpi-val">${esc(completeness.sourceFilesParsed)} / ${esc(completeness.sourceFilesDiscovered)}</span><span class="kpi-sub">${esc(completeness.sourceFilesWithProblems)} with problems</span></div>
          <div class="kpi-box"><span class="kpi-label">Bodies Analyzed</span><span class="kpi-val">${esc(completeness.analyzedBodies)} / ${esc(completeness.declaredBodies)}</span><span class="kpi-sub">${esc(completeness.unmodeledExecutables)} unmodeled executables</span></div>
          <div class="kpi-box"><span class="kpi-label">Symbol-Resolved Calls</span><span class="kpi-val">${esc(completeness.symbolResolvedCallSites)} / ${esc(completeness.totalCallSites)}</span><span class="kpi-sub">${esc(completeness.resolvedDependencyCallSites)} dependency calls</span></div>
          <div class="kpi-box"><span class="kpi-label">Framework Assumptions</span><span class="kpi-val">${(completeness.frameworkAssumptions || []).length}</span><span class="kpi-sub">${esc(completeness.excludedAccessorCallSites)} accessors excluded</span></div>
        </div>
        <details><summary style="cursor:pointer;font-size:0.8rem;color:var(--primary);font-weight:600;">Inspect unresolved calls, failures and assumptions</summary>
          <pre class="code-block" style="margin-top:0.65rem;white-space:pre-wrap;overflow-wrap:anywhere">${esc(JSON.stringify({
            unresolvedCalls: completeness.unresolvedCallSites,
            sourceDispatchWithoutBody: completeness.sourceDispatchWithoutBody,
            generatedExecutables: completeness.generatedExecutables,
            localLifecycleLimitations: completeness.localLifecycleLimitations,
            constructionLimitations: completeness.constructionLimitations,
            sourceProblems: completeness.sourceProblemPaths,
            cfgFailures: completeness.cfgFailures,
            analysisFailures: completeness.analysisFailures,
            frameworkAssumptions: completeness.frameworkAssumptions
          }, null, 2))}</pre>
        </details>
        ${(completeness.limitations || []).length ? `<ul style="margin:0.7rem 0 0;padding-left:1.2rem;font-size:0.78rem;color:var(--text-muted);">${completeness.limitations.map(item => '<li>' + esc(item) + '</li>').join('')}</ul>` : ''}`;
  }

  /* Quality Gate Banner + Pillars + Executive Charts */
  panel('gateBanner', () => {
    const el = document.getElementById('gateBanner');
    if (!el) return;
    const gateCandidates = data.gateCandidates || [];
    const criticals = data.findings.filter(f => ['CRITICAL', 'error'].includes(f.severity)).length;
    const apiCves = Number(cve.apiReachableCount || 0);
    const incomplete = completeness && completeness.status && completeness.status !== 'COMPLETE';
    let cls = 'gate-pass';
    let label = 'PASS · READY';
    let summary = 'No critical blockers or API-reachable CVEs detected in this scan.';
    if (apiCves > 0 || criticals > 0) {
      cls = 'gate-fail';
      label = 'ACTION REQUIRED';
      summary = `${criticals} critical/error finding(s) and ${apiCves} API-reachable CVE(s) require triage.`;
    } else if (incomplete || data.findings.length > 0) {
      cls = 'gate-warn';
      label = incomplete ? 'INCOMPLETE SCAN' : 'REVIEW RECOMMENDED';
      summary = incomplete
        ? `Scan completeness is ${completeness.status}; review unresolved symbols before sign-off.`
        : `${data.findings.length} warning/advisory finding(s) reported across analyzed sources.`;
    }
    el.className = 'gate-banner ' + cls;
    el.innerHTML = `<div class="gate-left">
        <span class="gate-badge">${esc(label)}</span>
        <div>
          <div class="gate-summary">${esc(summary)}</div>
          <div class="gate-meta">Gate candidates: ${gateCandidates.length} · Completeness: ${esc(completeness ? completeness.status : 'UNKNOWN')} · Advisory scan: ${esc(cve.status || 'UNKNOWN')} · SAST: ${esc(sast.status || 'NOT_RUN')}</div>
        </div>
      </div>
      <div class="gate-actions">
        <button type="button" class="btn btn-ghost btn-xs" data-export="findings">Export Findings CSV</button>
        <button type="button" class="btn btn-ghost btn-xs" data-action="print">Print / PDF</button>
      </div>`;
  });

  panel('pillarsGrid', () => {
    const nsGrade = s.grade || 'N/A';
    const archGrade = arch.architectureGrade || 'A';
    const cveComplete = cve.status === 'COMPLETED' && typeof cve.securityScore === 'number';
    const secGrade = cveComplete ? cve.securityGrade : 'N/A';
    document.getElementById('pillarsGrid').innerHTML = `
      <div class="pillar-card clickable" data-nav="explorer" role="button" tabindex="0" aria-label="Open method risk and contract explorer">
        <div class="pillar-top">
          <div>
            <div class="pillar-label">1. Null-Safety &amp; Stability</div>
            <div class="pillar-score-row"><span class="pillar-score">${num(s.stabilityIndex)}</span><span class="pillar-max">/ 100</span></div>
          </div>
          <div class="grade-pill grade-${safeToken(nsGrade, 'NA')}">${esc(nsGrade)}</div>
        </div>
        <div class="pillar-meta">
          <span>High-Risk Methods: <strong>${s.highRiskMethods ?? 0}</strong> / ${s.totalMethods ?? 0}</span>
          <span>Hotspots: <strong>${data.hotspots.length}</strong></span>
        </div>
      </div>
      <div class="pillar-card clickable" data-nav="quality" role="button" tabindex="0" aria-label="Open architecture and reliability findings">
        <div class="pillar-top">
          <div>
            <div class="pillar-label">2. Architecture &amp; Reliability</div>
            <div class="pillar-score-row"><span class="pillar-score">${num(arch.architectureScore ?? 100)}</span><span class="pillar-max">/ 100</span></div>
          </div>
          <div class="grade-pill grade-${safeToken(archGrade, 'NA')}">${esc(archGrade)}</div>
        </div>
        <div class="pillar-meta">
          <span>Arch &amp; Loop Issues: <strong>${arch.totalViolations ?? 0}</strong></span>
          <span>OpenAPI Drift: <strong>${((arch.ruleCounts && ((arch.ruleCounts.NG301 || 0) + (arch.ruleCounts.NG302 || 0))) || 0)}</strong></span>
        </div>
      </div>
      <div class="pillar-card clickable" data-nav="cves" role="button" tabindex="0" aria-label="Open reachable CVE findings">
        <div class="pillar-top">
          <div>
            <div class="pillar-label">3. Dependency Advisory Exposure</div>
            <div class="pillar-score-row"><span class="pillar-score">${cveComplete ? num(cve.securityScore) : 'N/A'}</span><span class="pillar-max">/ 100</span></div>
          </div>
          <div class="grade-pill grade-${safeToken(secGrade, 'NA')}">${esc(secGrade)}</div>
        </div>
        <div class="pillar-meta">
          <span style="color:${(cve.apiReachableCount || 0) > 0 ? 'var(--danger)' : 'inherit'}">API-Reachable: <strong>${cve.apiReachableCount ?? 0}</strong></span>
          <span>Code-Reachable: <strong>${cve.codeReachableCount ?? 0}</strong> · Total: <strong>${cve.totalVulnerabilities ?? 0}</strong></span>
        </div>
      </div>`;
  });

  panel('executiveCharts', () => {
    const el = document.getElementById('executiveCharts');
    if (!el) return;
    const sevCounts = { critical: 0, high: 0, medium: 0, low: 0 };
    data.findings.forEach(f => {
      const sv = String(f.severity || '').toLowerCase();
      if (sv === 'critical' || sv === 'error') sevCounts.critical++;
      else if (sv === 'high' || sv === 'warning') sevCounts.high++;
      else if (sv === 'medium' || sv === 'moderate') sevCounts.medium++;
      else sevCounts.low++;
    });
    const total = Math.max(1, sevCounts.critical + sevCounts.high + sevCounts.medium + sevCounts.low);
    const categories = [
      { label: 'Null-Safety (NG0xx)', count: data.findings.filter(f => String(f.ruleId).startsWith('NG0')).length, tab: 'overview', filter: 'NULL', color: 'var(--danger)' },
      { label: 'Architecture (NG2xx)', count: data.findings.filter(f => String(f.ruleId).startsWith('NG2')).length, tab: 'quality', filter: 'ALL', color: 'var(--warning)' },
      { label: 'OpenAPI Drift (NG3xx)', count: data.findings.filter(f => String(f.ruleId).startsWith('NG3')).length, tab: 'quality', filter: 'NG3', color: 'var(--purple)' },
      { label: 'Reachable CVEs (NG4xx)', count: data.findings.filter(f => String(f.ruleId).startsWith('NG4')).length, tab: 'cves', filter: 'ALL', color: 'var(--danger)' },
      { label: 'Bytecode SAST', count: (sast.findings || []).length, tab: 'sast', filter: 'ALL', color: 'var(--primary)' },
      { label: 'Remediation (NG1xx)', count: data.findings.filter(f => String(f.ruleId).startsWith('NG1')).length, tab: 'overview', filter: 'SUGG', color: 'var(--success)' }
    ];
    const maxCat = Math.max(1, ...categories.map(c => c.count));
    el.innerHTML = `
      <div class="card" style="margin-bottom:0;">
        <div class="card-header" style="margin-bottom:0.4rem;">
          <div><h3 class="card-title">Severity Distribution</h3><p class="card-subtitle">${data.findings.length} total findings across all rule families</p></div>
        </div>
        <div class="stacked-bar" role="img" aria-label="Severity distribution">
          ${sevCounts.critical ? `<div class="stacked-seg" style="width:${(sevCounts.critical / total * 100).toFixed(1)}%;background:var(--danger)" title="Critical / Error: ${sevCounts.critical}"></div>` : ''}
          ${sevCounts.high ? `<div class="stacked-seg" style="width:${(sevCounts.high / total * 100).toFixed(1)}%;background:var(--warning)" title="High / Warning: ${sevCounts.high}"></div>` : ''}
          ${sevCounts.medium ? `<div class="stacked-seg" style="width:${(sevCounts.medium / total * 100).toFixed(1)}%;background:var(--primary)" title="Medium / Moderate: ${sevCounts.medium}"></div>` : ''}
          ${sevCounts.low ? `<div class="stacked-seg" style="width:${(sevCounts.low / total * 100).toFixed(1)}%;background:var(--success)" title="Low / Note: ${sevCounts.low}"></div>` : ''}
        </div>
        <div class="legend-row">
          <span class="legend-item"><span class="legend-dot" style="background:var(--danger)"></span>Critical / Error: <strong>${sevCounts.critical}</strong></span>
          <span class="legend-item"><span class="legend-dot" style="background:var(--warning)"></span>High / Warning: <strong>${sevCounts.high}</strong></span>
          <span class="legend-item"><span class="legend-dot" style="background:var(--primary)"></span>Medium: <strong>${sevCounts.medium}</strong></span>
          <span class="legend-item"><span class="legend-dot" style="background:var(--success)"></span>Low / Note: <strong>${sevCounts.low}</strong></span>
        </div>
      </div>
      <div class="card" style="margin-bottom:0;">
        <div class="card-header" style="margin-bottom:0.4rem;">
          <div><h3 class="card-title">Findings by Domain</h3><p class="card-subtitle">Select a domain to drill down</p></div>
        </div>
        <div class="cat-bars">
          ${categories.map(c => `<button type="button" class="cat-row" data-jump-tab="${esc(c.tab)}" data-jump-filter="${esc(c.filter)}">
            <span>${esc(c.label)}</span>
            <span class="cat-track"><span class="cat-fill" style="width:${c.count ? Math.max(4, Math.round(c.count / maxCat * 100)) : 0}%;background:${c.color};display:block;"></span></span>
            <strong class="mono" style="text-align:right;">${c.count}</strong>
          </button>`).join('')}
        </div>
      </div>`;
  });

  panel('topClassesCard', () => {
    const el = document.getElementById('topClassesCard');
    if (!el) return;
    const byClass = new Map();
    for (const f of data.findings) {
      if (!f.methodId || String(f.ruleId).startsWith('NG1')) continue;
      const cls = f.methodId.includes('#') ? f.methodId.split('#')[0] : f.methodId;
      if (!byClass.has(cls)) byClass.set(cls, { cls, count: 0, errors: 0, maxRisk: 0 });
      const entry = byClass.get(cls);
      entry.count++;
      if (['CRITICAL', 'error'].includes(f.severity)) entry.errors++;
    }
    for (const n of Object.values(nodes)) {
      if (!n.methodId || String(n.methodId).startsWith('ext#')) continue;
      const cls = n.methodId.includes('#') ? n.methodId.split('#')[0] : n.methodId;
      if (byClass.has(cls)) {
        const entry = byClass.get(cls);
        entry.maxRisk = Math.max(entry.maxRisk, Number(n.adjustedRisk || 0));
      }
    }
    const top = [...byClass.values()].sort((a, b) => (b.errors - a.errors) || (b.count - a.count) || (b.maxRisk - a.maxRisk)).slice(0, 6);
    if (!top.length) { el.style.display = 'none'; return; }
    el.style.display = 'block';
    el.innerHTML = `<div class="card-header">
        <div>
          <h3 class="card-title">Top Risky Classes</h3>
          <p class="card-subtitle">Classes with the highest concentration of actionable findings — select a class to filter findings</p>
        </div>
      </div>
      <div class="table-wrap"><table>
        <thead><tr><th>Class</th><th style="width:120px">Findings</th><th style="width:180px">Max Method Risk</th><th style="width:140px">Action</th></tr></thead>
        <tbody>${top.map(item => {
          const lastDot = item.cls.lastIndexOf('.');
          const simple = lastDot >= 0 ? item.cls.substring(lastDot + 1) : item.cls;
          const pkg = lastDot >= 0 ? item.cls.substring(0, lastDot) : '';
          return `<tr>
            <td><div class="method-title mono">${esc(simple)}</div>${pkg ? `<div class="pkg-sub">${esc(pkg)}</div>` : ''}</td>
            <td><span class="badge badge-${item.errors > 0 ? 'CRITICAL' : 'HIGH'}">${item.count} finding(s)</span></td>
            <td><div class="meter-row"><div class="meter-track"><div class="meter-fill" style="width:${Math.min(100, item.maxRisk)}%;background:${riskColor(item.maxRisk)}"></div></div><span class="mono">${item.maxRisk.toFixed(1)}</span></div></td>
            <td><button type="button" class="btn btn-ghost btn-xs" data-focus-class="${esc(item.cls)}">Filter Findings</button></td>
          </tr>`;
        }).join('')}</tbody>
      </table></div>`;
  });

  panel('summaryGrid', () => {
    const schemasCount = Object.keys((oas.components && oas.components.schemas) || {}).length;
    document.getElementById('summaryGrid').innerHTML = `
      <div class="kpi-box"><span class="kpi-label">Blast Radius Score</span><span class="kpi-val">${num(s.blastRadiusScore)}</span><span class="kpi-sub">Max Method Risk: ${num(s.maxRisk)}</span></div>
      <div class="kpi-box"><span class="kpi-label">REST API Operations</span><span class="kpi-val">${pathEntries.length}</span><span class="kpi-sub">${schemasCount} DTO component schemas</span></div>
      <div class="kpi-box"><span class="kpi-label">Total Findings</span><span class="kpi-val">${data.findings.length}</span><span class="kpi-sub">${data.suggestions.length} ranked suggestions</span></div>
      <div class="kpi-box"><span class="kpi-label">Scanned Dependencies</span><span class="kpi-val">${cve.totalDependencies ?? 0}</span><span class="kpi-sub">${cve.unreachableCount ?? 0} unreachable CVEs suppressed</span></div>`;
  });

  function renderSnippet(location) {
    if (!location || !location.path || !location.startLine) return '';
    const key = location.path + ':' + location.startLine;
    const snip = snippets[key];
    if (!snip || !Array.isArray(snip.lines) || !snip.lines.length) return '';
    const start = Number(snip.startLine || location.startLine);
    const hit = Number(snip.highlightLine || location.startLine);
    return `<div class="code-snippet">
      <div class="code-snippet-head"><span>${esc(location.path)}</span><span>Line ${hit}</span></div>
      ${snip.lines.map((line, idx) => {
        const ln = start + idx;
        return `<div class="code-line${ln === hit ? ' code-line-hit' : ''}"><span class="code-ln">${ln}</span><span>${esc(line || ' ')}</span></div>`;
      }).join('')}
    </div>`;
  }

  function concreteFixBlock(finding) {
    const rule = finding.ruleId || '';
    const msg = finding.message || '';
    const affected = affectedApisByMethod.get(finding.methodId) || [];
    const rootNulls = (evidenceByMethod.get(finding.methodId) || []).filter(item => item !== finding && item.ruleId !== 'NG005');

    if (rule === 'NG001') {
      const m = /Receiver '([^']+)'/.exec(msg);
      const v = m ? m[1] : 'value';
      return `<div class="fix-box"><div class="fix-box-title">Recommended Fix</div>
        <div>Guard <code>${esc(v)}</code> before dereferencing it (or fail fast with a clear message if null is invalid):</div>
        <pre class="fix-code">if (${esc(v)} == null) {\n    return ...; // or throw new IllegalArgumentException("${esc(v)} must not be null");\n}</pre>
      </div>`;
    }
    if (rule === 'NG002') {
      const m = /Parameter '([^']+)'/.exec(msg);
      const p = m ? m[1] : 'param';
      return `<div class="fix-box"><div class="fix-box-title">Recommended Fix</div>
        <div>Validate nullable parameter <code>${esc(p)}</code> at method entry or annotate callers with <code>@NonNull</code>:</div>
        <pre class="fix-code">Objects.requireNonNull(${esc(p)}, "${esc(p)} must not be null");</pre>
      </div>`;
    }
    if (rule === 'NG003') {
      return `<div class="fix-box"><div class="fix-box-title">Recommended Fix</div>
        <div>Method is declared non-null but can return <code>null</code>. Return a non-null fallback, throw explicitly, or change the return type to <code>Optional&lt;T&gt;</code>.</div>
      </div>`;
    }
    if (rule === 'NG004') {
      return `<div class="fix-box"><div class="fix-box-title">Recommended Fix</div>
        <div>Check the argument for <code>null</code> before invoking the callee, or handle the missing-value branch before the call.</div>
      </div>`;
    }
    if (rule === 'NG005') {
      const routeChips = affected.slice(0, 6).map(a => `<span class="route-chip"><span class="badge verb-${safeToken(a.verb, 'GET')}" style="padding:1px 5px;font-size:0.65rem;">${esc(a.verb)}</span> ${esc(a.path || a.label)}</span>`).join('');
      const rootList = rootNulls.slice(0, 5).map(item => `<li><strong>${esc(item.ruleId)}</strong> ${esc(item.message)}${item.location ? ` (<code>${esc(item.location.path)}:${item.location.startLine}</code>)` : ''}</li>`).join('');
      return `<div class="fix-box"><div class="fix-box-title">Why This Matters &amp; What to Fix</div>
        <div><strong>Impact:</strong> An unhandled exception in <code>${esc(splitMethod(finding.methodId).short)}</code> propagates to <strong>${affected.length} REST endpoint(s)</strong>.</div>
        ${routeChips ? `<div class="priority-routes" style="margin-top:6px;">${routeChips}</div>` : ''}
        ${rootList ? `<div style="margin-top:6px;"><strong>Fix these underlying defects inside this method first:</strong><ul style="margin:4px 0 0;padding-left:1.2rem;">${rootList}</ul></div>` : ''}
      </div>`;
    }
    return '';
  }

  panel('fixFirstCard', () => {
    const el = document.getElementById('fixFirstCard');
    if (!el) return;
    const priorities = [];
    for (const h of data.hotspots.slice(0, 3)) {
      const affected = affectedApisByMethod.get(h.methodRef) || [];
      const rootNulls = (evidenceByMethod.get(h.methodRef) || []).filter(f => f.ruleId !== 'NG005');
      priorities.push({
        methodId: h.methodRef,
        severity: h.severity,
        score: Number(h.hotspotScore || 0),
        affected,
        rootNulls
      });
    }
    if (!priorities.length) {
      el.style.display = 'none';
      return;
    }
    el.style.display = 'block';
    el.innerHTML = `<div class="card-header">
        <div>
          <h3 class="card-title">Fix First — Highest-Leverage Priorities</h3>
          <p class="card-subtitle">Resolving these methods eliminates the highest downstream API blast radius with the fewest code edits</p>
        </div>
      </div>
      <div class="priority-list">${priorities.map((p, idx) => {
        const m = splitMethod(p.methodId);
        return `<div class="priority-card">
          <div class="priority-head">
            <div>
              <div class="method-title mono">#${idx + 1} ${esc(m.short)}</div>
              <div class="pkg-sub">${esc(m.pkg)}</div>
            </div>
            <span class="badge badge-${safeToken(p.severity, 'CRITICAL')}">${esc(p.severity)} · ${p.affected.length} APIs</span>
          </div>
          <div style="font-size:0.8rem;color:var(--text-secondary);">
            Fix <strong>${p.rootNulls.length} null defect(s)</strong> here to protect <strong>${p.affected.length} REST endpoint(s)</strong> from cascading NPEs.
          </div>
          ${p.affected.length ? `<div class="priority-routes">${p.affected.slice(0, 4).map(a => `<span class="route-chip">${esc(a.label)}</span>`).join('')}${p.affected.length > 4 ? `<span class="route-chip">+${p.affected.length - 4} more</span>` : ''}</div>` : ''}
          <div><button type="button" class="btn btn-xs" data-focus-method="${esc(p.methodId)}">Inspect Code &amp; Fix</button></div>
        </div>`;
      }).join('')}</div>`;
  });

  function findingActions(finding) {
    const endpoint = endpointsByMethod.get(finding.methodId);
    const route = endpoint && endpoint.path ? [endpoint.httpMethod, endpoint.path].filter(Boolean).join(' ') : '';
    const query = [finding.ruleId, finding.message, finding.methodId, route].filter(Boolean).join(' ').slice(0, 500);
    const history = 'nullguard-history.html?q=' + encodeURIComponent(query) + '#lookup';
    const path = finding.location && finding.location.path;
    const loc = path ? path + ':' + (finding.location.startLine ?? '?') : (finding.methodId || '');
    const copyPayload = `[${finding.ruleId || ''}] (${finding.severity || ''}) ${loc} — ${finding.message || ''}`;
    const snippetHtml = renderSnippet(finding.location);
    const fixHtml = concreteFixBlock(finding);
    return `${snippetHtml}${fixHtml}<div class="finding-actions-bar">
      <a href="${esc(history)}">Find similar findings</a>
      <button type="button" class="btn btn-ghost btn-xs" data-copy="${esc(copyPayload)}">Copy</button>
    </div>`;
  }

  function renderPager(containerId, key, totalCount) {
    const el = document.getElementById(containerId);
    if (!el) return;
    if (totalCount === 0) { el.innerHTML = ''; return; }
    const totalPages = Math.max(1, Math.ceil(totalCount / state.pageSize));
    if (state.pages[key] > totalPages) state.pages[key] = totalPages;
    const page = state.pages[key];
    const start = (page - 1) * state.pageSize + 1;
    const end = Math.min(totalCount, page * state.pageSize);
    el.innerHTML = `<span>Showing <strong>${start}–${end}</strong> of <strong>${totalCount}</strong> matching items</span>
      <div class="pager-controls">
        <label>Rows <select class="pager-select" data-pagesize="${esc(key)}">
          ${[50, 100, 250].map(sz => `<option value="${sz}"${state.pageSize === sz ? ' selected' : ''}>${sz}</option>`).join('')}
        </select></label>
        <button type="button" class="btn btn-ghost btn-xs" data-page-key="${esc(key)}" data-page-dir="-1"${page <= 1 ? ' disabled' : ''}>Previous</button>
        <span class="mono">Page ${page} / ${totalPages}</span>
        <button type="button" class="btn btn-ghost btn-xs" data-page-key="${esc(key)}" data-page-dir="1"${page >= totalPages ? ' disabled' : ''}>Next</button>
      </div>`;
  }

  function sortIndicator(key, col) {
    const sObj = state.sort[key];
    if (!sObj || sObj.col !== col) return '↕';
    return sObj.dir === 'asc' ? '↑' : '↓';
  }

  function getFilteredFindings() {
    const q = state.search.toLowerCase();
    const list = data.findings.filter(f => {
      const r = f.ruleId || '';
      if (state.findingFilter === 'NULL' && !r.startsWith('NG0')) return false;
      if (state.findingFilter === 'SUGG' && !r.startsWith('NG1')) return false;
      if (state.findingFilter === 'ARCH' && !r.startsWith('NG2')) return false;
      if (state.findingFilter === 'OAS' && !r.startsWith('NG3')) return false;
      if (state.findingFilter === 'CVE' && !r.startsWith('NG4')) return false;
      if (state.findingSev !== 'ALL') {
        const sv = String(f.severity || '').toLowerCase();
        if (state.findingSev === 'ERROR' && !['critical', 'error'].includes(sv)) return false;
        if (state.findingSev === 'WARNING' && !['high', 'warning', 'medium', 'moderate'].includes(sv)) return false;
        if (state.findingSev === 'NOTE' && !['low', 'note'].includes(sv)) return false;
      }
      if (!q) return true;
      const locStr = f.location ? `${f.location.path}:${f.location.startLine}` : '';
      return r.toLowerCase().includes(q)
        || (f.methodId || '').toLowerCase().includes(q)
        || (f.message || '').toLowerCase().includes(q)
        || locStr.toLowerCase().includes(q);
    });
    const { col, dir } = state.sort.findings;
    const mul = dir === 'asc' ? 1 : -1;
    list.sort((a, b) => {
      if (col === 'rule') return mul * String(a.ruleId || '').localeCompare(String(b.ruleId || ''));
      if (col === 'method') return mul * String(a.methodId || '').localeCompare(String(b.methodId || ''));
      const diff = (SEV_RANK[a.severity] || 0) - (SEV_RANK[b.severity] || 0);
      return diff !== 0 ? mul * diff : String(a.ruleId || '').localeCompare(String(b.ruleId || ''));
    });
    return list;
  }

  function renderAllFindings() {
    panel('allFindingsTable', () => {
      const linkedIndex = /^#finding-([0-9]+)$/.exec(location.hash);
      const linked = linkedIndex ? data.findings[Number(linkedIndex[1])] : null;
      const indexes = new Map(data.findings.map((finding, index) => [finding, index]));
      const list = getFilteredFindings();
      if (linked && list.includes(linked)) {
        const idx = list.indexOf(linked);
        if (idx >= state.pageSize) {
          list.splice(idx, 1);
          list.unshift(linked);
        }
      }
      const totalPages = Math.max(1, Math.ceil(list.length / state.pageSize));
      if (state.pages.findings > totalPages) state.pages.findings = totalPages;
      const start = (state.pages.findings - 1) * state.pageSize;
      const slice = list.slice(start, start + state.pageSize);

      document.getElementById('allFindingsTable').innerHTML = `
        <thead><tr>
          <th style="width:145px"><button type="button" class="sort-btn" data-sort-key="findings" data-sort-col="rule">Rule ${sortIndicator('findings', 'rule')}</button></th>
          <th style="width:115px"><button type="button" class="sort-btn" data-sort-key="findings" data-sort-col="severity">Severity ${sortIndicator('findings', 'severity')}</button></th>
          <th style="width:30%"><button type="button" class="sort-btn" data-sort-key="findings" data-sort-col="method">Method &amp; Source Line ${sortIndicator('findings', 'method')}</button></th>
          <th>Finding Details</th>
        </tr></thead>
        <tbody>${slice.length ? slice.map(f => {
          const m = splitMethod(f.methodId);
          const loc = f.location ? `${f.location.path}:${f.location.startLine}` : '';
          const sevClass = safeToken(f.severity, 'neutral');
          return `<tr id="finding-${indexes.get(f)}"${f === linked ? ' style="outline:2px solid var(--primary);outline-offset:-2px"' : ''}>
            <td><span class="badge badge-${sevClass}">${esc(f.ruleId)}</span><div class="loc-tag">${esc(RULE_TITLES[f.ruleId] || '')}</div></td>
            <td><span class="badge badge-${sevClass}">${esc((f.severity || '').toUpperCase())}</span></td>
            <td><div class="method-title mono">${esc(m.short)}</div>${m.pkg ? `<div class="pkg-sub">${esc(m.pkg)}</div>` : ''}${loc ? `<div class="loc-tag">${esc(loc)}</div>` : ''}</td>
            <td>${esc(f.message)}${findingActions(f)}</td>
          </tr>`;
        }).join('') : `<tr><td colspan="4" class="empty-state">No findings match the current filter.</td></tr>`}</tbody>`;
      renderPager('findingsPager', 'findings', list.length);
    });
  }

  function renderSuggestions() {
    panel('sTable', () => {
      const suggestionRules = {
        ADD_NULL_GUARD: 'NG101',
        STRENGTHEN_CONTRACT: 'NG102',
        VALIDATE_EXTERNAL_RETURN: 'NG103',
        REFACTOR_HIGH_BLAST_RADIUS: 'NG104',
        BREAK_RISK_CHAIN: 'NG105'
      };
      const q = state.search.toLowerCase();
      const rows = data.suggestions.filter(item => !q
        || (item.suggestionType || '').toLowerCase().includes(q)
        || (item.methodId || '').toLowerCase().includes(q)
        || (item.message || '').toLowerCase().includes(q));
      document.getElementById('sTable').innerHTML = `
        <thead><tr><th style="width:190px">Strategy</th><th style="width:30%">Target Method</th><th>Actionable Guidance</th><th style="width:110px">Priority Score</th></tr></thead>
        <tbody>${rows.length ? rows.map(item => {
          const m = splitMethod(item.methodId);
          return `<tr>
            <td><span class="badge badge-MEDIUM">${esc(item.suggestionType)}</span></td>
            <td><div class="method-title mono">${esc(m.short)}</div><div class="pkg-sub">${esc(m.pkg)}</div></td>
            <td>${esc(item.message)}${findingActions({ ...item, ruleId: suggestionRules[item.suggestionType] })}</td>
            <td><strong class="mono">${Number(item.finalScore || 0).toFixed(2)}</strong></td>
          </tr>`;
        }).join('') : `<tr><td colspan="4" class="empty-state">No remediation suggestions match the current filter.</td></tr>`}</tbody>`;
    });
  }

  panel('swaggerHeader', () => {
    const schemasObj = (oas.components && oas.components.schemas) || {};
    document.getElementById('swaggerHeader').innerHTML = `
      <div class="card-header" style="margin-bottom:0.85rem;">
        <div>
          <h3 class="card-title" style="font-size:1.08rem;">${esc((oas.info && oas.info.title) || 'Service API')} <span class="badge badge-MEDIUM">OpenAPI ${esc(oas.openapi || '3.0.3')}</span></h3>
          <p class="card-subtitle">${pathEntries.length} HTTP operations · ${Object.keys(schemasObj).length} DTO schemas · Enriched with x-nullguard-* blast-radius telemetry</p>
        </div>
        <div class="card-actions">
          <button type="button" class="btn btn-ghost btn-xs" data-swagger-toggle="open">Expand All</button>
          <button type="button" class="btn btn-ghost btn-xs" data-swagger-toggle="close">Collapse All</button>
          <button type="button" class="btn btn-ghost btn-xs" data-action="copy-oas">Copy OpenAPI JSON</button>
          <a class="btn btn-xs" href="nullguard-openapi.json" download="nullguard-openapi.json">Download OpenAPI JSON</a>
        </div>
      </div>
      <div class="filter-pills" id="swaggerVerbPills">
        <button type="button" class="pill active" aria-pressed="true" data-filter-group="swaggerVerb" data-filter-val="ALL">All Verbs (${pathEntries.length})</button>
        ${['GET', 'POST', 'PUT', 'DELETE', 'PATCH'].map(v => `<button type="button" class="pill" aria-pressed="false" data-filter-group="swaggerVerb" data-filter-val="${v}">${v}</button>`).join('')}
      </div>`;
  });

  function renderSwaggerPaths() {
    panel('swaggerPaths', () => {
      const q = state.search.toLowerCase();
      const filtered = pathEntries.filter(item => {
        if (state.swaggerVerb !== 'ALL' && item.verb !== state.swaggerVerb) return false;
        if (!q) return true;
        return item.path.toLowerCase().includes(q)
          || item.verb.toLowerCase().includes(q)
          || (item.op.summary || '').toLowerCase().includes(q)
          || (item.op['x-nullguard-endpoint-id'] || '').toLowerCase().includes(q);
      });
      if (!filtered.length) {
        document.getElementById('swaggerPaths').innerHTML = `<div class="card empty-state">No REST operations match the current filter. Annotate controllers with @RequestMapping, @GetMapping, @PostMapping, or @Path to populate this explorer.</div>`;
      } else {
        document.getElementById('swaggerPaths').innerHTML = filtered.map(({ path: p, verb, op }) => {
          const riskScore = Number(op['x-nullguard-risk-score'] || 0).toFixed(2);
          const riskLevel = op['x-nullguard-risk-level'] || 'LOW';
          const params = op.parameters || [];
          const reqSchema = op.requestBody && op.requestBody.content && op.requestBody.content['application/json'] && op.requestBody.content['application/json'].schema;
          const reqValidated = op.requestBody && op.requestBody['x-nullguard-validated'];
          const responses = op.responses || {};
          const chain = op['x-nullguard-blast-chain'] || [];
          return `<details class="op-card">
            <summary class="op-summary">
              <div class="op-route">
                <span class="badge op-verb verb-${safeToken(verb, 'GET')}">${esc(verb)}</span>
                <code class="op-path">${esc(p)}</code>
                <span class="op-desc">${esc(op.summary || '')}</span>
              </div>
              <div style="display:flex;align-items:center;gap:0.5rem;flex-wrap:wrap;">
                <span class="badge badge-${safeToken(riskLevel, 'LOW')}">Risk: ${riskScore} (${esc(riskLevel)})</span>
                <span class="badge badge-neutral">${op['x-nullguard-propagation-depth'] || 0} hops</span>
              </div>
            </summary>
            <div class="op-body">
              <div style="display:flex;justify-content:space-between;align-items:center;flex-wrap:wrap;gap:0.5rem;font-size:0.8rem;color:var(--text-muted)">
                <div>Controller Entry: <code style="color:var(--text-main)">${esc(op['x-nullguard-endpoint-id'] || '')}</code></div>
                <div>Tag: <span class="badge badge-neutral">${esc((op.tags && op.tags[0]) || 'Controller')}</span></div>
              </div>
              <div class="op-grid">
                <div class="sub-box">
                  <h4>Request Parameters (${params.length})</h4>
                  ${params.length ? `<table><thead><tr><th>Name</th><th>In</th><th>Req</th><th>Schema</th><th>Nullability</th></tr></thead><tbody>
                    ${params.map(pm => `<tr>
                      <td><code>${esc(pm.name)}</code></td>
                      <td><span class="badge badge-neutral">${esc(pm.in)}</span></td>
                      <td>${pm.required ? 'Yes' : 'No'}</td>
                      <td><code>${esc((pm.schema && (pm.schema.type || pm.schema['$ref'])) || 'string')}</code></td>
                      <td><span class="badge badge-${pm['x-nullguard-nonnull'] ? 'LOW' : 'HIGH'}">${pm['x-nullguard-nonnull'] ? 'NonNull' : 'Nullable'}</span></td>
                    </tr>`).join('')}
                  </tbody></table>` : `<div style="color:var(--text-muted);font-size:0.82rem;">No path, query, or header parameters.</div>`}
                  ${reqSchema ? `<h4 style="margin-top:0.9rem;">Request Body (application/json) ${reqValidated ? '<span class="badge badge-LOW">@Valid</span>' : '<span class="badge badge-HIGH">Unvalidated (NG302)</span>'}</h4><pre class="code-block">${esc(JSON.stringify(reqSchema, null, 2))}</pre>` : ''}
                </div>
                <div class="sub-box">
                  <h4>Responses &amp; Downstream Call Chain</h4>
                  <table><thead><tr><th>HTTP</th><th>Description</th><th>Schema</th></tr></thead><tbody>
                    ${Object.entries(responses).map(([code, r]) => `<tr>
                      <td><span class="badge badge-${code.startsWith('2') ? 'LOW' : code.startsWith('5') ? 'CRITICAL' : 'HIGH'}">${esc(code)}</span></td>
                      <td>${esc(r.description || '')}</td>
                      <td><code>${esc((r.content && r.content['application/json'] && JSON.stringify(r.content['application/json'].schema)) || 'void')}</code></td>
                    </tr>`).join('')}
                  </tbody></table>
                  ${chain.length ? `<h4 style="margin-top:0.9rem;">Downstream Call Chain (${chain.length} methods)</h4><div style="display:flex;flex-direction:column;gap:4px;font-size:0.77rem;">${chain.map((step, idx) => `<div class="mono" style="color:var(--text-secondary)">${idx + 1}. ${esc(step)}</div>`).join('')}</div>` : ''}
                </div>
              </div>
            </div>
          </details>`;
        }).join('');
      }
    });

    panel('swaggerSchemas', () => {
      const schemasObj = (oas.components && oas.components.schemas) || {};
      const entries = Object.entries(schemasObj);
      document.getElementById('swaggerSchemas').innerHTML = `
        <div class="card-header"><div><h3 class="card-title">Component DTO Schemas (${entries.length})</h3><p class="card-subtitle">Statically extracted request/response models with field nullability and required constraints</p></div></div>
        ${entries.length ? entries.map(([name, sc]) => {
          const props = (sc && sc.properties) || {};
          const reqSet = new Set((sc && sc.required) || []);
          const propEntries = Object.entries(props);
          return `<details class="op-card">
            <summary class="op-summary">
              <div class="op-route"><span class="badge badge-MEDIUM">DTO</span><code class="op-path">${esc(name)}</code></div>
              <span class="badge badge-neutral">${propEntries.length} fields</span>
            </summary>
            <div class="op-body">
              ${propEntries.length ? `<table><thead><tr><th>Field</th><th>Type / Ref</th><th>Required</th><th>Nullable</th></tr></thead><tbody>
                ${propEntries.map(([fName, fSpec]) => `<tr>
                  <td><code>${esc(fName)}</code></td>
                  <td><code>${esc(fSpec.type || fSpec['$ref'] || 'object')}${fSpec.format ? ' (' + esc(fSpec.format) + ')' : ''}</code></td>
                  <td>${reqSet.has(fName) ? '<span class="badge badge-LOW">Required</span>' : '<span class="badge badge-neutral">Optional</span>'}</td>
                  <td>${fSpec.nullable ? '<span class="badge badge-HIGH">Nullable</span>' : '<span class="badge badge-LOW">NonNull</span>'}</td>
                </tr>`).join('')}
              </tbody></table>` : ''}
            </div>
          </details>`;
        }).join('') : `<div class="empty-state">No custom DTO component schemas referenced by controller endpoints.</div>`}`;
    });
  }

  function renderApis() {
    panel('apiTable', () => {
      const q = state.search.toLowerCase();
      const apis = data.apiEndpoints.filter(e => !q
        || (e.path || '').toLowerCase().includes(q)
        || (e.httpMethod || '').toLowerCase().includes(q)
        || (e.endpointId || '').toLowerCase().includes(q));
      document.getElementById('apiTable').innerHTML = `
        <thead><tr><th style="width:32%">Endpoint Route</th><th style="width:200px">Propagated Risk</th><th style="width:120px">Call Depth</th><th>Downstream Call Chain</th></tr></thead>
        <tbody>${apis.length ? apis.map(e => {
          const score = Number(e.apiRiskScore || 0);
          return `<tr>
            <td><span class="badge verb-${safeToken(e.httpMethod, 'GET')}">${esc(e.httpMethod)}</span> <code style="color:var(--text-main);font-weight:600;">${esc(e.path)}</code><div class="loc-tag">${esc(e.endpointId)}</div></td>
            <td><div class="meter-row"><div class="meter-track"><div class="meter-fill" style="width:${Math.min(100, score)}%;background:${riskColor(score)}"></div></div><span class="mono">${score.toFixed(2)}</span></div></td>
            <td><span class="badge badge-neutral">${e.propagationDepth || 0} hops</span></td>
            <td><details><summary style="font-size:0.78rem;cursor:pointer;color:var(--primary);font-weight:500;">Inspect ${(e.propagationChain || []).length} reachable methods</summary><div style="margin-top:0.5rem;padding:0.7rem;background:var(--bg-code);border-radius:8px;font-size:0.76rem;">${(e.propagationChain || []).map(m => `<div class="mono" style="padding:2px 0;color:var(--text-secondary)">↳ ${esc(m)}</div>`).join('')}</div></details></td>
          </tr>`;
        }).join('') : `<tr><td colspan="4" class="empty-state">No API endpoints match the current filter.</td></tr>`}</tbody>`;
    });
  }

  function renderQuality() {
    panel('qualityTable', () => {
      const rc = arch.ruleCounts || {};
      const q = state.search.toLowerCase();
      const qFindings = (arch.findings || []).filter(f => {
        if (state.qualityFilter !== 'ALL' && !(f.ruleId || '').startsWith(state.qualityFilter)) return false;
        if (!q) return true;
        return (f.ruleId || '').toLowerCase().includes(q)
          || (f.methodId || '').toLowerCase().includes(q)
          || (f.message || '').toLowerCase().includes(q);
      });
      document.getElementById('qualityGrid').innerHTML = `
        <div class="kpi-box"><span class="kpi-label">Architecture Grade</span><span class="kpi-val" style="color:${(arch.architectureGrade || 'A') === 'A' ? 'var(--success)' : 'var(--warning)'}">${esc(arch.architectureGrade || 'A')} (${num(arch.architectureScore ?? 100)})</span><span class="kpi-sub">${arch.totalViolations || 0} total issues</span></div>
        <div class="kpi-box"><span class="kpi-label">Loop I/O &amp; Catch</span><span class="kpi-val">${(rc.NG201 || 0) + (rc.NG202 || 0)}</span><span class="kpi-sub">NG201: ${rc.NG201 || 0} · NG202: ${rc.NG202 || 0}</span></div>
        <div class="kpi-box"><span class="kpi-label">Singletons &amp; Layering</span><span class="kpi-val">${(rc.NG203 || 0) + (rc.NG204 || 0)}</span><span class="kpi-sub">NG203: ${rc.NG203 || 0} · NG204: ${rc.NG204 || 0}</span></div>
        <div class="kpi-box"><span class="kpi-label">Cycles, Leaks &amp; Drift</span><span class="kpi-val">${(rc.NG205 || 0) + (rc.NG206 || 0) + (rc.NG301 || 0) + (rc.NG302 || 0)}</span><span class="kpi-sub">NG205/206: ${(rc.NG205 || 0) + (rc.NG206 || 0)} · NG3xx: ${(rc.NG301 || 0) + (rc.NG302 || 0)}</span></div>`;

      document.getElementById('qualityTable').innerHTML = `
        <thead><tr><th style="width:140px">Rule</th><th style="width:105px">Severity</th><th style="width:32%">Method &amp; Source Line</th><th>Architectural / Reliability Finding</th></tr></thead>
        <tbody>${qFindings.length ? qFindings.map(f => {
          const m = splitMethod(f.methodId);
          const loc = f.location ? `${f.location.path}:${f.location.startLine}` : '';
          const sevClass = safeToken(f.severity, 'neutral');
          return `<tr>
            <td><span class="badge badge-${sevClass}">${esc(f.ruleId)}</span><div class="loc-tag">${esc(RULE_TITLES[f.ruleId] || '')}</div></td>
            <td><span class="badge badge-${sevClass}">${esc((f.severity || '').toUpperCase())}</span></td>
            <td><div class="method-title mono">${esc(m.short)}</div>${m.pkg ? `<div class="pkg-sub">${esc(m.pkg)}</div>` : ''}${loc ? `<div class="loc-tag">${esc(loc)}</div>` : ''}</td>
            <td><div>${esc(f.message)}</div>${renderSnippet(f.location)}</td>
          </tr>`;
        }).join('') : `<tr><td colspan="4" class="empty-state">No architecture, reliability, or OpenAPI drift findings match the current filter.</td></tr>`}</tbody>`;
    });
  }

  function renderCves() {
    panel('cveTable', () => {
      const complete = cve.status === 'COMPLETED' && typeof cve.securityScore === 'number';
      const status = cve.status || 'UNKNOWN';
      document.getElementById('cveScanStatus').innerHTML = `<div class="card-header" style="margin-bottom:0.4rem;"><div>
          <h3 class="card-title">Advisory scan: ${esc(status)}</h3>
          <p class="card-subtitle">Sources: ${esc((cve.sources || ['Not recorded']).join(', '))} · Lookup time: ${esc(cve.checkedAt || 'Not recorded')}</p>
        </div></div>
        <p style="margin:0.35rem 0;font-size:0.82rem;color:var(--text-secondary);">${esc(cve.queriedDependencies ?? 0)} dependencies submitted for live lookup; ${esc(cve.dependencyCoverage || 'Dependency coverage not recorded')}.</p>
        ${status === 'OFFLINE_LIMITED' ? '<p style="margin:0.35rem 0;font-size:0.82rem;color:var(--warning);">Live lookup is disabled. The bundled catalog is limited and is not a current vulnerability feed. Enable online lookup or supply a current external report.</p>' : ''}
        <p style="margin:0.35rem 0;font-size:0.8rem;color:var(--text-muted);">${!complete ? 'No exposure grade is assigned to an incomplete, offline-limited or unavailable lookup.' : 'The exposure score is a prioritization heuristic, not a security certification.'}</p>
        ${(cve.diagnostics || []).length ? `<ul style="margin:0.5rem 0 0;padding-left:1.2rem;font-size:0.78rem;color:var(--text-muted);">${cve.diagnostics.map(d => '<li>' + esc(d) + '</li>').join('')}</ul>` : ''}`;
      const q = state.search.toLowerCase();
      const vulns = (cve.vulnerabilities || []).filter(v => {
        if (state.cveFilter !== 'ALL' && v.reachability !== state.cveFilter) return false;
        if (!q) return true;
        return (v.cveId || '').toLowerCase().includes(q)
          || (v.dependency || '').toLowerCase().includes(q)
          || (v.summary || '').toLowerCase().includes(q)
          || (v.aliases || []).some(alias => alias.toLowerCase().includes(q));
      });
      document.getElementById('cveGrid').innerHTML = `
        <div class="kpi-box"><span class="kpi-label">Advisory Exposure Grade</span><span class="kpi-val" style="color:${(cve.apiReachableCount || 0) > 0 ? 'var(--danger)' : 'var(--success)'}">${complete ? esc(cve.securityGrade) + ' (' + num(cve.securityScore) + ')' : 'N/A'}</span><span class="kpi-sub">${cve.totalDependencies || 0} dependencies discovered</span></div>
        <div class="kpi-box"><span class="kpi-label">API-Reachable (NG401)</span><span class="kpi-val" style="color:var(--danger)">${cve.apiReachableCount || 0}</span><span class="kpi-sub">Matching static HTTP call path</span></div>
        <div class="kpi-box"><span class="kpi-label">Code-Reachable (NG402)</span><span class="kpi-val" style="color:var(--warning)">${cve.codeReachableCount || 0}</span><span class="kpi-sub">Invoked by internal code</span></div>
        <div class="kpi-box"><span class="kpi-label">Not observed (NG403)</span><span class="kpi-val" style="color:var(--success)">${cve.unreachableCount || 0}</span><span class="kpi-sub">No matching static path; runtime use is possible</span></div>`;

      document.getElementById('cveTable').innerHTML = `
        <thead><tr><th style="width:170px">Advisory &amp; CVSS</th><th style="width:24%">Dependency &amp; Upgrade</th><th style="width:185px">Reachability Tier</th><th>Impact &amp; Exposed Endpoints</th></tr></thead>
        <tbody>${vulns.length ? vulns.map(v => `<tr>
          <td><div class="method-title mono">${esc(v.cveId)}</div><div class="loc-tag">${(v.aliases || []).map(esc).join(', ')}</div><span class="badge badge-${safeToken(v.severity, 'neutral')}" style="margin-top:4px;">${esc(v.severity || 'UNKNOWN')} · CVSS ${v.cvssScore == null ? 'Not provided' : esc(v.cvssScore)}</span></td>
          <td><div class="mono" style="color:var(--text-main);font-weight:600;">${esc(v.dependency)}:${esc(v.version)}</div><div class="loc-tag" style="color:var(--success)">Reported fixes: ${esc(v.fixedVersion || 'Not provided; review advisory')}</div></td>
          <td><span class="badge badge-${safeToken(v.reachability, 'neutral')}">${esc(v.ruleId)} · ${esc(v.reachability)}</span></td>
          <td><div>${esc(v.summary)}</div><div class="loc-tag">Source: ${esc(v.source || 'Not recorded')} · Advisory modified: ${esc(v.modified || 'Not recorded')}</div>${(v.affectedEndpoints || []).length ? `<div style="margin-top:6px;font-size:0.78rem;color:var(--danger)"><strong>Exposed HTTP Routes:</strong> ${v.affectedEndpoints.map(e => `<code class="badge badge-CRITICAL">${esc(e)}</code>`).join(' ')}</div>` : ''}</td>
        </tr>`).join('') : `<tr><td colspan="4" class="empty-state">No advisory findings match this filter. Review scan status and coverage before drawing conclusions.</td></tr>`}</tbody>`;
    });
  }

  function renderSast() {
    panel('sastTable', () => {
      const findings = sast.findings || [];
      const q = state.search.toLowerCase();
      const visible = findings.filter(f => !q || [f.type, f.category, f.severity, f.message, f.path, f.line].join(' ').toLowerCase().includes(q));
      const counts = sast.severityCounts || {};
      const completed = sast.status === 'COMPLETED';
      const partial = sast.status === 'PARTIAL';
      const scanAvailable = completed || partial;
      const missingClassCount = Number(sast.missingClassCount || 0);
      document.getElementById('sastGrid').innerHTML = `
        <div class="kpi-box"><span class="kpi-label">Scan Status</span><span class="kpi-val">${completed ? 'Completed' : partial ? 'Partial' : 'Not run'}</span><span class="kpi-sub">${esc(sast.tool || 'SpotBugs + FindSecBugs')}</span></div>
        <div class="kpi-box"><span class="kpi-label">Compiled Classes</span><span class="kpi-val">${esc(sast.scannedClassCount ?? 0)}</span><span class="kpi-sub">Bytecode analyzed</span></div>
        <div class="kpi-box"><span class="kpi-label">Total Findings</span><span class="kpi-val">${esc(sast.findingCount ?? findings.length)}</span><span class="kpi-sub">Requires review; not all are exploitable</span></div>
        <div class="kpi-box"><span class="kpi-label">High / Medium / Low</span><span class="kpi-val">${counts.HIGH ?? 0} / ${counts.MEDIUM ?? 0} / ${counts.LOW ?? 0}</span><span class="kpi-sub">SpotBugs priority mapped to severity</span></div>`;
      document.getElementById('sastStatus').textContent = scanAvailable
        ? `${partial ? 'Scan partially completed; results may be incomplete. ' : 'Scan completed. '}${missingClassCount ? `${missingClassCount} dependency classes could not be resolved. ` : ''}Findings are candidates for manual validation; absence of findings does not establish that the code is safe.`
        : (sast.reason || 'SAST scan was not run.');
      document.getElementById('sastTable').innerHTML = `
        <thead><tr><th>Rule / Category</th><th>Severity</th><th>Source</th><th>Finding</th></tr></thead>
        <tbody>${visible.length ? visible.map(f => `<tr>
          <td><div class="method-title mono">${esc(f.type)}</div><div class="loc-tag">${esc(f.category)}</div></td>
          <td><span class="badge badge-${safeToken(f.severity, 'neutral')}">${esc(f.severity)} · Priority ${esc(f.priority)}</span></td>
          <td><div class="mono">${esc(f.path || 'Location unavailable')}${f.line > 0 ? `:${esc(f.line)}` : ''}</div></td>
          <td><div>${esc(f.message)}</div>${renderSnippet(f.line > 0 ? { path: f.path, startLine: f.line } : null)}</td>
        </tr>`).join('') : `<tr><td colspan="4" class="empty-state">${scanAvailable ? 'No SAST findings match the current filter.' : esc(sast.reason || 'SAST scan was not run.')}</td></tr>`}</tbody>`;
    });
  }

  function renderHotspots() {
    panel('hsTable', () => {
      const q = state.search.toLowerCase();
      const engineHs = data.hotspots.map(h => {
        const n = nodes[h.methodRef] || {};
        return { methodId: h.methodRef, adjustedRisk: h.hotspotScore, severity: h.severity, impactMap: n.impactMap || [] };
      });
      const hs = (engineHs.length ? engineHs
        : Object.values(nodes).filter(n => (inDegree[n.methodId] || 0) > 3 || n.adjustedRisk > 40))
        .filter(n => !q || (n.methodId || '').toLowerCase().includes(q));
      const { col, dir } = state.sort.hotspots;
      const mul = dir === 'asc' ? 1 : -1;
      hs.sort((a, b) => col === 'fanin'
        ? mul * ((inDegree[a.methodId] || 0) - (inDegree[b.methodId] || 0))
        : mul * (Number(a.adjustedRisk || 0) - Number(b.adjustedRisk || 0)));

      const start = (state.pages.hotspots - 1) * state.pageSize;
      const slice = hs.slice(start, start + state.pageSize);
      document.getElementById('hsTable').innerHTML = `
        <thead><tr>
          <th style="width:28%">Hotspot Method</th>
          <th style="width:110px"><button type="button" class="sort-btn" data-sort-key="hotspots" data-sort-col="fanin">Callers ${sortIndicator('hotspots', 'fanin')}</button></th>
          <th style="width:165px"><button type="button" class="sort-btn" data-sort-key="hotspots" data-sort-col="score">Impact Score ${sortIndicator('hotspots', 'score')}</button></th>
          <th>Affected REST Endpoints &amp; Root Causes</th>
        </tr></thead>
        <tbody>${slice.length ? slice.map(n => {
          const m = splitMethod(n.methodId);
          const score = Number(n.adjustedRisk || 0);
          const affected = affectedApisByMethod.get(n.methodId) || [];
          const rootNulls = (evidenceByMethod.get(n.methodId) || []).filter(f => f.ruleId !== 'NG005');
          const firstLoc = rootNulls[0] && rootNulls[0].location;
          return `<tr>
            <td><div class="method-title mono">${esc(m.short)}</div><div class="pkg-sub">${esc(m.pkg)}</div><div style="margin-top:6px;"><button type="button" class="btn btn-ghost btn-xs" data-focus-method="${esc(n.methodId)}">Inspect in Findings</button></div></td>
            <td><span class="badge badge-MEDIUM">${inDegree[n.methodId] || 0} callers</span></td>
            <td><div class="meter-row"><div class="meter-track"><div class="meter-fill" style="width:${Math.min(100, score)}%;background:${riskColor(score)}"></div></div><span class="mono">${score.toFixed(1)}</span></div><div class="loc-tag">${affected.length} APIs × risk</div></td>
            <td>
              <div style="margin-bottom:6px;"><span class="badge badge-${safeToken(n.severity, 'LOW')}">${esc(n.severity || 'LOW')} · ${affected.length || (n.impactMap ? n.impactMap.length : 0)} REST APIs at risk</span></div>
              ${affected.length ? `<div class="priority-routes" style="margin-bottom:6px;">${affected.slice(0, 6).map(a => `<span class="route-chip"><span class="badge verb-${safeToken(a.verb, 'GET')}" style="padding:1px 5px;font-size:0.65rem;">${esc(a.verb)}</span> ${esc(a.path || a.label)}</span>`).join('')}</div>` : ''}
              ${rootNulls.length ? `<details><summary style="cursor:pointer;font-size:0.78rem;color:var(--primary);font-weight:600;">${rootNulls.length} root-cause null defect(s) &amp; call paths</summary>
                <ul style="margin:6px 0;padding-left:1.2rem;font-size:0.78rem;">${rootNulls.slice(0, 5).map(r => `<li><strong>${esc(r.ruleId)}</strong> ${esc(r.message)}${r.location ? ` (<code>${esc(r.location.path)}:${r.location.startLine}</code>)` : ''}</li>`).join('')}</ul>
                ${renderSnippet(firstLoc)}
                ${affected.length ? `<div style="font-size:0.75rem;color:var(--text-muted);margin-top:4px;"><strong>Example call path:</strong> <span class="mono">${esc(affected[0].chain.map(c => splitMethod(c).short).join(' → '))}</span></div>` : ''}
              </details>` : ''}
            </td>
          </tr>`;
        }).join('') : `<tr><td colspan="4" class="empty-state">No architectural hotspots above threshold.</td></tr>`}</tbody>`;
      renderPager('hotspotsPager', 'hotspots', hs.length);
    });
  }

  function renderMethods() {
    panel('riskTable', () => {
      const q = state.search.toLowerCase();
      const items = Object.values(nodes).filter(n => {
        if (!state.includeExternal && String(n.methodId || '').startsWith('ext#')) return false;
        if (state.methodLevel !== 'ALL' && n.riskLevel !== state.methodLevel) return false;
        if (!q) return true;
        return (n.methodId || '').toLowerCase().includes(q);
      });
      const { col, dir } = state.sort.methods;
      const mul = dir === 'asc' ? 1 : -1;
      items.sort((a, b) => col === 'method'
        ? mul * String(a.methodId || '').localeCompare(String(b.methodId || ''))
        : mul * (Number(a.adjustedRisk || 0) - Number(b.adjustedRisk || 0)));

      const start = (state.pages.methods - 1) * state.pageSize;
      const slice = items.slice(start, start + state.pageSize);
      document.getElementById('riskTable').innerHTML = `
        <thead><tr>
          <th style="width:38%"><button type="button" class="sort-btn" data-sort-key="methods" data-sort-col="method">Method Signature ${sortIndicator('methods', 'method')}</button></th>
          <th style="width:28%"><button type="button" class="sort-btn" data-sort-key="methods" data-sort-col="score">Risk Level &amp; Factors ${sortIndicator('methods', 'score')}</button></th>
          <th>Downstream API Blast Impact</th>
        </tr></thead>
        <tbody>${slice.length ? slice.map(n => {
          const rs = reasons[n.methodId] || [];
          const methodFindings = (evidenceByMethod.get(n.methodId) || []).filter(f => f.ruleId !== 'NG005');
          const grouped = new Map();
          for (const f of methodFindings) {
            const key = (f.ruleId || '') + '|' + (f.message || '');
            if (!grouped.has(key)) grouped.set(key, { ruleId: f.ruleId, message: f.message, path: f.location ? f.location.path : '', lines: [] });
            if (f.location && f.location.startLine) grouped.get(key).lines.push(f.location.startLine);
          }
          const groupedList = [...grouped.values()];
          const impact = n.impactMap || [];
          const m = splitMethod(n.methodId);
          const score = Number(n.adjustedRisk || 0);
          return `<tr>
            <td><div class="method-title mono" title="${esc(n.methodId)}">${esc(m.short)}</div><div class="pkg-sub">${esc(m.pkg || 'project')}</div>${methodFindings.length ? `<div style="margin-top:6px;"><button type="button" class="btn btn-ghost btn-xs" data-focus-method="${esc(n.methodId)}">Inspect ${methodFindings.length} finding(s) &amp; code</button></div>` : ''}</td>
            <td>
              <div style="display:flex;align-items:center;gap:6px;margin-bottom:6px;">
                <span class="badge badge-${safeToken(n.riskLevel, 'LOW')}">${esc(n.riskLevel)}</span>
                <span class="badge badge-neutral">Score: ${score.toFixed(1)}</span>
              </div>
              ${(groupedList.length || rs.length) ? `<details><summary style="font-size:0.76rem;cursor:pointer;color:var(--primary);font-weight:600;">${methodFindings.length ? `${methodFindings.length} defect(s)` : ''}${methodFindings.length && rs.length ? ' · ' : ''}${rs.length ? `${rs.length} score factor(s)` : ''}</summary>
                ${groupedList.length ? `<ul style="font-size:0.75rem;padding-left:1.1rem;color:var(--text-main);margin:0.4rem 0;">${groupedList.slice(0, 6).map(g => {
                  const uniqueLines = [...new Set(g.lines)];
                  const locText = g.path && uniqueLines.length ? ` (<code>${esc(g.path.split('/').pop())}:${uniqueLines.join(', ')}</code>)` : '';
                  const countTag = uniqueLines.length > 1 ? ` <span class="badge badge-neutral" style="padding:1px 5px;font-size:0.66rem;">×${uniqueLines.length}</span>` : '';
                  return `<li><strong>${esc(g.ruleId)}</strong> ${esc(g.message)}${countTag}${locText}</li>`;
                }).join('')}${groupedList.length > 6 ? `<li class="loc-tag">+${groupedList.length - 6} more — click "Inspect finding(s) &amp; code"</li>` : ''}</ul>` : ''}
                ${rs.length ? `<ul style="font-size:0.74rem;padding-left:1.1rem;color:var(--text-muted);margin:0.35rem 0 0;">${rs.map(r => `<li>${esc(r)}</li>`).join('')}</ul>` : ''}
              </details>` : `<span style="font-size:0.74rem;color:var(--text-muted)">No intrinsic warnings</span>`}
            </td>
            <td>${impact.length ? `<div style="display:flex;flex-direction:column;gap:4px;"><div style="font-size:0.75rem;font-weight:600;color:var(--danger)">Affects ${impact.length} API Endpoint(s)</div><div style="display:flex;flex-wrap:wrap;gap:4px;">${impact.map(c => `<span class="badge badge-${safeToken(c.severity, 'HIGH')}">${esc(c.severity)}: ${esc(splitMethod(c.entryPoint).short)}</span>`).join('')}</div></div>` : `<span class="badge badge-LOW">Isolated (0 APIs affected)</span>`}</td>
          </tr>`;
        }).join('') : `<tr><td colspan="3" class="empty-state">No methods match the current filter.</td></tr>`}</tbody>`;
      renderPager('methodsPager', 'methods', items.length);
    });
  }

  function renderMemory() {
    panel('memoryTable', () => {
      const m = data.memoryInsights;
      if (!m) { document.getElementById('memoryVisual').textContent = 'Memory inventory unavailable in this report.'; return; }
      const bars = [
        ['Object allocation sites', m.objectAllocationSites],
        ['Array allocation sites', m.arrayAllocationSites],
        ['Allocation sites inside loops', m.loopAllocationSites]
      ];
      const max = Math.max(1, ...bars.map(b => b[1]));
      document.getElementById('memoryVisual').innerHTML = `<div class="card-header"><div><h3 class="card-title">Allocation source inventory</h3><p class="card-subtitle">${esc(m.bodiesInspected)} bodies inspected; ${esc(m.bodiesUnavailable)} unavailable. Loop sites overlap object and array counts. Zero signals do not establish leak freedom.</p></div></div><svg viewBox="0 0 760 155" role="img" aria-label="Source allocation site counts" style="width:100%;max-width:900px">${bars.map(([label, count], i) => `<text x="12" y="${30 + i * 45}" fill="var(--text-main)" font-size="14">${esc(label)}</text><rect x="270" y="${13 + i * 45}" width="${count / max * 410}" height="24" rx="4" fill="var(--primary)"/><text x="${280 + count / max * 410}" y="${30 + i * 45}" fill="var(--text-main)" font-size="14">${count}</text>`).join('')}</svg>`;
      const sites = m.reviewSites || [];
      const paths = {
        'Thread-local retention': 'Worker thread → ThreadLocal value → application object',
        'Static collection retention': 'Class / static field → collection entry → application object',
        'Allocation inside loop': 'Loop iteration → new object / array → lifetime to review'
      };
      document.getElementById('memoryMap').innerHTML = [...new Set(sites.map(site => site.kind))].map(kind => `<div style="padding:14px;margin:10px 0;border:1px solid var(--border);border-radius:8px;background:var(--bg-elevated);"><strong>${esc(kind)}</strong><p class="card-subtitle" style="margin:4px 0;">${esc(paths[kind] || '')}</p><span class="badge badge-neutral">${sites.filter(site => site.kind === kind).length} candidate sites; no confirmed leak</span></div>`).join('') || '<div class="empty-state">No supported signals found. Runtime leak status remains unmeasured.</div>';
      const q = state.search.toLowerCase();
      const visible = sites.filter(site => !q || Object.values(site).join(' ').toLowerCase().includes(q));
      const grouped = new Map();
      for (const site of visible) {
        const key = (site.kind || '') + '|' + (site.location || '') + '|' + (site.symbol || '');
        if (!grouped.has(key)) grouped.set(key, { ...site, count: 0 });
        grouped.get(key).count++;
      }
      const rows = [...grouped.values()];
      const table = document.getElementById('memoryTable');
      table.classList.add('memory-table');
      table.innerHTML = '<thead><tr><th style="width:16%">Review signal</th><th style="width:30%">Source</th><th style="width:22%">Symbol / enclosing method</th><th style="width:32%">Review guidance</th></tr></thead><tbody>' + rows.map(site => {
        const m = splitMethod(site.symbol);
        const countBadge = site.count > 1 ? ` <span class="badge badge-neutral" style="padding:1px 5px;font-size:0.66rem;">×${site.count}</span>` : '';
        const locMatch = /^(.*):(\d+)$/.exec(site.location || '');
        const snip = locMatch ? renderSnippet({ path: locMatch[1], startLine: Number(locMatch[2]) }) : '';
        return `<tr><td><span class="badge badge-MEDIUM">${esc(site.kind)}</span>${countBadge}</td><td class="mono">${esc(site.location)}</td><td><div class="method-title mono">${esc(m.short)}</div>${m.pkg ? `<div class="pkg-sub">${esc(m.pkg)}</div>` : ''}</td><td><div>${esc(site.guidance)}</div>${snip}</td></tr>`;
      }).join('') + (rows.length ? '' : '<tr><td colspan="4" class="empty-state">No matching source sites.</td></tr>') + '</tbody>';
    });
  }

  function renderCoverage() {
    panel('coverageTable', () => {
      const coverage = data.coverageSummary || { status: 'NOT_AVAILABLE', reason: 'No JaCoCo XML supplied.' };
      document.getElementById('coverageStatus').textContent = coverage.status + ' — ' + coverage.reason + (coverage.reportPath ? ' Report: ' + coverage.reportPath + ' Modified: ' + coverage.modifiedAt : '');
      const counterLabel = c => c ? (typeof c.percent === 'number' ? c.percent.toFixed(1) + '%' : 'N/A') + ' (' + c.covered + ' covered, ' + c.missed + ' missed)' : 'N/A';
      document.getElementById('coverageTotals').innerHTML = Object.entries(coverage.counters || {}).map(([k, v]) => `<div class="kpi-box"><span class="kpi-label">${esc(k)}</span><span class="kpi-val">${typeof v.percent === 'number' ? v.percent.toFixed(1) + '%' : 'N/A'}</span><span class="kpi-sub">${esc(v.covered)} covered · ${esc(v.missed)} missed</span></div>`).join('');
      const q = state.search.toLowerCase();
      const sources = (coverage.sources || []).filter(x => !q || x.path.toLowerCase().includes(q));
      const covColor = pct => pct >= 80 ? 'var(--success)' : pct >= 60 ? 'var(--warning)' : 'var(--danger)';
      const covCell = c => {
        if (!c || typeof c.percent !== 'number') return '<span class="loc-tag">N/A</span>';
        const pct = Math.max(0, Math.min(100, c.percent));
        return `<div class="meter-row"><div class="meter-track"><div class="meter-fill" style="width:${pct.toFixed(1)}%;background:${covColor(pct)}"></div></div><strong class="mono">${pct.toFixed(1)}%</strong></div><div class="loc-tag">${esc(c.covered)} covered · ${esc(c.missed)} missed</div>`;
      };
      document.getElementById('coverageTable').innerHTML = '<thead><tr><th style="min-width:280px">Report source path</th><th style="min-width:175px">Line coverage</th><th>Uncovered lines</th><th>Partially covered lines</th></tr></thead><tbody>' + (sources.length ? sources.map(x => '<tr><td class="mono" style="white-space:nowrap;">' + esc(x.path) + '</td><td>' + covCell((x.counters || {}).LINE) + '</td><td class="mono">' + esc((x.missedLines || []).join(', ')) + '</td><td class="mono">' + esc((x.partialLines || []).join(', ')) + '</td></tr>').join('') : '<tr><td colspan="4" class="empty-state">No coverage source rows available.</td></tr>') + '</tbody>';
    });
  }

  function renderFixes() {
    panel('fixTable', () => {
      const guidance = {
        NG201: 'Batch or prefetch external and database operations to avoid repeated I/O inside the loop.',
        NG202: 'Preserve exception context and handle or propagate the failure explicitly.',
        NG203: 'Remove shared mutable request state or protect concurrent access.',
        NG204: 'Route persistence access through the service boundary.',
        NG205: 'Break the dependency cycle with a narrower interface or separated responsibility.',
        NG206: 'Close resources on every exit path, preferably with try-with-resources.',
        NG301: 'Align endpoint implementation and declared API contract.',
        NG302: 'Align endpoint implementation and declared API contract.'
      };
      const fixes = data.findings.map(f => {
        const security = String(f.ruleId).startsWith('NG4');
        const maintain = ['NG204', 'NG205'].includes(f.ruleId);
        return {
          category: security ? 'Security' : maintain ? 'Maintainability' : 'Reliability',
          source: 'NullGuard',
          rule: f.ruleId,
          severity: f.severity,
          message: f.message,
          location: f.location ? f.location.path + ':' + f.location.startLine : f.methodId,
          locObj: f.location || null,
          rawFinding: f,
          fix: security ? 'Review the Reachable CVEs tab for advisory-specific fixed versions; verify compatibility and rerun the scan.'
            : guidance[f.ruleId] || ''
        };
      }).concat((sast.findings || []).map(f => ({
        category: f.category === 'SECURITY' ? 'Security' : f.category === 'BAD_PRACTICE' ? 'Maintainability' : 'Bug',
        source: 'SpotBugs',
        rule: f.type,
        severity: f.severity,
        message: f.message,
        location: f.path + (f.line > 0 ? ':' + f.line : ''),
        locObj: f.path && f.line > 0 ? { path: f.path, startLine: f.line } : null,
        rawFinding: null,
        fix: 'Inspect this SpotBugs rule and source location; correct the flagged operation and verify with a regression test.'
      })));
      const counts = {};
      fixes.forEach(f => { counts[f.category] = (counts[f.category] || 0) + 1; });
      document.getElementById('fixCounts').innerHTML = Object.keys(counts).length
        ? Object.entries(counts).map(([k, v]) => `<div class="kpi-box"><span class="kpi-label">${esc(k)}</span><span class="kpi-val">${v}</span><span class="kpi-sub">Review items</span></div>`).join('')
        : '<div class="kpi-box"><span class="kpi-label">Status</span><span class="kpi-val">0</span><span class="kpi-sub">No findings reported (not proof of complete coverage)</span></div>';
      const q = state.search.toLowerCase();
      const visible = fixes.filter(f => {
        if (state.fixCat !== 'ALL' && f.category !== state.fixCat) return false;
        return !q || [f.category, f.source, f.rule, f.severity, f.location, f.message, f.fix].join(' ').toLowerCase().includes(q);
      });
      const start = (state.pages.fixes - 1) * state.pageSize;
      const slice = visible.slice(start, start + state.pageSize);
      document.getElementById('fixTable').innerHTML = '<thead><tr><th style="width:120px">Category</th><th style="width:110px">Rule</th><th style="min-width:220px">Location</th><th>Finding &amp; Concrete Remediation</th></tr></thead><tbody>' + (slice.length ? slice.map(f => {
        const concrete = f.rawFinding ? concreteFixBlock(f.rawFinding) : '';
        const snip = renderSnippet(f.locObj);
        const fallback = !concrete && f.fix ? `<div class="fix-box"><div class="fix-box-title">Recommended Fix</div><div>${esc(f.fix)}</div></div>` : '';
        return `<tr>
          <td><span class="badge badge-neutral">${esc(f.category)}</span><div class="loc-tag">${esc(f.source)}</div></td>
          <td><span class="badge badge-${safeToken(f.severity, 'neutral')}">${esc(f.rule)}</span><div class="loc-tag">${esc((f.severity || '').toUpperCase())}</div></td>
          <td class="mono" style="white-space:nowrap;">${esc(f.location)}</td>
          <td><div style="font-weight:600;color:var(--text-main);">${esc(f.message)}</div>${snip}${concrete || fallback}</td>
        </tr>`;
      }).join('') : '<tr><td colspan="4" class="empty-state">No remediation items match the current filter.</td></tr>') + '</tbody>';
      renderPager('fixesPager', 'fixes', visible.length);
    });
  }

  function renderActiveTab() {
    switch (state.tab) {
      case 'overview': renderAllFindings(); renderSuggestions(); break;
      case 'memory': renderMemory(); break;
      case 'coverage': renderCoverage(); break;
      case 'qualityfixes': renderFixes(); break;
      case 'quality': renderQuality(); break;
      case 'cves': renderCves(); break;
      case 'sast': renderSast(); break;
      case 'swagger': renderSwaggerPaths(); break;
      case 'apis': renderApis(); break;
      case 'hotspots': renderHotspots(); break;
      case 'explorer': renderMethods(); break;
      default: break;
    }
  }

  function closeSidebar() {
    const sb = document.querySelector('.sidebar');
    const bd = document.getElementById('sidebarBackdrop');
    if (sb) sb.classList.remove('open');
    if (bd) bd.classList.remove('open');
  }

  const TAB_SUBTITLES = {
    overview: 'Unified null-safety, architecture reliability, OpenAPI 3.0 contracts, SAST, and reachable CVE posture',
    quality: 'Static architecture, reliability, and OpenAPI contract drift rules (NG201–NG206, NG301–NG302)',
    qualityfixes: 'Inline source snippets and concrete remediation guidance across NullGuard and SpotBugs findings',
    cves: '3-tier call-graph reachable dependency advisories (NG401–NG403)',
    sast: 'Bytecode-level SpotBugs + FindSecBugs security analysis',
    memory: 'Static allocation and retention review signals (runtime profiling required to confirm leaks)',
    coverage: 'Imported JaCoCo line and branch coverage metrics',
    swagger: 'Statically extracted OpenAPI 3.0.3 operations, DTO schemas, and blast-radius telemetry',
    apis: 'End-to-end controller-to-repository call paths and propagated API risk',
    hotspots: 'High-impact methods whose failure cascades across multiple REST endpoints',
    explorer: 'Per-method intrinsic risk, propagated risk, and downstream API impact',
    raw: 'Embedded machine-readable NullGuard report and OpenAPI 3.0.3 JSON'
  };

  function showTab(id) {
    state.tab = id;
    document.querySelectorAll('.content').forEach(el => el.classList.remove('active'));
    document.querySelectorAll('.nav-item').forEach(el => {
      el.classList.remove('active');
      el.setAttribute('aria-selected', 'false');
      el.tabIndex = -1;
    });
    const target = document.getElementById(id);
    if (target) {
      target.classList.add('active');
      target.setAttribute('aria-labelledby', 'nav-' + id);
    }
    const navEl = document.getElementById('nav-' + id);
    if (navEl) {
      navEl.classList.add('active');
      navEl.setAttribute('aria-selected', 'true');
      navEl.setAttribute('aria-controls', id);
      navEl.tabIndex = 0;
      const titleSpan = navEl.querySelector('span');
      if (titleSpan) document.getElementById('pageTitle').textContent = titleSpan.textContent;
    }
    const subEl = document.getElementById('pageSub');
    if (subEl && TAB_SUBTITLES[id]) subEl.textContent = TAB_SUBTITLES[id];
    closeSidebar();
    renderActiveTab();
  }

  /* Delegated event handling (CSP-safe: zero inline onclick) */
  document.addEventListener('click', e => {
    const focusClassBtn = e.target.closest('[data-focus-class]');
    if (focusClassBtn) {
      const cls = focusClassBtn.getAttribute('data-focus-class') || '';
      const searchEl = document.getElementById('gSearch');
      state.search = cls;
      state.findingFilter = 'ALL';
      state.pages.findings = 1;
      if (searchEl) searchEl.value = cls;
      document.querySelectorAll('#findingFilterPills .pill').forEach(p => {
        const active = p.getAttribute('data-filter-val') === 'ALL';
        p.classList.toggle('active', active);
        p.setAttribute('aria-pressed', String(active));
      });
      renderAllFindings();
      requestAnimationFrame(() => document.getElementById('allFindingsTable')?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
      return;
    }

    const focusBtn = e.target.closest('[data-focus-method]');
    if (focusBtn) {
      const mId = focusBtn.getAttribute('data-focus-method') || '';
      const searchEl = document.getElementById('gSearch');
      state.search = mId;
      state.findingFilter = 'NULL';
      state.pages.findings = 1;
      if (searchEl) searchEl.value = mId;
      document.querySelectorAll('#findingFilterPills .pill').forEach(p => {
        const active = p.getAttribute('data-filter-val') === 'NULL';
        p.classList.toggle('active', active);
        p.setAttribute('aria-pressed', String(active));
      });
      showTab('overview');
      requestAnimationFrame(() => document.getElementById('allFindingsTable')?.scrollIntoView({ behavior: 'smooth', block: 'start' }));
      return;
    }

    const navBtn = e.target.closest('[data-nav]');
    if (navBtn) { showTab(navBtn.getAttribute('data-nav')); return; }

    const jumpBtn = e.target.closest('[data-jump-tab]');
    if (jumpBtn) {
      const tab = jumpBtn.getAttribute('data-jump-tab');
      const flt = jumpBtn.getAttribute('data-jump-filter');
      if (tab === 'overview' && flt) {
        state.findingFilter = flt;
        state.pages.findings = 1;
        document.querySelectorAll('#findingFilterPills .pill').forEach(p => {
          const active = p.getAttribute('data-filter-val') === flt;
          p.classList.toggle('active', active);
          p.setAttribute('aria-pressed', String(active));
        });
      } else if (tab === 'quality' && flt) {
        state.qualityFilter = flt;
        document.querySelectorAll('#qualityFilterPills .pill').forEach(p => {
          const active = p.getAttribute('data-filter-val') === flt;
          p.classList.toggle('active', active);
          p.setAttribute('aria-pressed', String(active));
        });
      }
      showTab(tab);
      return;
    }

    const filterBtn = e.target.closest('[data-filter-group]');
    if (filterBtn) {
      const group = filterBtn.getAttribute('data-filter-group');
      const val = filterBtn.getAttribute('data-filter-val');
      const container = filterBtn.closest('.filter-pills');
      if (container) {
        container.querySelectorAll('.pill').forEach(p => {
          p.classList.remove('active');
          p.setAttribute('aria-pressed', 'false');
        });
      }
      filterBtn.classList.add('active');
      filterBtn.setAttribute('aria-pressed', 'true');
      if (group === 'finding') { state.findingFilter = val; state.pages.findings = 1; renderAllFindings(); }
      else if (group === 'findingSev') { state.findingSev = val; state.pages.findings = 1; renderAllFindings(); }
      else if (group === 'fixCat') { state.fixCat = val; state.pages.fixes = 1; renderFixes(); }
      else if (group === 'quality') { state.qualityFilter = val; renderQuality(); }
      else if (group === 'cve') { state.cveFilter = val; renderCves(); }
      else if (group === 'swaggerVerb') { state.swaggerVerb = val; renderSwaggerPaths(); }
      else if (group === 'methodLevel') { state.methodLevel = val; state.pages.methods = 1; renderMethods(); }
      return;
    }

    const sortBtn = e.target.closest('[data-sort-key]');
    if (sortBtn) {
      const key = sortBtn.getAttribute('data-sort-key');
      const col = sortBtn.getAttribute('data-sort-col');
      const current = state.sort[key];
      if (current.col === col) current.dir = current.dir === 'asc' ? 'desc' : 'asc';
      else { current.col = col; current.dir = 'desc'; }
      state.pages[key] = 1;
      renderActiveTab();
      return;
    }

    const pageBtn = e.target.closest('[data-page-key]');
    if (pageBtn) {
      const key = pageBtn.getAttribute('data-page-key');
      const dir = Number(pageBtn.getAttribute('data-page-dir'));
      state.pages[key] = Math.max(1, (state.pages[key] || 1) + dir);
      renderActiveTab();
      return;
    }

    const copyBtn = e.target.closest('[data-copy]');
    if (copyBtn) {
      const text = copyBtn.getAttribute('data-copy');
      if (navigator.clipboard && navigator.clipboard.writeText) {
        navigator.clipboard.writeText(text).then(() => showToast('Finding copied to clipboard')).catch(() => showToast('Copy unavailable'));
      }
      return;
    }

    const exportBtn = e.target.closest('[data-export]');
    if (exportBtn) {
      const kind = exportBtn.getAttribute('data-export');
      if (kind === 'findings') {
        const list = getFilteredFindings();
        downloadCsv('nullguard-findings.csv',
          ['Rule', 'Severity', 'Method', 'Path', 'Line', 'Message'],
          list.map(f => [f.ruleId, f.severity, f.methodId, f.location ? f.location.path : '', f.location ? f.location.startLine : '', f.message]));
      } else if (kind === 'cves') {
        const vulns = cve.vulnerabilities || [];
        downloadCsv('nullguard-cves.csv',
          ['Advisory', 'Severity', 'Dependency', 'Version', 'Reachability', 'FixedVersion', 'Summary'],
          vulns.map(v => [v.cveId, v.severity, v.dependency, v.version, v.reachability, v.fixedVersion || '', v.summary]));
      } else if (kind === 'fixes') {
        const rows = data.findings.map(f => [
          String(f.ruleId).startsWith('NG4') ? 'Security' : ['NG204', 'NG205'].includes(f.ruleId) ? 'Maintainability' : 'Reliability',
          'NullGuard', f.ruleId, f.severity, f.location ? f.location.path + ':' + f.location.startLine : f.methodId, f.message
        ]).concat((sast.findings || []).map(f => [
          f.category === 'SECURITY' ? 'Security' : f.category === 'BAD_PRACTICE' ? 'Maintainability' : 'Bug',
          'SpotBugs', f.type, f.severity, f.path + (f.line > 0 ? ':' + f.line : ''), f.message
        ])).filter(r => state.fixCat === 'ALL' || r[0] === state.fixCat);
        downloadCsv('nullguard-fixes.csv', ['Category', 'Source', 'Rule', 'Severity', 'Location', 'Finding'], rows);
      }
      return;
    }

    const swaggerToggle = e.target.closest('[data-swagger-toggle]');
    if (swaggerToggle) {
      const openState = swaggerToggle.getAttribute('data-swagger-toggle') === 'open';
      document.querySelectorAll('#swaggerPaths details.op-card').forEach(d => { d.open = openState; });
      return;
    }

    const actionBtn = e.target.closest('[data-action]');
    if (actionBtn) {
      const act = actionBtn.getAttribute('data-action');
      if (act === 'theme') {
        const curr = document.documentElement.getAttribute('data-theme');
        applyTheme(curr === 'dark' ? 'light' : 'dark');
      } else if (act === 'print') {
        window.print();
      } else if (act === 'menu') {
        document.querySelector('.sidebar')?.classList.toggle('open');
        document.getElementById('sidebarBackdrop')?.classList.toggle('open');
      } else if (act === 'close-menu') {
        closeSidebar();
      } else if (act === 'copy-oas') {
        navigator.clipboard?.writeText(JSON.stringify(oas, null, 2))
          .then(() => showToast('Copied OpenAPI JSON to clipboard')).catch(() => {});
      } else if (act === 'toggle-external') {
        state.includeExternal = !state.includeExternal;
        state.pages.methods = 1;
        actionBtn.classList.toggle('active', state.includeExternal);
        actionBtn.setAttribute('aria-pressed', String(state.includeExternal));
        renderMethods();
      } else if (act === 'raw-oas') {
        document.getElementById('rawDump').textContent = JSON.stringify(oas, null, 2);
      } else if (act === 'raw-full') {
        document.getElementById('rawDump').textContent = JSON.stringify(data, null, 2);
      }
    }
  });

  document.addEventListener('change', e => {
    const sel = e.target.closest('[data-pagesize]');
    if (sel) {
      state.pageSize = Number(sel.value) || 50;
      const key = sel.getAttribute('data-pagesize');
      state.pages[key] = 1;
      renderActiveTab();
    }
  });

  let searchTimer = null;
  const searchInput = document.getElementById('gSearch');
  searchInput.addEventListener('input', e => {
    clearTimeout(searchTimer);
    searchTimer = setTimeout(() => {
      state.search = e.target.value || '';
      state.pages.findings = 1;
      state.pages.methods = 1;
      state.pages.hotspots = 1;
      state.pages.fixes = 1;
      renderActiveTab();
    }, 150);
  });

  document.addEventListener('keydown', e => {
    const navItem = e.target.closest('.nav-item');
    if (navItem && ['ArrowDown', 'ArrowUp', 'ArrowRight', 'ArrowLeft', 'Home', 'End'].includes(e.key)) {
      const visibleNav = Array.from(document.querySelectorAll('.nav-item'));
      const current = visibleNav.indexOf(navItem);
      let next = current;
      if (e.key === 'ArrowDown' || e.key === 'ArrowRight') next = (current + 1) % visibleNav.length;
      if (e.key === 'ArrowUp' || e.key === 'ArrowLeft') next = (current - 1 + visibleNav.length) % visibleNav.length;
      if (e.key === 'Home') next = 0;
      if (e.key === 'End') next = visibleNav.length - 1;
      e.preventDefault();
      visibleNav[next].focus();
      visibleNav[next].click();
      return;
    }
    const pillCard = e.target.closest('.pillar-card.clickable');
    if (pillCard && (e.key === 'Enter' || e.key === ' ')) {
      e.prevent();
      pillCard.click();
      return;
    }
    if (e.key === '/' && document.activeElement !== searchInput && !['INPUT', 'TEXTAREA', 'SELECT'].includes(document.activeElement?.tagName)) {
      e.preventDefault();
      searchInput.focus();
    } else if (e.key === 'Escape' && document.activeElement === searchInput && searchInput.value) {
      searchInput.value = '';
      state.search = '';
      state.pages.findings = 1;
      state.pages.methods = 1;
      state.pages.hotspots = 1;
      state.pages.fixes = 1;
      renderActiveTab();
    }
  });

  showTab('overview');
  if (/^#finding-[0-9]+$/.test(location.hash)) {
    requestAnimationFrame(() => document.getElementById(location.hash.slice(1))?.scrollIntoView({ block: 'center' }));
  }
})();
