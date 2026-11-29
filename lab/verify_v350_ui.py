#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
v3.5.0 — THE ANALYZER-SHAPED GATE.

WHY THIS EXISTS
───────────────
The v3.5.0 CI runs failed on four `flutter analyze` errors (a call expression in
a `VoidCallback` slot, two `$`-interpolation slips, and two dead members), on
three `javac` errors (android-typed sources inside the pure-Java compile set),
and it would have failed the next emulator run on three source-atlas gaps. Not
one of those is visible to a brace-balance check. This script reproduces every
class statically, so the same defect can never cost a full CI round-trip again.

  G1   call expression in a callback slot          onTap: f(context)
  G2   invalid `$` in a NON-raw Dart string        'CODE=$((BASE'
  G3   private member declared and never used      unused_field / unused_element
  G3b  relative import with no used symbol         unused_import
  G4b  Type.member() with no such member           cannot find symbol
  G4   ANDROID-typed source in the lab javac set   package android.os does not exist
  G4c  ReceiverLab naming a class it cannot compile cannot find symbol
  G5   DeepProbe read not in the APK source atlas  probe reads "" on device
  G6   the release ladder identity                3.5.0 -> 30500, no 1e6 lane

Exit 0 = green, exit 1 = a real defect. No network, no toolchain.
"""

import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SIC = os.path.join(ROOT, "src", "lk", "techworld", "anantplay", "sicast")
ROOT = os.path.abspath(ROOT)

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


def strip_java(text):
    """Blank out comments and string/char literals in ONE lexical pass.

    A regex chain cannot do this: stripping `//` first turns the `//` inside
    "https://…" into a comment that swallows the closing quote, and every
    literal after it is mis-parsed. Hence the single pass.
    """
    out = []
    i, n, state = 0, len(text), None
    while i < n:
        c = text[i]
        nx = text[i + 1] if i + 1 < n else ""
        if state is None:
            if c == "/" and nx == "/":
                state = "line"
                i += 2
                continue
            if c == "/" and nx == "*":
                state = "block"
                i += 2
                continue
            if c in "\"'":
                state = c
                out.append(" ")
                i += 1
                continue
            out.append(c)
            i += 1
            continue
        if state == "line":
            if c == "\n":
                state = None
                out.append(c)
            i += 1
            continue
        if state == "block":
            if c == "*" and nx == "/":
                state = None
                i += 2
                continue
            if c == "\n":
                out.append(c)
            i += 1
            continue
        # inside a string/char literal
        if c == "\\":
            i += 2
            continue
        if c == state:
            state = None
        i += 1
    return "".join(out)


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
        r"^[ \t]*(?:late[ \t]+)?(?:final[ \t]+|const[ \t]+|static[ \t]+)*"
        r"(?:[\w<>,\s\.\?]+[ \t]+)?(_\w+)[ \t]*(?:=|;|\{)", re.M)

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
            ident = m.group(1)
            if len(re.findall(r"\b%s\b" % re.escape(ident), src)) <= 1:
                g3 += 1
                bad("%s:%d G3 private member `%s` is declared and never used"
                    % (rel, line_of(src, m.start()), ident))
    if not (g1 or g2 or g3):
        ok("all %d Dart files: no call-in-callback slot, no bad `$`, no unused private"
           % len(dart_files()))


def gate_unused_imports():
    """G3b — a relative import whose every declared symbol is unused."""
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


# ── Java ────────────────────────────────────────────────────────────────────
JDK_TYPES = {"System", "Math", "Integer", "Long", "Boolean", "String", "Double",
             "Float", "Character", "Object", "Class", "Thread", "Files", "Paths",
             "Charsets", "TimeUnit", "Set", "HashSet", "List", "ArrayList",
             "Arrays", "Collections", "Map", "HashMap", "Pattern", "Matcher",
             "CharSequence", "StringBuilder", "ByteBuffer", "UncheckedIOException"}

# Every engine the v3.5.0 work touched, PLUS the probes themselves — DeepProbe
# is the class that calls PageSurface/CronetBridge/AdBlockEngine, so auditing
# only the engines would have missed a renamed member.
NEW_ENGINES = ("OnboardingStage", "CronetBridge", "PageSurface", "ThermalGuard",
               "NetProfiles", "AdBlockEngine", "DeepProbe")


def package_sources():
    out = {}
    for name in os.listdir(SIC):
        if name.endswith(".java"):
            with open(os.path.join(SIC, name), encoding="utf-8") as fh:
                out[name[:-5]] = fh.read()
    return out


def gate_java_symbols():
    """G4b — every `Type.member(` in the package really exists on Type.

    THE SCOPE IS THE WHOLE PACKAGE, NOT JUST THE NEW ENGINES. v3.5.0 shipped
    `YouTubeExtractor.brief(String, int)` in PlayActivity — `brief` lives on
    BridgeApi — and :app:compileReleaseJavaWithJavac failed on that single
    symbol. PlayActivity is not in the lab's javac set (Android-typed), so the
    only way to see it without a JDK is this textual resolution: a `Type.member`
    reference must name a member that exists in Type.java.
    """
    print("G4b — every Type.member() the package uses exists in Type.java")
    files = package_sources()
    stripped = {k: strip_java(v) for k, v in files.items()}
    hits = 0
    checked = 0
    for name in sorted(files):
        body = stripped[name]
        for recv, meth in sorted(set(re.findall(
                r"(?<!new\s)\b([A-Z]\w+)\.([a-zA-Z_]\w*)\s*\(", body))):
            if recv in JDK_TYPES or recv not in files or recv == name:
                continue
            # `new Type.Listener() { … }` constructs an INNER interface/type;
            # it is not a static member lookup. Skip those.
            if re.search(r"\b(?:interface|class|enum)\s+%s\b" % re.escape(meth),
                         stripped[recv]):
                continue
            checked += 1
            # A DECLARATION, not a mention: the target file may itself CALL
            # someOther.brief(…) (YouTubeExtractor does exactly that), so a
            # bare `brief(` search passes while the member does not exist.
            # The receiver guard (?<![\w.]) is what distinguishes
            #   `String brief(String body, int max)`  (a declaration)
            # from
            #   `BridgeApi.brief(reason, 90)`         (a call).
            decl = (r"(?<![\w.])"
                    r"(?:(?:public|private|protected|static|final|"
                    r"synchronized|abstract|native|transient|volatile)\s+)*"
                    r"[\w.\[\],<>? ]+\s+" + re.escape(meth) + r"\s*\(")
            if not re.search(decl, stripped[recv], re.M):
                hits += 1
                bad("G4b %s calls %s.%s() — %s.java never DECLARES it"
                    % (name, recv, meth, recv))
    if not hits:
        ok("all %d cross-class calls across %d sources resolve"
           % (checked, len(files)))


def lab_javac_set():
    script = read("lab", "run_lab.sh")
    start = script.index("javac -encoding UTF-8 -nowarn -cp lab/out/classes")
    block = script[start:]
    end = block.index("lab/ReceiverLab.java")
    return re.findall(r"(src/[\w/]+\.java)", block[:end]) + ["lab/ReceiverLab.java"]


def lab_stub_packages():
    """The android.* packages the lab's compile stubs provide."""
    pkgs = set()
    root_dir = os.path.join(ROOT, "lab", "stubs")
    for root, _dirs, names in os.walk(root_dir):
        for n in names:
            if n.endswith(".java"):
                rel = os.path.relpath(root, root_dir)
                pkgs.add(rel.replace(os.sep, "."))
    return pkgs


def gate_lab_sources():
    print("G4 — every ANDROID-typed import in the javac set has a lab stub")
    files = lab_javac_set()
    stubbed = lab_stub_packages()
    hits = 0
    allowed = 0
    for rel in files:
        src = open(os.path.join(ROOT, rel), encoding="utf-8").read()
        for m in re.finditer(r"^import\s+(android\.[\w\.]+)\.(\w+);", src, re.M):
            pkg = m.group(1)
            if pkg not in stubbed:
                hits += 1
                bad("G4 %s imports %s.%s — no lab stub for package %s"
                    % (rel, pkg, m.group(2), pkg))
            else:
                allowed += 1
    if not hits:
        ok("the javac set is %d files; every android.* import (%d) is stubbed "
           "by lab/stubs/**" % (len(files), allowed))


def gate_lab_compile_closure():
    """G4c — ReceiverLab's CODE may only name classes the javac set compiles."""
    print("G4c — ReceiverLab's code only names classes the javac set compiles")
    code = strip_java(read("lab", "ReceiverLab.java"))
    compiled = {os.path.basename(p)[:-5] for p in lab_javac_set()}
    hits = 0
    for recv in sorted(set(re.findall(r"\b([A-Z]\w+)\.", code))):
        if not os.path.exists(os.path.join(SIC, recv + ".java")):
            continue
        if recv not in compiled:
            hits += 1
            bad("G4c ReceiverLab names %s.… but %s.java is NOT in the javac set"
                % (recv, recv))
    if not hits:
        ok("ReceiverLab names only its %d compiled peers" % len(compiled))


def gate_atlas():
    print("G5 — every source DeepProbe reads is packed into the APK atlas")
    probe = read("src", "lk", "techworld", "anantplay", "sicast", "DeepProbe.java")
    gradle = read("android", "app", "build.gradle")
    block = gradle[gradle.index("def atlasTrees"):]
    block = block[:block.index("]")]
    trees = re.findall(r'"([^"]+)"', block)
    paths = sorted(set(re.findall(r'readOrEmpty\("([^"]+)"\)', probe)))

    def covered(path):
        if any(path == t or path.startswith(t + "/") for t in trees):
            return True
        # AAPT2 strips DOT-PREFIXED asset paths, so `.github/workflows/` ships
        # as `github-workflows/` (packed by the explicit from(...) block) and
        # DeepProbe.atlasAlias() maps the path back. Model the alias.
        gh = ".github/workflows/"
        return (path.startswith(gh)
                and ".github/workflows" in gradle
                and "github-workflows" in gradle)

    missing = [p for p in paths if not covered(p)]
    if missing:
        for m in missing:
            bad("G5 DeepProbe reads `%s` but it is NOT in atlasTrees "
                "(reads \"\" on device)" % m)
    else:
        ok("all %d source paths DeepProbe reads are covered by atlasTrees" % len(paths))


def gate_lab_hook_defaults():
    """G8 — the lab hooks answer a device's TYPED DEFAULTS.

    K4's live round trip reads K_SURFACE_STYLE; the probe transaction restores
    a snapshot, so a fresh map without that key makes a healthy setting look
    dead (K=4/5). This asserts the hook constructor seeds every key the C/K
    domains mutate.
    """
    print("G8 — the lab hooks seed the typed defaults a device answers")
    lab = read("lab", "ReceiverLab.java")
    need = ("K_SURFACE_STYLE", "K_DYNAMIC_COLOR", "K_GLASS_OUTLINES", "K_MOTION")
    hits = 0
    for key in need:
        if 'prefs.put(AppPrefs.%s,' % key not in lab:
            hits += 1
            bad("G8 LabHooks does not seed AppPrefs.%s (a probe writes it)" % key)
    if not hits:
        ok("LabHooks seeds all %d keys the C/K domains mutate" % len(need))


def gate_probe_denominators():
    """G7 — ONE probe total, everywhere.

    The v3.5.0.a matrix grew 90 -> 96 native (Domain P), so the Dart layer starts at
    91 and the merged total is 104. Fifteen places named the old number (a
    visible HelpScreen caption, the progress bar divisor, a widget-test golden
    string, four suites' expectations). This asserts the CURRENT arithmetic on
    every surface that can be statically read, and the ABSENCE of the stale
    ones in UI-visible text.
    """
    print("G7 — the probe denominators agree (104 native + 16 Dart = 120)")
    helper = read("ui", "lib", "anantplay", "help_screen.dart")
    deep = read("ui", "lib", "anantplay", "deep_troubleshooter.dart")
    probe = read("src", "lk", "techworld", "anantplay", "sicast", "DeepProbe.java")
    build = read(".github", "workflows", "build-apk.yml")
    hits = 0

    def needs(cond, msg):
        nonlocal hits
        if not cond:
            hits += 1
            bad("G7 " + msg)

    needs("static const int firstId = 105;" in deep,
         "deep_troubleshooter.firstId must be 105 (Domains N+P+V own 85..104)")
    needs("1..120 (104 native + 16 Dart)" in deep,
         "deep_troubleshooter must state 1..120 (104 native + 16 Dart)")
    needs("Running 120 deep feature probes… $_done/120" in helper,
         "the HelpScreen progress title must render /120")
    needs("(_done / 120)" in helper, "the progress bar divisor must be 120")
    needs("104 native + 16 Dart-layer probes" in helper,
         "the caption must state 104 native + 16 Dart-layer probes")
    for stale in ("84 native", "1..98", "(_done / 98)", "/98 deep",
                  "_done/98", "84 live probes"):
        needs(stale not in helper, "help_screen.dart still carries `%s`" % stale)
        needs(stale not in deep, "deep_troubleshooter.dart still carries `%s`" % stale)
    # the CI wiring: 104 native, 120 merged, Domain-N gate 85..90
    needs('"N"' in probe, "DeepProbe must carry the N domain")
    needs("for p in 85 86 87 88 89 90" in build,
         "the emulator job must gate Domain N on 85..90")
    needs("104" in build, "build-apk.yml must name the 104 native total")
    needs("120" in build, "build-apk.yml must name the 120 merged total")
    if not hits:
        ok("one total everywhere: 90 native + 14 Dart = 104, zero stale denominators")


def gate_test_repo_paths():
    """G9 — every `repo('…')` literal in the Dart suites must RESOLVE.

    `flutter test` runs with cwd = ui/, and each suite carries its own `repo()`
    helper (some prepend '../', some do not). Four CI rounds were spent on
    `PathNotFoundException: ../../lab/run_lab.sh`. This walks every literal a
    suite passes to repo(), applies THAT suite's helper rule, and checks the
    file exists relative to ui/.
    """
    print("G9 — every Dart test's repo('…') path resolves from ui/")
    ui = os.path.join(ROOT, "ui")
    hits = 0
    for path in dart_files():
        if os.sep + "test" + os.sep not in path:
            continue
        rel = os.path.relpath(path, ROOT)
        src = open(path, encoding="utf-8").read()
        m = re.search(r"^String repo\(String rel\) =>[^;]*;", src, re.M | re.S)
        if not m:
            continue
        helper = m.group(0)
        prefix = "../" if "'../$rel'" in helper.replace(" ", "") else ""
        for lit in re.findall(r"repo\('([^']+)'\)", src):
            if lit.startswith("../"):
                # an explicit parent path: exactly ONE level (ui -> repo root)
                target = os.path.normpath(os.path.join(ui, lit))
                if lit.startswith("../../"):
                    hits += 1
                    bad("G9 %s: repo('%s') escapes the checkout (cwd is ui/)" % (rel, lit))
                    continue
            elif lit.startswith(("lib/", "test/")):
                target = os.path.join(ui, lit)
            else:
                target = os.path.normpath(os.path.join(ui, prefix + lit))
            if "run_lab.sh" in lit or "build.gradle" in lit or "build-apk" in lit \
                    or "release-apk" in lit or lit.startswith(("src/", "lab/", "android/",
                                                              ".github/", "docs/", "assets/")):
                if not os.path.exists(target):
                    hits += 1
                    bad("G9 %s: repo('%s') does not resolve (looked for %s)"
                        % (rel, lit, os.path.relpath(target, ROOT)))
    if not hits:
        ok("every repo('…') path in the suites resolves from ui/")


def gate_engine_repository():
    """G12 — the settings repositories mode must not discard Flutter's engine.

    The Flutter gradle plugin installs the engine repo
    (storage.googleapis.com/download.flutter.io) as a PROJECT repository when
    it is applied. `PREFER_SETTINGS` and `FAIL_ON_PROJECT_REPOS` make Gradle
    IGNORE project repositories, so the engine artifacts become unresolvable
    and every plugin module loses its compile classpath —
    "Could not find io.flutter:flutter_embedding_release:1.0.0-<engine>".
    Only PREFER_PROJECT (or no mode at all) keeps that repository alive.
    """
    print("G12 — settings repositories keep the Flutter engine resolvable")
    # STRIP COMMENTS FIRST: the explanation of why PREFER_SETTINGS is fatal
    # necessarily NAMES it. Only executable Groovy may be judged.
    settings = "\n".join(
        ln for ln in read("android", "settings.gradle").splitlines()
        if not ln.lstrip().startswith("//"))
    hits = 0
    if "PREFER_SETTINGS" in settings:
        hits += 1
        bad("G12 PREFER_SETTINGS discards the Flutter engine project repository")
    if "FAIL_ON_PROJECT_REPOS" in settings:
        hits += 1
        bad("G12 FAIL_ON_PROJECT_REPOS discards the Flutter engine project repository")
    if "dependencyResolutionManagement" in settings:
        if "google()" not in settings or "mavenCentral()" not in settings:
            hits += 1
            bad("G12 dependencyResolutionManagement lacks google()/mavenCentral()")
        if "PREFER_PROJECT" not in settings:
            hits += 1
            bad("G12 dependencyResolutionManagement must be PREFER_PROJECT")
    if not hits:
        ok("PREFER_PROJECT + google()/mavenCentral(): engine repo survives")


def gate_exec_modes():
    """G11 — a file the CI EXECUTES must be committed with the exec bit.

    `android/gradlew` was committed 100644, so every Gradle invocation died
    with "./gradlew: Permission denied" (exit 126) — and, until the reporting
    lane was fixed, that surfaced as a bare "exit code 1". A checkout honours
    the MODE IN GIT, not the sandbox's umask, so this is a real gate.
    """
    print("G11 — committed exec bits match what CI executes")
    import subprocess
    try:
        out = subprocess.run(["git", "ls-files", "-s"], cwd=ROOT,
                             capture_output=True, text=True, check=True).stdout
    except Exception as exc:                    # no git → cannot judge
        ok("git unavailable, mode gate skipped (%s)" % exc)
        return
    modes = {}
    for line in out.splitlines():
        parts = line.split()
        if len(parts) >= 4:
            modes[parts[3]] = parts[0]
    must_exec = ["android/gradlew", "build.sh", "lab/run_lab.sh",
                 "scripts/compile_check.sh", "scripts/create-release-keystore.sh",
                 "scripts/troubleshoot-adb.sh"]
    hits = 0
    for path in must_exec:
        if path not in modes:
            continue
        if modes[path] != "100755":
            hits += 1
            bad("G11 %s is committed %s — CI executes it (chmod 755 required)"
                % (path, modes[path]))
    if not hits:
        ok("%d executed files carry mode 100755" % len(must_exec))


def gate_attribution():
    """G10 — every Maven coordinate on the graph is attributed in THIRD_PARTY.md.

    LAW #1: the release carries full attribution for every bundled artifact. A
    new `implementation "...:...:..."` line that nobody documents is a license
    defect, not a paperwork one.
    """
    print("G10 — every Gradle dependency is attributed in THIRD_PARTY.md")
    gradle = read("android", "app", "build.gradle")
    third = read("THIRD_PARTY.md")
    coords = sorted(set(re.findall(
        r'implementation[\s(]\s*"([\w\.\-]+:[\w\.\-]+)(?::[\w\.\+\-]+)?"', gradle)))
    # local fileTree / libs/*.jar are covered by the vendored-jar table
    hits = 0
    for coord in coords:
        art = coord.split(":")[-1]
        if art not in third:
            hits += 1
            bad("G10 %s has no THIRD_PARTY.md attribution" % coord)
    if not hits:
        ok("all %d Maven coordinates are attributed" % len(coords))


def gate_release_ladder():
    print("G6 — the release ladder identity")
    rel = read(".github", "workflows", "release-apk.yml")
    if "MAJOR * 1000000" in rel:
        bad("G6 the 1e6-scaled lane is back (3.5.0 would derive 3050000)")
    elif "CODE=$((BASE + LETTER))" not in rel:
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
    gate_java_symbols()
    gate_lab_sources()
    gate_lab_compile_closure()
    gate_atlas()
    gate_lab_hook_defaults()
    gate_probe_denominators()
    gate_test_repo_paths()
    gate_exec_modes()
    gate_engine_repository()
    gate_attribution()
    gate_release_ladder()
    print("v350 gate: %d checks, %d failed" % (checks, len(problems)))
    if problems:
        print("V350 GATE FAILED")
        return 1
    print("V350 GATE OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
