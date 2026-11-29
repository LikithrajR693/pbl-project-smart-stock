#!/usr/bin/env python3
"""Generate SmartStock documentation FROM THE ACTUAL REPO CONTENTS (Prompt 29).

Run from the repo root:   python scripts/generate_docs.py [--run-tests] [--root .]

Everything written is either (a) read from files found in the repo or (b) an
explicit "not detected / not run" statement. Nothing is claimed to be working or
deployed: "present in code" is never reported as "verified".

Outputs (docs/): API.md, ENVIRONMENT.md, ER_DIAGRAM.md, ARCHITECTURE.md,
FEATURE_STATUS.md, TESTING_REPORT.md; plus README.md (README.generated.md if a
README.md already exists, so nothing is overwritten).
Secrets: values from real .env files / plain properties are never printed.
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import re
import subprocess
import time
from pathlib import Path

SKIP = {"node_modules", ".git", "target", "__pycache__", "venv", ".venv", "dist", "build", ".idea", ".mvn"}
ARCHIVE_DIR = re.compile(r"c\s*\d+['’]?$", re.I)
SRC_SUFFIX = {".java", ".py", ".ts", ".tsx", ".js", ".jsx", ".sql"}
SECRET = re.compile(r"pass|secret|token|key|credential", re.I)


def walk(root: Path):
    for current, dirs, names in os.walk(root):
        dirs[:] = [name for name in dirs if name not in SKIP and not ARCHIVE_DIR.fullmatch(name)]
        for name in names:
            p = Path(current) / name
            if p.is_file() and p.stat().st_size < 1_000_000:
                yield p


def read(p: Path) -> str:
    return p.read_text(encoding="utf-8", errors="replace")


def rel(p: Path, root: Path) -> str:
    return str(p.relative_to(root)).replace("\\", "/")


# ---------------------------------------------------------------- components
def detect_components(root: Path, files: list) -> dict:
    c: dict = {"frontend": None, "backend": None, "ai_service": None, "sql": []}
    for p in files:
        n = p.name
        if n == "package.json" and not c["frontend"] and '"react"' in read(p):
            c["frontend"] = p.parent
        elif n in ("pom.xml", "build.gradle", "build.gradle.kts") and not c["backend"]:
            c["backend"] = p.parent
        elif n in ("requirements.txt", "pyproject.toml") and not c["ai_service"] and "fastapi" in read(p).lower():
            c["ai_service"] = p.parent
        elif p.suffix == ".sql":
            c["sql"].append(p)
    c["sql"].sort(key=lambda p: (
        int(re.match(r"(\d+)", p.name).group(1)) if re.match(r"(\d+)", p.name) else float("inf"),
        str(p).casefold(),
    ))
    return c


# ---------------------------------------------------------------- API
SPRING = re.compile(r"@(Get|Post|Put|Delete|Patch|Request)Mapping\s*(?:\(([^)]*)\))?")


def _spring_path(args):
    m = re.search(r'"([^"]*)"', args or "")
    return m.group(1) if m else ""


def spring_routes(text: str) -> list:
    if "@RestController" not in text and "@Controller" not in text:
        return []
    cm = re.search(r"\b(class|interface)\s+\w+", text)
    cpos = cm.start() if cm else 0
    base = ""
    for m in SPRING.finditer(text):
        if m.start() < cpos and m.group(1) == "Request":
            base = _spring_path(m.group(2))
    out = []
    for m in SPRING.finditer(text):
        if m.start() < cpos:
            continue
        verb = m.group(1).upper()
        if verb == "REQUEST":
            mm = re.search(r"RequestMethod\.(\w+)", m.group(2) or "")
            verb = mm.group(1) if mm else "ANY"
        rest = re.sub(r"@\w+(\([^)]*\))?\s*", "", text[m.end(): m.end() + 400])
        h = re.search(r"(\w+)\s*\(", rest)
        out.append((verb, (base + "/" + _spring_path(m.group(2)).lstrip("/")).replace("//", "/").rstrip("/") or "/",
                    h.group(1) if h else "?"))
    return out


def fastapi_routes(text: str) -> tuple:
    prefixes = {m.group(1): (re.search(r'prefix\s*=\s*["\']([^"\']*)', m.group(2)) or [None, ""])[1]
                for m in re.finditer(r"(\w+)\s*=\s*APIRouter\(([^)]*)\)", text)}
    routes = []
    decorator = re.compile(r"@(\w+)\.(get|post|put|delete|patch)\s*\(", re.I)
    for m in decorator.finditer(text):
        open_pos = m.end() - 1
        depth, quote, escaped = 1, None, False
        end = open_pos + 1
        while end < len(text) and depth:
            char = text[end]
            if quote:
                if escaped:
                    escaped = False
                elif char == "\\":
                    escaped = True
                elif char == quote:
                    quote = None
            elif char in ("'", '"'):
                quote = char
            elif char == "(":
                depth += 1
            elif char == ")":
                depth -= 1
            end += 1
        if depth:
            continue

        args = text[open_pos + 1:end - 1]
        path_match = re.search(r"""^\s*["']([^"']*)["']""", args)
        if not path_match:
            continue
        function = re.search(r"\b(?:async\s+)?def\s+(\w+)\s*\(", text[end:end + 600])
        if not function:
            continue
        router = m.group(1)
        path = (prefixes.get(router, "") + path_match.group(1)) or "/"
        routes.append((m.group(2).upper(), path, function.group(1), router))
    mounts = [m.group(0).strip() for m in re.finditer(r"[\w.]*include_router\([^\n]*", text)]
    return routes, mounts


def build_api(root, files, comp) -> tuple:
    spring, fast, mounts = [], [], []
    for p in files:
        if p.suffix == ".java":
            for v, path, h in spring_routes(read(p)):
                spring.append((v, path, h, rel(p, root)))
        elif p.suffix == ".py":
            r, m = fastapi_routes(read(p))
            fast += [(v, path, h, rel(p, root)) for v, path, h, _ in r]
            mounts += [(x, rel(p, root)) for x in m]
    md = ["# API documentation (extracted from source)", "",
          "Routes are read from annotations/decorators; request/response schemas are NOT extracted. "
          "If the AI service is running, its generated docs at `/docs` (OpenAPI) are the authoritative reference.", ""]
    for title, rows in (("Spring Boot endpoints", spring), ("FastAPI endpoints", fast)):
        md += [f"## {title}", ""]
        if rows:
            md += ["| Method | Path | Handler | File |", "|---|---|---|---|"]
            md += [f"| {v} | `{p}` | {h} | {f} |" for v, p, h, f in sorted(rows, key=lambda r: (r[3], r[1]))]
        else:
            md.append("None detected.")
        md.append("")
    if mounts:
        md += ["## FastAPI router mounting (prefixes added here are not resolved in the table above)", ""]
        md += [f"- `{m}` ({f})" for m, f in mounts] + [""]
    return "\n".join(md), len(spring), len(fast)


# ---------------------------------------------------------------- environment
def build_env(root, files) -> tuple:
    found: dict = {}

    def add(name, where, default=None):
        d = found.setdefault(name, {"where": set(), "default": default})
        d["where"].add(where)
        if default is not None:
            d["default"] = default

    for p in files:
        r, n = rel(p, root), p.name
        if n.startswith(".env"):
            example = n.endswith((".example", ".sample", ".template"))
            for line in read(p).splitlines():
                m = re.match(r"\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)", line)
                if m:
                    shown = m.group(2).strip() if example and not SECRET.search(m.group(1)) else None
                    add(m.group(1), r, shown)
        elif n.startswith("application") and p.suffix in (".properties", ".yml", ".yaml"):
            for m in re.finditer(r"\$\{([A-Za-z_][A-Za-z0-9_.]*)(?::([^}]*))?\}", read(p)):
                add(m.group(1), r, None if SECRET.search(m.group(1)) else (m.group(2) or None))
        elif p.suffix == ".py":
            t = read(p)
            for m in re.finditer(r"os\.(?:getenv|environ\.get)\(\s*[\"']([^\"']+)[\"'](?:\s*,\s*[\"']([^\"']*)[\"'])?", t):
                add(m.group(1), r, None if SECRET.search(m.group(1)) else m.group(2))
            for m in re.finditer(r"os\.environ\[\s*[\"']([^\"']+)[\"']\s*\]", t):
                add(m.group(1), r)
        elif p.suffix in (".ts", ".tsx", ".js", ".jsx"):
            for m in re.finditer(r"(?:import\.meta\.env|process\.env)\.([A-Z0-9_]+)", read(p)):
                add(m.group(1), r)
        elif p.suffix == ".java":
            for m in re.finditer(r"System\.getenv\(\s*\"([^\"]+)\"", read(p)):
                add(m.group(1), r)
    md = ["# Environment variables (extracted from source)", "",
          "Names come from `.env*` files, `${...}` placeholders in Spring config, `os.getenv`, "
          "`import.meta.env`/`process.env` and `System.getenv`. Defaults are shown only when visible in "
          "code/example files and the name is not secret-like. Real values are never printed.", ""]
    if found:
        md += ["| Variable | Default (if visible) | Found in |", "|---|---|---|"]
        for k in sorted(found):
            d = found[k]
            md.append(f"| `{k}` | {('`' + d['default'] + '`') if d['default'] else '-'} | {', '.join(sorted(d['where']))} |")
    else:
        md.append("None detected.")
    return "\n".join(md) + "\n", len(found)


# ---------------------------------------------------------------- ER diagram
def _split_top(body: str) -> list:
    parts, depth, cur = [], 0, ""
    for ch in body:
        depth += (ch == "(") - (ch == ")")
        if ch == "," and depth == 0:
            parts.append(cur.strip())
            cur = ""
        else:
            cur += ch
    return parts + ([cur.strip()] if cur.strip() else [])


def parse_sql(text: str) -> tuple:
    text = re.sub(r"--[^\n]*", "", text)
    text = re.sub(r"/\*.*?\*/", "", text, flags=re.S)
    tables, fks = {}, []
    for m in re.finditer(r"CREATE\s+TABLE\s+(?:IF\s+NOT\s+EXISTS\s+)?[`\"]?(\w+)[`\"]?\s*\(", text, re.I):
        i, depth = m.end(), 1
        while i < len(text) and depth:
            depth += (text[i] == "(") - (text[i] == ")")
            i += 1
        cols, pks = [], set()
        for part in _split_top(text[m.end(): i - 1]):
            up = part.upper()
            pk = re.match(r"(?:CONSTRAINT\s+\S+\s+)?PRIMARY\s+KEY\s*\(([^)]*)\)", part, re.I)
            fk = re.search(r"FOREIGN\s+KEY\s*\(([^)]*)\)\s*REFERENCES\s+[`\"]?(\w+)", part, re.I)
            if pk:
                pks |= {c.strip(" `\"") for c in pk.group(1).split(",")}
            elif fk:
                fks.append((m.group(1), fk.group(1).strip(" `\""), fk.group(2)))
            elif up.startswith(("UNIQUE", "KEY", "INDEX", "CONSTRAINT", "CHECK", "FULLTEXT")):
                continue
            else:
                tok = part.split()
                if len(tok) < 2:
                    continue
                name = tok[0].strip("`\"")
                ctype = re.sub(r"\W.*", "", tok[1]) or "col"
                if "PRIMARY KEY" in up:
                    pks.add(name)
                inl = re.search(r"REFERENCES\s+[`\"]?(\w+)", part, re.I)
                if inl:
                    fks.append((m.group(1), name, inl.group(1)))
                cols.append((name, ctype))
        tables[m.group(1)] = (cols, pks)
    for m in re.finditer(r"ALTER\s+TABLE\s+[`\"]?(\w+)[`\"]?.*?FOREIGN\s+KEY\s*\(([^)]*)\)\s*REFERENCES\s+[`\"]?(\w+)", text, re.I | re.S):
        fks.append((m.group(1), m.group(2).strip(" `\""), m.group(3)))
    return tables, fks


def build_er(root, comp) -> tuple:
    tables, fks = {}, []
    for p in comp["sql"]:
        t, f = parse_sql(read(p))
        tables.update(t)
        fks += f
    md = ["# ER diagram (extracted from `CREATE TABLE` statements)", "",
          "Only SQL files are parsed. Tables defined solely through JPA/Hibernate entities will not appear.", ""]
    if not tables:
        return "\n".join(md + ["No `CREATE TABLE` statements detected."]) + "\n", 0
    fkcols = {(t, c) for t, c, _ in fks}
    md += ["```mermaid", "erDiagram"]
    for t, (cols, pks) in tables.items():
        md.append(f"  {t} {{")
        for n, ty in cols:
            tag = " PK" if n in pks else (" FK" if (t, n) in fkcols else "")
            md.append(f"    {ty} {n}{tag}")
        md.append("  }")
    for t, c, parent in fks:
        md.append(f'  {parent} ||--o{{ {t} : "{c}"')
    md += ["```", "", f"Tables: {len(tables)}; foreign keys: {len(fks)}. SQL files read: "
           + ", ".join(rel(p, root) for p in comp["sql"])]
    return "\n".join(md) + "\n", len(tables)


# ---------------------------------------------------------------- architecture
def build_arch(root, files, comp) -> str:
    def grep(base, pat, suffixes):
        if not base:
            return None
        rx = re.compile(pat)
        for p in files:
            if base in p.parents and (p.suffix in suffixes or p.name.startswith("application") or p.name.startswith(".env")):
                m = rx.search(read(p))
                if m:
                    return f"{rel(p, root)}: {m.group(0)[:60]}"
        return None

    web = (".ts", ".tsx", ".js", ".jsx")
    edges = [
        ("Frontend", "Backend", grep(comp["frontend"], r"localhost:\d+|VITE_[A-Z_]*(?:API|URL)[A-Z_]*", web)),
        ("Backend", "AIService", grep(comp["backend"], r"localhost:8000|ai[._-]?service[^\n]{0,40}|AI_SERVICE[A-Z_]*", (".java", ".properties", ".yml"))),
        ("Backend", "MySQL", grep(comp["backend"], r"jdbc:mysql[^\s]*", (".properties", ".yml", ".java"))),
        ("AIService", "MySQL", grep(comp["ai_service"], r"pymysql|mysql\.connector|mysql\+\w+|aiomysql", (".py", ".env"))),
    ]
    names = {"Frontend": comp["frontend"], "Backend": comp["backend"], "AIService": comp["ai_service"]}
    md = ["# Architecture (components and links DETECTED in the repo)", "",
          "A link is drawn only when a matching string was found in source; the evidence is listed below. "
          "A missing link means 'not detected', not 'does not exist'.", "", "```mermaid", "flowchart LR"]
    for n, p in names.items():
        md.append(f'  {n}["{n}<br/>{rel(p, root) if p else "not detected"}"]')
    if comp["sql"]:
        md.append('  MySQL[("MySQL<br/>' + str(len(comp["sql"])) + ' SQL file(s)")]')
    for a, b, ev in edges:
        if ev:
            md.append(f"  {a} --> {b}")
    md += ["```", "", "## Evidence", ""]
    md += [f"- {a} -> {b}: {ev or 'not detected'}" for a, b, ev in edges]
    return "\n".join(md) + "\n"


# ---------------------------------------------------------------- tests & status
def find_tests(root, files) -> dict:
    t = {"java": [], "python": [], "js": []}
    for p in files:
        r = rel(p, root)
        if p.suffix == ".java" and "/src/test/" in "/" + r:
            t["java"].append(r)
        elif p.suffix == ".py" and (p.name.startswith("test_") or p.name.endswith("_test.py")):
            t["python"].append(r)
        elif re.search(r"\.(test|spec)\.(ts|tsx|js|jsx)$", p.name):
            t["js"].append(r)
    return t


def run_tests(comp) -> list:
    plans = []
    if comp["ai_service"]:
        plans.append(("ai-service", comp["ai_service"], ["python", "-m", "pytest", "-q"]))
    if comp["backend"]:
        plans.append(("backend", comp["backend"], ["mvn", "-q", "test"]))
    if comp["frontend"]:
        pj = json.loads(read(comp["frontend"] / "package.json") or "{}")
        if "test" in pj.get("scripts", {}):
            plans.append(("frontend", comp["frontend"], ["npm", "test", "--silent"]))
    out = []
    for name, cwd, cmd in plans:
        t0 = time.time()
        try:
            r = subprocess.run(cmd, cwd=cwd, capture_output=True, text=True, timeout=900)
            tail = "\n".join((r.stdout + r.stderr).strip().splitlines()[-15:])
            out.append((name, " ".join(cmd), r.returncode, round(time.time() - t0, 1), tail))
        except (FileNotFoundError, subprocess.TimeoutExpired) as e:
            out.append((name, " ".join(cmd), None, round(time.time() - t0, 1), f"NOT RUN: {type(e).__name__}: {e}"))
    return out


def build_testing(tests, results, ran) -> str:
    md = ["# Testing report", "", f"Generated {dt.datetime.now().isoformat(timespec='seconds')}.", "",
          "## Test files found", ""]
    md += [f"- {k}: {len(v)} file(s)" for k, v in tests.items()]
    md += ["", "## Test execution", ""]
    if not ran:
        md.append("**Tests were NOT run** (script invoked without `--run-tests`). No pass/fail claim is made.")
    elif not results:
        md.append("`--run-tests` was given but no runnable test command was detected. Nothing was run.")
    for name, cmd, code, secs, tail in results:
        status = "NOT RUN" if code is None else ("PASSED (exit 0)" if code == 0 else f"FAILED (exit {code})")
        md += [f"### {name}: {status}", f"Command: `{cmd}` ({secs}s)", "```", tail, "```", ""]
    md += ["Passing automated tests do not prove the features work end to end; see FEATURE_STATUS.md for manual checks."]
    return "\n".join(md) + "\n"


def build_status(root, files, comp, n_spring, n_fast, n_tables, tests) -> str:
    marks = re.compile(r"TODO|FIXME|NotImplementedError|UnsupportedOperationException|not implemented", re.I)
    hits = []
    for p in files:
        if p.suffix in SRC_SUFFIX:
            if p == root / "scripts" / "generate_docs.py":
                continue
            n = len(marks.findall(read(p)))
            if n:
                hits.append((n, rel(p, root)))
    hits.sort(reverse=True)
    schema = f"{n_tables} tables in {len(comp['sql'])} SQL file(s)" if n_tables else "not detected"
    md = ["# Feature status (inventory from code; NOT a verification)", "",
          "'Present in code' means the file/route/table exists. It does **not** mean it works. "
          "Fill the 'Verified by you' column after running each check.", "",
          "| Area | Present in code | Verified by you |", "|---|---|---|",
          f"| Frontend (React) | {'yes: ' + rel(comp['frontend'], root) if comp['frontend'] else 'not detected'} | |",
          f"| Spring Boot backend | {'yes: ' + rel(comp['backend'], root) + f' ({n_spring} endpoints)' if comp['backend'] else 'not detected'} | |",
          f"| FastAPI AI service | {'yes: ' + rel(comp['ai_service'], root) + f' ({n_fast} endpoints)' if comp['ai_service'] else 'not detected'} | |",
          f"| MySQL schema | {schema} | |",
          f"| Automated tests | {sum(len(v) for v in tests.values())} test file(s) | |",
          f"| Research harness (Prompt 28) | {'yes: ai-service/app/research' if (root / 'ai-service/app/research/simulator.py').exists() else 'not detected'} | |",
          "", "## Deployment", "", "**Not deployed.** This script does not deploy anything; no deployment has been verified.", "",
          "## Unfinished-work markers (TODO / FIXME / NotImplemented / 'not implemented')", ""]
    md += [f"- {n} x {f}" for n, f in hits[:40]] or ["None found."]
    md += ["", "## Manual verification checklist", "",
           "- [ ] MySQL: apply SQL files in order, confirm tables exist",
           "- [ ] Backend starts and connects to MySQL",
           "- [ ] AI service starts; `/docs` loads; one forecast/price/CAPI call returns data",
           "- [ ] Frontend starts and each page loads data from the backend",
           "- [ ] One end-to-end flow: add product -> record sale -> see alert/recommendation"]
    return "\n".join(md) + "\n"


# ---------------------------------------------------------------- README
def build_readme(root, comp) -> str:
    md = ["# SmartStock 2.0", "",
          "AI-assisted inventory and procurement decision support for small grocery/retail shops "
          "(college PBL project). This README was generated from the repo contents; it lists only what was detected.", "",
          "**Deployment status:** not deployed. Local demo only, and only after you verify the steps below.", "",
          "## Components detected", ""]
    for label, p in (("Frontend", comp["frontend"]), ("Backend", comp["backend"]), ("AI service", comp["ai_service"])):
        md.append(f"- {label}: {('`' + rel(p, root) + '`') if p else 'not detected'}")
    md += [f"- Database scripts: {len(comp['sql'])} SQL file(s)", "", "## Local setup", ""]
    if comp["sql"]:
        md += ["### 1. Database (MySQL 8)", "```bash", "mysql -u <user> -p -e \"CREATE DATABASE IF NOT EXISTS <db_name>;\""]
        md += [f"mysql -u <user> -p <db_name> < {rel(p, root)}" for p in comp["sql"]]
        md += ["```", "Apply in the migration-number order shown; review schema dependencies before running against an existing database.", ""]
    if comp["ai_service"]:
        d = rel(comp["ai_service"], root)
        main = (comp["ai_service"] / "app" / "main.py").exists()
        md += ["### 2. AI service", "```bash", f"cd {d}", "python -m venv .venv && source .venv/bin/activate",
               "pip install -r requirements.txt" if (comp["ai_service"] / "requirements.txt").exists() else "pip install .",
               "uvicorn app.main:app --reload --port 8000" if main else "# app/main.py not found: start command not detected", "```", ""]
    if comp["backend"]:
        d = rel(comp["backend"], root)
        cmd = "./mvnw spring-boot:run" if (comp["backend"] / "pom.xml").exists() else "./gradlew bootRun"
        md += ["### 3. Backend", "```bash", f"cd {d}", cmd, "```", ""]
    if comp["frontend"]:
        pj = json.loads(read(comp["frontend"] / "package.json") or "{}")
        scripts = pj.get("scripts", {})
        md += ["### 4. Frontend", "```bash", f"cd {rel(comp['frontend'], root)}", "npm install",
               f"npm run {'dev' if 'dev' in scripts else next(iter(scripts), '<script>')}", "```",
               "Available npm scripts: " + (", ".join(f"`{s}`" for s in scripts) or "none"), ""]
    md += ["## Documentation", "", "- [API](docs/API.md)", "- [Environment variables](docs/ENVIRONMENT.md)",
           "- [ER diagram](docs/ER_DIAGRAM.md)", "- [Architecture](docs/ARCHITECTURE.md)",
           "- [Feature status](docs/FEATURE_STATUS.md)", "- [Testing report](docs/TESTING_REPORT.md)",
           "- [Research methodology](docs/RESEARCH_METHODOLOGY.md)", "- [Known limitations](docs/KNOWN_LIMITATIONS.md)",
           "", "Regenerate repository docs with `python scripts/generate_docs.py`; use `--run-tests` to record available test command results.", ""]
    return "\n".join(md)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--root", default=".")
    ap.add_argument("--run-tests", action="store_true")
    a = ap.parse_args()
    root = Path(a.root).resolve()
    files = list(walk(root))
    comp = detect_components(root, files)
    docs = root / "docs"
    docs.mkdir(exist_ok=True)

    api_md, n_spring, n_fast = build_api(root, files, comp)
    env_md, n_env = build_env(root, files)
    er_md, n_tables = build_er(root, comp)
    tests = find_tests(root, files)
    results = run_tests(comp) if a.run_tests else []

    (docs / "API.md").write_text(api_md, encoding="utf-8")
    (docs / "ENVIRONMENT.md").write_text(env_md, encoding="utf-8")
    (docs / "ER_DIAGRAM.md").write_text(er_md, encoding="utf-8")
    (docs / "ARCHITECTURE.md").write_text(build_arch(root, files, comp), encoding="utf-8")
    (docs / "TESTING_REPORT.md").write_text(build_testing(tests, results, a.run_tests), encoding="utf-8")
    (docs / "FEATURE_STATUS.md").write_text(
        build_status(root, files, comp, n_spring, n_fast, n_tables, tests), encoding="utf-8")
    target = root / ("README.generated.md" if (root / "README.md").exists() else "README.md")
    target.write_text(build_readme(root, comp), encoding="utf-8")
    print(f"endpoints: spring={n_spring} fastapi={n_fast}; tables={n_tables}; env vars={n_env}; "
          f"tests run={'yes' if a.run_tests else 'no'}; README -> {target.name}")


if __name__ == "__main__":
    main()
