#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
v3.5.0 — THE ANALYZER-SHAPED GATE (the six checks that a `flutter analyze`
run would have caught, plus the two packaging checks that only a DEVICE run
catches, all reachable from the sandbox and from the lab job).

WHY THIS EXISTS
───────────────
The first v3.5.0 CI run failed on four `flutter analyze` errors (a call
expression in a `VoidCallback` slot, an undefined `$`-interpolation, and two
unused members) and on three `javac` errors caused by ANDROID-typed sources
that had been added to the pure-Java lab compile set. Neither class of
mistake is visible to a brace-balance check, and neither should ever cost a
full CI round-trip again. This script is the static stand-in:

  G1  a CALL EXPRESSION in a callback slot       (`onTap: f(context)`)
  G2  an invalid `$` inside a NON-RAW string     (`'$((BASE'`)
  G3  a private member declared and never used   (unused_field / unused_element)
  G4  an ANDROID-TYPED source in the lab javac set
  G5  a source DeepProbe reads that is NOT packed into the APK source atlas
  G6  the release ladder identity (3.5.0 -> 30500, no 1e6 lane)

Exit 0 = all green, exit 1 = a real defect. No network, no toolchain.
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SIC = os.path.join(ROOT, "src", "lk", "techworld", "anantplay", "sicast")

problems = []
checks = 0


def ok(label):
    global checks
    checks += 1
    print("  PASS  %s" % label)


def bad(label):
    global checks
    checks += 1
    problems.append(label)
    print("  FAIL  %s" % label)


def read(*parts):
    with open(os.path.join(ROOT, *parts), encoding="utf-8") as fh:
        return fh.read()


def dart_files():
    out = []
    for base in ("ui/lib", "ui/test"):
        for dirpath, _dirs, files in os.walk(os.path.join(ROOT, *base.split("/"))):
            for name in files:
                if name.endswith(".dart"):
                    out.append(os.path.join(dirpath, name))
    return sorted(out)


def lex_strings(src):
    """(index, char, inside_string, is_raw_literal) for a full lexical walk."""
    i, n, state, raw, out = 0, len(src), None, False, []
    while i < n:
        c = src[i]
        nx = src[i + 1] if i + 1 < n else ""
        if state is None:
            if c == "/" and nx == "/":
                j = src.find("\n", i)
                i = n if j < 0 else j
                continue
            if c == "/" and nx == "*":
                j = src.find("*/", i)
                i = n if j < 0 else j + 2
                continue
            if src[i:i + 3] in ("'''", '"""'):
                state = src[i:i + 3]
                raw = i > 0 and src[i - 1] == "r"
                i += 3
                continue
            if c in "'\"":
                state = c
                raw = i > 0 and src[i - 1] == "r"
                i += 1
                continue
            out.append((i, c, False, False))
            i += 1
            continue
        if state in ("'", '"'):
            if c == "\\":
                out.append((i, c, True, raw))
                i += 2
                continue
            if c == state:
                out.append((i, c, False, raw))
                state = None
                i += 1
                continue
            out.append((i, c, True, raw))
            i += 1
            continue
        if src[i:i + 3] == state:
            out.append((i, c, False, raw))
            state = None
            i += 3
            continue
        out.append((i, c, True, raw))
        i += 1
    return out


def line_of(src, idx):
    return src.count("\n", 0, idx) + 1


CALLBACK_SLOTS = ("onTap", "onPressed", "onLongPress", "onDoubleTap", "onChanged",
                  "onSubmitted", "onTapCancel", "onHighlightChanged")


def gate_dart():
    print("G1/G2/G3 — the analyzer-shaped Dart gate")
    call_re = re.compile(r"\b(" + "|".join(CALLBACK_SLOTS) + r")\s*:\s*([A-Za-z_][\w.]*)\s*\(")
    member_re = re.compile(
        r"^\s*(?:late\s+)?(?:final\s+|const\s+|static\s+)*"
        r"(?:[\w<>,\s\.\?]+\s+)?_\w+\s*(?:=|;|\{)", re.M)

    g1 = g2 = g3 = 0
    for path in dart_files():
        rel = os.path.relpath(path, ROOT)
        src = open(path, encoding="utf-8").read()
        for m in call_re.finditer(src):
            if m.group(2) not in ("const", "new"):
                g1 += 1
                bad("%s:%d G1 `%s: %s(..)` is a CALL, not a callback — needs `() =>`"
                    % (rel, line_of(src, m.start()), m.group(1), m.group(2)))
        for idx, ch, inside, raw in lex_strings(src):
            if inside and ch == "$" and not raw:
                nxt = src[idx + 1] if idx + 1 < len(src) else ""
                if not (nxt == "{" or nxt.isalpha() or nxt == "_"):
                    g2 += 1
                    bad("%s:%d G2 invalid interpolation `$%s` — escape it or use r''"
                        % (rel, line_of(src, idx), nxt))
        for m in member_re.finditer(src):
            name = re.match(r"\s*(?:late\s+)?(?:final\s+|const\s+|static\s+)*"
                            r"(?:[\w<>,\s\.\?]+\s+)?(_\w+)", m.group(0))
            if not name:
                continue
            ident = name.group(1)
            if len(re.findall(r"\b%s\b" % re.escape(ident), src)) <= 1:
                g3 += 1
                bad("%s:%d G3 private member `%s` is declared and never used"
                    % (rel, line_of(src, m.start()), ident))
    if not (g1 or g2 or g3):
        ok("all %d Dart files: no call-in-callback slot, no bad `$`, no unused private"
           % len(dart_files()))


def gate_unused_imports():
    """G3b — a relative import whose every declared symbol is unused.

    `flutter analyze` fails on `unused_import`; the check needs the IMPORTED
    file's real public API (classes, functions, top-level consts), not the
    filename, so this resolves the target and looks for each symbol.
    """
    print("G3b — relative imports carry at least one used symbol")
    hits = 0
    for path in dart_files():
        rel = os.path.relpath(path, ROOT)
        src = open(path, encoding="utf-8").read()
        body = re.sub(r"^import\s+.*$", "", src, flags=re.M)
        for m in re.finditer(r"^import\s+'([^']+)'(\s+as\s+(\w+))?;", src, re.M):
            uri, alias = m.group(1), m.group(3)
            if uri.startswith(("package:", "dart:")):
                continue
            target = os.path.normpath(os.path.join(os.path.dirname(path), uri))
            if not os.path.exists(target):
                continue
            if alias:
                if re.search(r"\b%s\s*\." % re.escape(alias), body):
                    continue
                hits += 1
                bad("%s G3b `%s as %s` is never qualified" % (rel, uri, alias))
                continue
            tsrc = open(target, encoding="utf-8").read()
            syms = set(re.findall(
                r"^(?:abstract\s+|final\s+|sealed\s+|base\s+)*"
                r"(?:class|mixin|enum|typedef|extension)\s+(\w+)", tsrc, re.M))
            syms |= set(re.findall(
                r"^(?:Future<[^>]*>|void|int|String|bool|double|Widget|List<[^>]*>|"
                r"TextStyle\??)\s+(\w+)\s*\(", tsrc, re.M))
            syms |= set(re.findall(r"^(?:const|final)\s+\w+\s+(\w+)\s*=", tsrc, re.M))
            if syms and not any(re.search(r"\b%s\b" % re.escape(sym), body) for sym in syms):
                hits += 1
                bad("%s G3b `%s` imports only %s and uses none"
                    % (rel, uri, ", ".join(sorted(syms)[:4])))
    if not hits:
        ok("every relative import in %d Dart files resolves to a used symbol"
           % len(dart_files()))


def lab_javac_set():
    script = read("lab", "run_lab.sh")
    start = script.index("javac -encoding UTF-8 -nowarn -cp lab/out/classes")
    block = script[start:]
    end = block.index("lab/ReceiverLab.java")
    files = re.findall(r"(src/[\w/]+\.java)", block[:end]) + ["lab/ReceiverLab.java"]
    return files


def gate_lab_sources():
    print("G4 — the lab javac set carries no ANDROID-typed source")
    files = lab_javac_set()
    offenders = []
    for rel in files:
        src = open(os.path.join(ROOT, rel), encoding="utf-8").read()
        # The compile set may IMPORT android.* only where the stubs cover it
        # (SharedPreferences / Context for AppPrefs, WatchHistory, OtaConfigSync).
        # Anything that needs Build / PowerManager / the net stack is excluded.
        for m in re.finditer(r"^import\s+android\.(os|net|media|app|view|widget|util)\.",
                             src, re.M):
            offenders.append("%s: %s" % (rel, m.group(0).strip()))
    if offenders:
        for o in offenders:
            bad("G4 android-typed source in the javac set — %s" % o)
    else:
        ok("the javac set is %d files and none imports android.os/net/media/app/view/widget/util"
           % len(files))


def gate_atlas():
    print("G5 — every source DeepProbe reads is packed into the APK atlas")
    probe = read("src", "lk", "techworld", "anantplay", "sicast", "DeepProbe.java")
    gradle = read("android", "app", "build.gradle")
    trees_block = gradle[gradle.index("def atlasTrees"):]
    trees_block = trees_block[:trees_block.index("]")]
    trees = re.findall(r'"([^"]+)"', trees_block)
    paths = sorted(set(re.findall(r'readOrEmpty\("([^"]+)"\)', probe)))

    # DeepProbe.atlasAlias() is the ONE sanctioned rename: AAPT2 strips every
    # DOT-PREFIXED asset path, so `.github/workflows/` ships as
    # `github-workflows/` (packed by the explicit `from(...)` block below
    # atlasTrees). The gate must model the alias, not just the tree list.
    def covered(path):
        if any(path == t or path.startswith(t + "/") for t in trees):
            return True
        gh = ".github/workflows/"
        return (path.startswith(gh)
                and ".github/workflows" in gradle
                and "github-workflows" in gradle)

    missing = [p for p in paths if not covered(p)]
    if missing:
        for m in missing:
            bad("G5 DeepProbe reads `%s` but it is NOT in atlasTrees (reads \"\" on device)" % m)
    else:
        ok("all %d source paths DeepProbe reads are covered by atlasTrees" % len(paths))


def gate_release_ladder():
    print("G6 — the release ladder identity")
    rel = read(".github", "workflows", "release-apk.yml")
    if "MAJOR * 1000000" in rel:
        bad("G6 the 1e6-scaled lane is back (3.5.0 would derive 3050000)")
    elif 'CODE=$((BASE + LETTER))' not in rel:
        bad("G6 the BASE+LETTER derivation is missing")
    elif '[ "$CODE" -eq 30500 ]' not in rel:
        bad("G6 the 30500 pin is missing")
    elif "version parser self-test failed for 3.5.0" not in rel:
        bad("G6 the in-job derive() self-test is missing")
    else:
        ok("3.5.0 -> 30500 pinned, self-tested, and no 1e6 lane")


def main():
    print("── v3.5.0 analyzer + packaging gate ──")
    gate_dart()
    gate_unused_imports()
    gate_lab_sources()
    gate_atlas()
    gate_release_ladder()
    print("v350 gate: %d checks, %d failed" % (checks, len(problems)))
    if problems:
        print("V350 GATE FAILED")
        return 1
    print("V350 GATE OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
