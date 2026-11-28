#!/usr/bin/env python3
"""Publish a Gradle failure diagnosis as a dedicated CHECK RUN.

WHY THIS EXISTS
    The job LOG is not reachable from automation (the artifact store answers
    EOF), and GitHub keeps only ~10 error annotations per step — silently
    dropping the rest. A check run's `output.summary` is a 65 535-char field
    that IS reachable through the REST API, so the exact javac diagnostics can
    travel with the run instead of dying with the log.

USAGE (from the failing step, after the build):
    python3 lab/publish_gradle_diag.py /tmp/gradle.log

It never fails the step: the build has already failed, and a diagnosis that
throws would hide the very thing it was written to publish.
"""
import json
import os
import re
import subprocess
import sys

MAX = 64000


def region(lines, start_pat, count):
    """The `count` lines following the LAST line matching `start_pat`."""
    idx = None
    for i, ln in enumerate(lines):
        if start_pat in ln:
            idx = i
    if idx is None:
        return []
    return lines[idx:idx + count]


def main():
    path = sys.argv[1] if len(sys.argv) > 1 else "/tmp/gradle.log"
    try:
        with open(path, encoding="utf-8", errors="replace") as fh:
            lines = fh.read().splitlines()
    except OSError as exc:
        print("diag: cannot read %s (%s)" % (path, exc))
        return 0

    parts = []
    javac = region(lines, "Task :app:compileReleaseJavaWithJavac", 220)
    if javac:
        parts.append("## :app:compileReleaseJavaWithJavac region")
        parts.extend(javac)
        parts.append("")

    fail_idx = next((i for i, ln in enumerate(lines)
                     if ln.startswith("FAILURE: Build failed")), None)
    if fail_idx is not None:
        parts.append("## FAILURE block")
        parts.extend(lines[fail_idx:fail_idx + 90])
        parts.append("")

    parts.append("## first error-bearing lines")
    errs = [ln for ln in lines
            if re.search(r"error:|symbol:|location:|already defined|"
                         r"cannot find|does not exist|Caused by:", ln)]
    parts.extend(errs[:120] or ["(none matched)"])
    parts.append("")
    parts.append("## last 80 lines")
    parts.extend(lines[-80:])

    body = "\n".join(ln[:400] for ln in parts)[:MAX]
    print(body[:3000])

    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    sha = os.environ.get("GITHUB_SHA")
    repo = os.environ.get("GITHUB_REPOSITORY")
    print("diag: token=%s sha=%s repo=%s"
          % (bool(token), bool(sha), repo or "-"))
    if not (token and sha and repo):
        print("diag: no token/sha/repo — diagnosis printed only")
        return 0

    payload = {
        "name": "gradle-diag",
        "head_sha": sha,
        "status": "completed",
        "conclusion": "neutral",
        "output": {"title": "Gradle failure diagnosis", "summary": body},
    }
    env = dict(os.environ, GH_TOKEN=token)
    body = json.dumps(payload)
    proc = subprocess.run(
        ["gh", "api", "-X", "POST", "repos/%s/check-runs" % repo, "--input", "-"],
        input=body, text=True, capture_output=True, env=env)
    print("diag: gh rc=%d out=%s err=%s"
          % (proc.returncode, proc.stdout[-300:], proc.stderr[-300:]))
    if proc.returncode == 0:
        return 0

    # FALLBACK: the REST API directly (no gh dependency).
    try:
        from urllib.request import Request, urlopen
    except ImportError:                       # pragma: no cover
        return 0
    req = Request(
        "https://api.github.com/repos/%s/check-runs" % repo,
        data=body.encode("utf-8"),
        headers={"Authorization": "Bearer " + token,
                 "Accept": "application/vnd.github+json",
                 "Content-Type": "application/json"},
        method="POST")
    try:
        with urlopen(req, timeout=30) as resp:
            print("diag: REST check-run %d" % resp.status)
    except Exception as exc:                  # never fail the build twice
        print("diag: REST check-run failed: %s" % exc)
    return 0


if __name__ == "__main__":
    sys.exit(main())
