#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
v3.5.0 — THE ASSERTION SIMULATOR.

Every `expect(<file>.contains('LITERAL'), isTrue|isFalse)` in the Dart suites is
a claim about a FILE IN THIS REPO. Nothing in a sandbox can run `flutter test`,
so the claim was only ever tested by pushing and waiting ~6 minutes — and five
CI rounds were spent on literals that were simply not there (a stale 84, a
deleted chain, a `../../` path, a probe name that lives only in a comment).

This reads every such expectation, resolves the file the suite reads, and
evaluates the claim EXACTLY as Dart would. isFalse claims are checked the same
way, so "assert the bug is gone" stays meaningful.

Reported as:  checked <n> assertions, <k> false.

Exit 0 = every statically resolvable assertion is TRUE today.
"""

import os
import re
import sys

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), ".."))
UI = os.path.join(ROOT, "ui")


def dart_suites():
    out = []
    base = os.path.join(UI, "test")
    for name in sorted(os.listdir(base)):
        if name.endswith(".dart"):
            out.append(os.path.join(base, name))
    return out


def scan_strings(src):
    """Yield (start, end, raw_flag, content) for every Dart string literal."""
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        if c == "/" and i + 1 < n and src[i + 1] == "/":
            j = src.find("\n", i)
            i = n if j < 0 else j
            continue
        if c == "/" and i + 1 < n and src[i + 1] == "*":
            j = src.find("*/", i)
            i = n if j < 0 else j + 2
            continue
        if c in "'\"":
            raw = i > 0 and src[i - 1] == "r"
            q = src[i:i + 3] if src[i:i + 3] in ("\'\'\'", '"""') else c
            start = i
            j = i + len(q)
            buf = []
            while j < n:
                if src[j] == "\\":
                    buf.append(src[j:j + 2])
                    j += 2
                    continue
                if src[j:j + len(q)] == q:
                    break
                buf.append(src[j])
                j += 1
            yield (start, j + len(q), raw, "".join(buf))
            i = j + len(q)
            continue
        i += 1


def unescape(lit):
    out = []
    i = 0
    while i < len(lit):
        c = lit[i]
        if c == "\\" and i + 1 < len(lit):
            n = lit[i + 1]
            out.append({"n": "\n", "t": "\t", "r": "\r", "\\": "\\", "'": "'",
                        '"': '"', "$": "$"}.get(n, n))
            if n == "u" and i + 5 < len(lit) + 1:
                hexpart = lit[i + 2:i + 6]
                try:
                    out[-1] = chr(int(hexpart, 16))
                    i += 4
                except ValueError:
                    pass
            i += 2
            continue
        out.append(c)
        i += 1
    return "".join(out)


def helper_prefix(src):
    m = re.search(r"^String repo\(String rel\) =>[^;]*;", src, re.M | re.S)
    if not m:
        return None
    return "../" if "'../$rel'" in m.group(0).replace(" ", "") else ""


def resolve(src, rel_var_path, prefix):
    """Mirror each suite's repo() rule for a literal repo('…') path."""
    if rel_var_path.startswith("../") or rel_var_path.startswith("lib/") \
            or rel_var_path.startswith("test/"):
        return os.path.normpath(os.path.join(UI, rel_var_path))
    if prefix is None:
        return None
    return os.path.normpath(os.path.join(UI, prefix + rel_var_path))


def main():
    total = checked = failed = skipped = 0
    problems = []
    for suite in dart_suites():
        src = open(suite, encoding="utf-8").read()
        prefix = helper_prefix(src)
        lines = src.split("\n")
        # repo('x') bound to a local, then used:  final d = repo('lib/x.dart');
        # A name may be REBOUND in a later group (v350 reuses `c`/`t`/`gradle`),
        # so the bindings are an ORDERED list of (offset, name, path) and each
        # expectation resolves against the LAST binding that precedes it.
        binds = []
        for bm in re.finditer(
                r"(?:final|var)\s+(\w+)\s*=\s*(?:repo|File)\(\s*(r?)'([^']+)'\s*\)",
                src):
            binds.append((bm.start(), bm.group(1), bm.group(3)))
        binds.sort()
        # Each expectation is `expect(<var>.contains(<string literal>), isTrue)`.
        # The literal is located with the Dart scanner (never a regex), because
        # these assertions quote source snippets whose own quotes and newlines
        # are part of the value.
        strs = list(scan_strings(src))
        by_start = {st[0]: st for st in strs}
        for m in re.finditer(r"expect\(\s*(\w+)\s*\.contains\(", src):
            var = m.group(1)
            # the literal must start within a few chars of the '('
            lit = None
            for st in strs:
                if m.end() - 2 <= st[0] <= m.end() + 4:
                    lit = st
                    break
            if lit is None:
                skipped += 1
                continue
            # and the verdict must follow the closing paren
            tail = src[lit[1]:lit[1] + 24]
            vm = re.match(r"\s*\)\s*,\s*(isTrue|isFalse)", tail)
            if not vm:
                skipped += 1
                continue
            verdict = vm.group(1)
            prior = [b for b in binds if b[1] == var and b[0] < m.start()]
            if not prior:
                skipped += 1
                continue
            raw_path = prior[-1][2]
            if raw_path.startswith("../") or raw_path.startswith("lib/") \
                    or raw_path.startswith("test/"):
                path = os.path.normpath(os.path.join(UI, raw_path))
            else:
                path = resolve(src, raw_path, prefix)
            if path is None or not os.path.exists(path):
                skipped += 1
                continue
            is_raw, content = lit[2], lit[3]
            if not is_raw and re.search(r"\$\{?[A-Za-z_]", content):
                skipped += 1          # a runtime value, not a static claim
                continue
            total += 1
            text = open(path, encoding="utf-8").read()
            needle = content if is_raw else unescape(content)
            present = needle in text
            want = verdict == "isTrue"
            checked += 1
            if present != want:
                failed += 1
                ln = src.count("\n", 0, m.start()) + 1
                problems.append(
                    "%s:%d  expects %s .contains(%r) == %s  (file %s)"
                    % (os.path.basename(suite), ln, var, needle[:70], verdict,
                       os.path.relpath(path, ROOT)))
    # ── the RUNTIME-VALUE class ────────────────────────────────────────────
    # A few claims cannot be read from a source file at all — they call the
    # engine (DartLayerAuditor.run(...)) or a widget. For those the SUITE must
    # agree with the SOURCE CONSTANT it exercises, and that constant IS static.
    deep = open(os.path.join(UI, "lib", "anantplay", "deep_troubleshooter.dart"),
                encoding="utf-8").read()
    fm = re.search(r"static const int firstId = (\d+);", deep)
    src_first = int(fm.group(1)) if fm else None
    for suite in dart_suites():
        src = open(suite, encoding="utf-8").read()
        for m in re.finditer(
                r"expect\(\s*ids\.reduce\(\(a, b\) => a ([<>]) b \? a : b\)\s*,\s*(\d+)\s*\)",
                src):
            checked += 1
            # the MINIMUM must equal firstId; the MAXIMUM must equal firstId+13
            # (14 Dart audits, ids firstId..firstId+13) only for the min case.
            got = int(m.group(2))
            if m.group(1) == "<" and got != src_first:
                failed += 1
                problems.append("%s:%d  min Dart id is asserted %d but firstId is %d"
                                % (os.path.basename(suite),
                                   src.count("\n", 0, m.start()) + 1, got, src_first))
            # v3.5.0.a — the Dart layer runs 16 audits (105..120): the max id
            # is firstId + 15 (was +13 for the 14-audit v3.5.0 layer).
            if m.group(1) == ">" and got != (src_first or 0) + 15:
                failed += 1
                problems.append("%s:%d  max Dart id is asserted %d but should be %d"
                                % (os.path.basename(suite),
                                   src.count("\n", 0, m.start()) + 1, got,
                                   (src_first or 0) + 13))
        # and the floor claim: ids.every((i) => i >= N)
        for m in re.finditer(r"expect\(\s*ids\.every\(\(i\) => i >= (\d+)\)\s*,\s*isTrue", src):
            checked += 1
            if int(m.group(1)) != src_first:
                failed += 1
                problems.append("%s  every-id floor is %s but firstId is %s"
                                % (os.path.basename(suite), m.group(1), src_first))

    # ── the FRAME-TOTAL class ──────────────────────────────────────────────
    # HelpScreen renders "Running <N> deep feature probes… <d>/<N>" where N is
    # BOTH a literal (104) and, on the wire, the `total` of every progress
    # frame. A frame carrying an older total renders 27/56 and fails the golden
    # text. Both numbers must agree with the source.
    helper = open(os.path.join(UI, "lib", "anantplay", "help_screen.dart"),
                  encoding="utf-8").read()
    # the RENDERED title only — a comment may mention older numbers
    tm = re.search(r"'(Running (\d+) deep feature probes… \$_done/\d+)'", helper)
    src_total = int(tm.group(2)) if tm else None
    if src_total:
        for suite in dart_suites():
            src = open(suite, encoding="utf-8").read()
            # strip // comments — a doc comment may quote an OLD frame
            live_src = re.sub(r"//[^\n]*", "", src)
            for m in re.finditer(r"'t':\s*'deep'[^}]*?'total':\s*(\d+)", live_src, re.S):
                checked += 1
                if int(m.group(1)) != src_total:
                    failed += 1
                    problems.append("%s  a deep progress frame carries total=%s but "
                                    "HelpScreen renders %d"
                                    % (os.path.basename(suite), m.group(1), src_total))

    for p in problems[:40]:
        print("  FALSE  " + p)
    print("assertion simulator: %d checked, %d FALSE, %d not statically resolvable"
          % (checked, failed, skipped))
    if failed:
        print("TEST-LITERAL GATE FAILED")
        return 1
    print("TEST-LITERAL GATE OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
