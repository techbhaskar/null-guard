#!/usr/bin/env python3
"""Search historical NullGuard JSON reports using local embeddings and SochDB."""

import argparse
import json
import os
import re
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from threading import Lock
from urllib.parse import parse_qs, urlsplit

EMBEDDING_MODEL = "BAAI/bge-small-en-v1.5"
CORPUS_KEY = b"report-qa/v1/corpus"


def load_findings(paths):
    records = {}
    for path in dict.fromkeys(path.resolve() for path in paths):
        report = json.loads(path.read_text(encoding="utf-8-sig"))
        if isinstance(report, dict) and isinstance(report.get("findings"), list):
            projects = [report]
        elif isinstance(report, dict) and isinstance(report.get("projects"), list):
            projects = report["projects"]
        else:
            raise ValueError(f"{path}: expected a NullGuard JSON report")
        for project in projects:
            if not isinstance(project, dict) or not isinstance(project.get("findings"), list):
                raise ValueError(f"{path}: expected a findings array for each project")
            for finding in project["findings"]:
                if not isinstance(finding, dict) or not isinstance(finding.get("message"), str):
                    raise ValueError(f"{path}: expected a finding with a message")
                project_name = project.get("project")
                key = json.dumps([project_name, finding], sort_keys=True)
                if key not in records:
                    records[key] = {"report": str(path), "reports": [],
                                    "project": project_name, "finding": finding}
                reports = records[key]["reports"]
                if not reports or reports[-1] != str(path):
                    reports.append(str(path))
    return list(records.values())


def search(records, query, limit):
    if not records:
        return []
    model, index = build_index(records)
    return query_index(records, model, index, query, limit)


def build_index(records, cached_vectors=None):
    import numpy as np
    from fastembed import TextEmbedding
    from sochdb import vector

    model = TextEmbedding(model_name=EMBEDDING_MODEL)
    if cached_vectors is None:
        texts = [record.get("excerpt") or finding_excerpt(record["finding"]) for record in records]
        cached_vectors = list(model.passage_embed(texts))
    vectors = np.asarray(cached_vectors, dtype=np.float32)
    if os.name == "nt":
        # SochDB 0.8.3 calls the Unix-only os.uname before checking Windows.
        dll = Path(vector.__file__).parent / "lib" / "x86_64-pc-windows-msvc" / "sochdb_index.dll"
        if not dll.is_file():
            raise RuntimeError(f"SochDB's bundled Windows index library is missing: {dll}")
        original_find_library = vector._find_library
        vector._find_library = lambda: str(dll)
        try:
            index = vector.VectorIndex(dimension=vectors.shape[1])
        finally:
            vector._find_library = original_find_library
    else:
        index = vector.VectorIndex(dimension=vectors.shape[1])
    index.insert_batch(np.arange(len(records), dtype=np.uint64), vectors)
    return model, index


def finding_excerpt(finding):
    fields = [finding.get(name) for name in ("ruleId", "language", "severity", "message", "methodId")]
    location = finding.get("location") or {}
    fields.append(location.get("path"))
    return " ".join(str(field) for field in fields if field)


def report_corpus(directory, paths, version):
    from fastembed import TextEmbedding
    from sochdb import Database

    fingerprint = sha256(repr((EMBEDDING_MODEL, version)).encode()).hexdigest()
    with Database.open(str(directory / ".nullguard-report-qa")) as db:
        stored = db.get(CORPUS_KEY)
        if stored:
            corpus = json.loads(stored)
            if corpus["fingerprint"] == fingerprint:
                return corpus["records"], corpus["vectors"]

        records = load_findings(paths)
        for record in records:
            record["excerpt"] = finding_excerpt(record["finding"])
        vectors = []
        if records:
            model = TextEmbedding(model_name=EMBEDDING_MODEL)
            vectors = [vector.tolist() for vector in model.passage_embed(record["excerpt"] for record in records)]
        db.put(CORPUS_KEY, json.dumps(dict(fingerprint=fingerprint, records=records, vectors=vectors)).encode())
        return records, vectors


def query_index(records, model, index, query, limit):
    query_vector = next(model.query_embed(query))
    return [dict(records[int(row)], distance=float(distance))
            for row, distance in index.search(query_vector, k=min(limit, len(records)))]


def search_mode(query, mode):
    if mode != "auto":
        return mode
    question = " ".join(query.lower().replace("’", "").replace("'", "").rstrip("?.!").split())
    if re.fullmatch(r"(?:(?:what are|list|show(?: me)?) (?:the )?)?(?:existing|current|all|latest) findings", question):
        return "current"
    if re.fullmatch(
        r"(?:(?:whats|what is|show me whats) new|what changed|(?:show |list )?new findings)"
        r"(?: (?:in the latest (?:run|scan)|since the (?:last|previous) (?:run|scan)))?",
        question,
    ):
        return "changes"
    return "similar"


def serve_history(directory, port):
    directory = directory.resolve()
    page = directory / "nullguard-history.html"
    if not page.is_file():
        raise ValueError(f"Run the updated NullGuard analyzer to generate {page}")
    archive = re.compile(r"nullguard-(?:report-\d{8}_\d{6}(?:_\d+)?\.json|dashboard-(?:latest|\d{8}_\d{6}(?:_\d+)?)\.html)")
    snapshot = None
    index_lock = Lock()
    records = []
    model = index = None
    qa_snapshot = None
    qa_records = []
    qa_model = qa_index = None

    class HistoryHandler(BaseHTTPRequestHandler):
        def respond(self, status, body, content_type):
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(body)

        def report_paths(self):
            return sorted(path for path in directory.glob("nullguard-report-*.json")
                           if archive.fullmatch(path.name) and path.is_file()
                           and path.resolve().parent == directory)

        def lookup(self, query):
            nonlocal snapshot, records, model, index
            paths = self.report_paths()
            version = [(path, path.stat().st_mtime_ns, path.stat().st_size) for path in paths]
            if snapshot != version:
                updated = load_findings(paths)
                model, index = build_index(updated) if updated else (None, None)
                records, snapshot = updated, version
            matches = query_index(records, model, index, query, 5) if records else []
            for match in matches:
                match["reports"] = [Path(path).name for path in match["reports"]]
                match.pop("report")
            return matches

        def answer(self, query):
            nonlocal qa_snapshot, qa_records, qa_model, qa_index
            paths = self.report_paths()
            version = [(path, path.stat().st_mtime_ns, path.stat().st_size) for path in paths]
            if qa_snapshot != version:
                updated, vectors = report_corpus(directory, paths, version)
                qa_model, qa_index = build_index(updated, vectors) if updated else (None, None)
                qa_records, qa_snapshot = updated, version
            matches = query_index(qa_records, qa_model, qa_index, query, 3) if qa_records else []
            for match in matches:
                match["reports"] = [Path(path).name for path in match["reports"]]
                match.pop("report")
            if matches:
                best = matches[0]
                finding = best["finding"]
                location = finding.get("location") or {}
                source = f" at {location['path']}:{location.get('startLine', '?')}" if location.get("path") else ""
                message = (f"The closest reported finding{source} is “{finding['message']}”. "
                           f"It appears in {len(best['reports'])} saved scan(s).")
            else:
                message = "No saved findings are available to answer this question."
            return {"mode": "answer", "message": message, "matches": matches}

        def scan_answer(self, mode):
            selected = []
            for path in reversed(self.report_paths()):
                try:
                    findings = load_findings([path])
                except (ValueError, OSError):
                    continue
                selected.append((path, findings))
                if len(selected) == (1 if mode == "current" else 2):
                    break
            if not selected or (mode == "changes" and len(selected) < 2):
                message = ("No saved scan has finding data." if mode == "current"
                           else "Two saved scans with finding data are needed to show what is new.")
                return {"message": message, "matches": []}
            latest, findings = selected[0]
            result = {"report": latest.name, "matches": []}
            if mode == "changes":
                previous, previous_findings = selected[1]
                result["previous"] = previous.name
                known = {json.dumps([item["project"], item["finding"]], sort_keys=True)
                         for item in previous_findings}
                findings = [item for item in findings
                            if json.dumps([item["project"], item["finding"]], sort_keys=True) not in known]
            result["matches"] = [{"finding": item["finding"], "reports": [latest.name]} for item in findings]
            return result

        def do_GET(self):
            if self.headers.get("Host") != f"127.0.0.1:{self.server.server_port}":
                self.send_error(403)
                return
            url = urlsplit(self.path)
            if url.path == "/api/similar-findings":
                params = parse_qs(url.query)
                query = params.get("q", [""])[0].strip()
                mode = search_mode(query, params.get("mode", ["similar"])[0])
                status = 200
                try:
                    if mode not in ("current", "changes", "similar", "answer"):
                        status, result = 400, {"error": "Unknown search mode."}
                    elif len(query) > 500 or (mode in ("similar", "answer") and not query):
                        status, result = 400, {"error": "Enter a query between 1 and 500 characters."}
                    elif mode in ("current", "changes"):
                        result = dict(self.scan_answer(mode), mode=mode)
                    else:
                        with index_lock:
                            result = self.answer(query) if mode == "answer" else {"matches": self.lookup(query)}
                except ImportError:
                    status, result = 503, {"error": "Install scripts/requirements-sochdb.txt and retry."}
                except (OSError, ValueError, RuntimeError) as exc:
                    status, result = 500, {"error": f"Lookup failed: {exc}"}
                self.respond(status, json.dumps(result).encode(), "application/json")
                return
            name = url.path.removeprefix("/")
            if name in ("", page.name):
                file = page
            elif archive.fullmatch(name) or name in ("nullguard-report-latest.json", "nullguard-openapi.json"):
                file = directory / name
            else:
                self.send_error(404)
                return
            try:
                if file.resolve().parent != directory:
                    self.send_error(404)
                    return
                content = file.read_bytes()
                if file.name.startswith("nullguard-dashboard-") and file.suffix == ".html":
                    return_link = (
                        b'<a href="nullguard-history.html#lookup" style="position:fixed;bottom:16px;'
                        b'right:20px;z-index:9999;padding:8px 14px;border-radius:6px;background:#173659;'
                        b'color:white;font:14px system-ui">Back to search results</a>'
                    )
                    content = content.replace(b"</body>", return_link + b"</body>", 1)
            except OSError:
                self.send_error(404)
                return
            mime = "application/json" if file.suffix == ".json" else "text/html; charset=utf-8"
            self.respond(200, content, mime)

    with ThreadingHTTPServer(("127.0.0.1", port), HistoryHandler) as server:
        print(f"Open http://127.0.0.1:{server.server_port}/ for Run History and SochDB lookup.", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reports", nargs="*", type=Path, help="historical NullGuard JSON reports")
    parser.add_argument("--query", help="finding message or a description to search for")
    parser.add_argument("--limit", type=int, default=3, help="maximum results (default: 3)")
    parser.add_argument("--serve", type=Path, metavar="REPORT_DIRECTORY", help="serve Run History with SochDB lookup")
    parser.add_argument("--port", type=int, default=8765, help="local server port (default: 8765)")
    args = parser.parse_args()
    if args.serve is not None:
        if args.reports or args.query is not None or not 0 <= args.port <= 65535:
            parser.error("--serve takes a report directory and an optional valid --port")
        try:
            serve_history(args.serve, args.port)
        except (OSError, ValueError) as exc:
            parser.exit(1, f"Unable to serve Run History: {exc}\n")
        return
    if not args.reports or args.limit < 1 or not args.query or not args.query.strip():
        parser.error("provide reports, a nonempty query and a positive limit")

    try:
        results = search(load_findings(args.reports), args.query, args.limit)
    except ImportError as exc:
        parser.exit(1, f"{exc}\nInstall dependencies with python -m pip install -r scripts/requirements-sochdb.txt\n")
    except (OSError, ValueError, RuntimeError) as exc:
        parser.exit(1, f"Finding search failed: {exc}\n")
    print(json.dumps(results, indent=2))


if __name__ == "__main__":
    main()
