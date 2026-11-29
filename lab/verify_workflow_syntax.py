#!/usr/bin/env python3
"""v3.5.0.a — the permanent workflow-syntax lab gate (ninth gating auditor).

1. `yaml.safe_load` BOTH workflows (any YAML parse failure = FAIL).
2. Per-line `dash -n` on every single-line POSIX emulator `script:` line
   (each line must stand alone — exactly the discipline the emulator blocks
   are written to; a line like `else` or `fi` alone would fail).
3. Whole-block `bash -n` on every multi-line `run:` block (GitHub runs
   bash; this is the complete-syntax check).

Exit 0 only when everything passes.
"""
import os
import subprocess
import sys

try:
    import yaml
except ImportError:
    print("FAIL: PyYAML (python3-yaml) is required for the workflow syntax gate")
    sys.exit(1)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WFS = [os.path.join(ROOT, ".github/workflows/build-apk.yml"),
       os.path.join(ROOT, ".github/workflows/release-apk.yml")]


def blocks(node, path=""):
    """Yield (path, key, text) for each script:/run: block."""
    if isinstance(node, dict):
        for k, v in node.items():
            if k in ("script", "run") and isinstance(v, str):
                yield path, k, v
            else:
                yield from blocks(v, path + f".{k}")
    elif isinstance(node, list):
        for i, v in enumerate(node):
            yield from blocks(v, f"{path}[{i}]")


fail = 0
for wf in WFS:
    name = os.path.basename(wf)
    try:
        with open(wf) as f:
            doc = yaml.safe_load(f)
        print(f"  PASS workflow syntax: {name} parses (jobs: {len(doc.get('jobs', {}))})")
    except Exception as e:
        print(f"  FAIL workflow syntax: {name} does not parse: {e}")
        fail += 1
        continue
    line_checked = line_bad = blk_checked = blk_bad = 0
    for path, key, text in blocks(doc, ""):
        lines = text.splitlines()
        if key == "script" and len(lines) >= 1:
            for ln in lines:
                s = ln.strip()
                if not s or s.startswith("#"):
                    continue
                line_checked += 1
                r = subprocess.run(["dash", "-n", "-c", s], capture_output=True, text=True)
                if r.returncode != 0:
                    line_bad += 1
                    print(f"  FAIL dash -n {name}{path}: {s[:90]}")
        else:
            blk_checked += 1
            r = subprocess.run(["bash", "-n", "-c", text], capture_output=True, text=True)
            if r.returncode != 0:
                blk_bad += 1
                print(f"  FAIL bash -n {name}{path}: {r.stderr.strip()[:160]}")
    if line_checked or blk_checked:
        print(f"  PASS workflow syntax: {name} — dash -n {line_checked - line_bad}/{line_checked} lines · bash -n {blk_checked - blk_bad}/{blk_checked} blocks")
    fail += line_bad + blk_bad

if fail:
    print(f"FAIL: workflow syntax gate ({fail} failures)")
    sys.exit(1)
print("PASS: both workflows parse; every script line and run block is shell-clean")
