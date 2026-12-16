#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Third-party license inventory for AndroKern (Phase 7 licensing audit).

  scripts/licenses.py generate   rewrite THIRD_PARTY_NOTICES.md and app/src/main/assets/open_source_licenses.txt
  scripts/licenses.py check      regenerate in memory; fail if a license is unknown or GPL-3.0-or-later incompatible,
                                 if a committed file is stale, or if a source file carries an unknown SPDX id

Sources: `cargo metadata` (every crate in Cargo.lock that the compositor uses), the POMs in the Gradle cache for the
resolved githubReleaseRuntimeClasspath of :app, and the STATIC table below (shipped native code, vendored code, fonts, things
downloaded at install time). Run through scripts/licenses.sh (sets up the environment).
"""
import json, os, re, subprocess, sys, xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NOTICES = os.path.join(ROOT, "THIRD_PARTY_NOTICES.md")
ASSET = os.path.join(ROOT, "app/src/main/assets/open_source_licenses.txt")
GRADLE_CACHE = os.path.expanduser("~/.gradle/caches/modules-2/files-2.1")

# --- GPL-3.0-or-later compatibility of the licenses that may appear ---------------------------------------------------
# True: code under it may be combined with GPL-3.0-or-later (and distributed under it). False: it may not.
COMPAT = {
    "GPL-3.0-or-later": True, "GPL-3.0-only": True, "GPL-2.0-or-later": True, "LGPL-3.0-or-later": True, "LGPL-3.0-only": True,
    "LGPL-2.1-or-later": True, "MIT": True, "MIT-0": True, "Apache-2.0": True, "BSD-2-Clause": True, "BSD-3-Clause": True,
    "ISC": True, "Zlib": True, "Unlicense": True, "0BSD": True, "CC0-1.0": True, "BSL-1.0": True, "Unicode-3.0": True,
    "MPL-2.0": True, "OFL-1.1": True, "LLVM-exception": True,
    # Not allowed: GPL-2.0-only cannot be combined into a GPL-3 work; AGPL/SSPL/proprietary/unknown need a human decision.
    "GPL-2.0-only": False, "LGPL-2.1-only": False, "AGPL-3.0-only": False, "AGPL-3.0-or-later": False, "SSPL-1.0": False,
    "LicenseRef-proprietary": False, "NONE": False,
}
# Licenses whose full text we carry (id -> files, relative to the repo root).
TEXTS = {
    "GPL-3.0-or-later": ["LICENSE"], "GPL-2.0-or-later": ["licenses/GPL-2.0.txt"], "LGPL-3.0-or-later": ["licenses/LGPL-3.0.txt"], "LGPL-2.1-or-later": ["licenses/LGPL-2.1.txt"],
    "Apache-2.0": ["third_party/termux/LICENSE-APACHE-2.0.txt"], "MIT": ["licenses/MIT.txt"], "BSD-3-Clause": ["licenses/BSD-3-Clause.txt"],
    "BSD-2-Clause": ["licenses/BSD-2-Clause.txt"], "ISC": ["licenses/ISC.txt"], "Zlib": ["licenses/Zlib.txt"], "Unlicense": ["licenses/Unlicense.txt"],
    "OFL-1.1": ["third_party/fonts/OFL-Inter.txt", "third_party/fonts/OFL-JetBrainsMono.txt"],
}
# SPDX ids allowed in the headers of our own source files.
HEADER_OK = {"GPL-3.0-or-later", "GPL-3.0-only", "MIT", "Apache-2.0", "LGPL-3.0-or-later", "GPL-2.0-or-later"}

# POM license names and URLs -> SPDX
POM_NAMES = [
    (r"apache.*2", "Apache-2.0"), (r"^mit", "MIT"), (r"bsd.*3|3.clause", "BSD-3-Clause"), (r"bsd.*2|2.clause", "BSD-2-Clause"),
    (r"eclipse public license.*1", "EPL-1.0"), (r"mozilla public license.*2", "MPL-2.0"), (r"^isc", "ISC"), (r"public domain|cc0", "CC0-1.0"),
]
EXTRA_KNOWN = {"EPL-1.0": False}  # present in the table so it is reported as incompatible rather than unknown
COMPAT.update(EXTRA_KNOWN)

# --- what the Cargo/Gradle metadata cannot know -------------------------------------------------------------------------
# kind: shipped = binary inside the APK; vendored = source copied into the repo and compiled in; bundled = data file in the
# APK; build = built from source by our scripts and downloaded; guest = installed by the user into the Linux guest.
STATIC = [
    dict(name="PRoot (termux/proot)", version="5.1.107.96", license="GPL-2.0-or-later", kind="shipped",
         url="https://github.com/termux/proot", by="Termux and PRoot authors (Cedric Vincent, STMicroelectronics)",
         note="Built from source by runtime/proot/build.sh and shipped as libproot.so plus loaders. Source offer below."),
    dict(name="talloc", version="2.5.0", license="LGPL-3.0-or-later", kind="shipped", url="https://talloc.samba.org/",
         by="Andrew Tridgell, Samba Team", note="Statically linked into libproot.so; compat shim adapted from Samba lib/replace (runtime/proot/talloc-compat.c). Source offer below."),
    dict(name="Mesa (Turnip, Zink, libgallium)", version="26.2.8", license="MIT", kind="build", url="https://www.mesa3d.org/",
         by="Mesa contributors", note="Built by runtime/mesa/build.sh, downloaded on request into the guest. One patch adapted from Local Desktop (GPL-3.0-or-later project), see runtime/mesa/NOTICE."),
    dict(name="libxkbcommon", version="1.13.3", license="MIT", kind="shipped", url="https://xkbcommon.org/",
         by="Ran Benita and contributors", note="Static library linked into libandrokern_compositor.so (runtime/xkbcommon/build.sh)."),
    dict(name="Smithay", version="0.7.0", license="MIT", kind="shipped", url="https://github.com/Smithay/smithay",
         by="Victor Berger and Smithay contributors", note="Compiled into the compositor with the patch in compositor/patches (libEGL fallback on Android). Also listed among the Rust crates."),
    dict(name="Termux terminal-emulator and terminal-view", version="v0.118.3", license="Apache-2.0", kind="vendored",
         url="https://github.com/termux/termux-app", by="Termux developers; originally Jack Palevich (Android Terminal Emulator)",
         note="Vendored in third_party/termux with one small marked change."),
    dict(name="Inter", version="variable", license="OFL-1.1", kind="bundled", url="https://github.com/rsms/inter",
         by="The Inter Project Authors", note="UI font, unmodified."),
    dict(name="JetBrains Mono", version="variable", license="OFL-1.1", kind="bundled", url="https://github.com/JetBrains/JetBrainsMono",
         by="The JetBrains Mono Project Authors", note="UI and terminal chrome font, unmodified."),
    dict(name="Adwaita theme sources (GTK 3.24.49)", version="3.24.49", license="LGPL-2.1-or-later", kind="bundled", url="https://gitlab.gnome.org/GNOME/gtk/-/tree/3.24.49/gtk/theme/Adwaita",
         by="The GTK Team", note="Look Studio: catalog/looks/data/adwaita.scss is these sources in one file with colour placeholders; the app and the guest compile a recolored GTK 3 theme from it with sassc, on the device. The file is the source form; edit it and the theme follows."),
    dict(name="Colour palettes (Nord, Catppuccin, Dracula, Gruvbox, Solarized)", version="colour lists", license="MIT", kind="bundled", url="https://github.com/catppuccin/catppuccin",
         by="The Nord, Catppuccin, Dracula, Gruvbox and Solarized authors", note="Look Studio: only the published colour values are used, in our own generated themes and terminal schemes; no upstream theme code is included."),
    dict(name="MesloLGS NF", version="pinned commit", license="Apache-2.0", kind="guest", url="https://github.com/romkatv/powerlevel10k-media",
         by="Roman Perepelitsa, derived from Meslo (André Berg) and Menlo", note="Downloaded at install (checksum pinned) for the Powerlevel10k prompt; its license file is downloaded with it (catalog/fonts.conf)."),
    dict(name="Oh My Zsh", version="pinned commit", license="MIT", kind="guest", url="https://github.com/ohmyzsh/ohmyzsh", by="Robby Russell and contributors", note="Cloned at a pinned commit into the user's home during shell setup."),
    dict(name="zsh-autosuggestions", version="pinned commit", license="MIT", kind="guest", url="https://github.com/zsh-users/zsh-autosuggestions", by="Eric Freese and contributors", note="As above."),
    dict(name="zsh-syntax-highlighting", version="pinned commit", license="BSD-3-Clause", kind="guest", url="https://github.com/zsh-users/zsh-syntax-highlighting", by="zsh-syntax-highlighting contributors", note="As above."),
    dict(name="zsh-completions", version="pinned commit", license="BSD-3-Clause", kind="guest", url="https://github.com/zsh-users/zsh-completions", by="zsh-users", note="As above; upstream describes its license as BSD-style, verify the exact text in the cloned COPYING.md."),
    dict(name="Powerlevel10k", version="pinned commit", license="MIT", kind="guest", url="https://github.com/romkatv/powerlevel10k", by="Roman Perepelitsa and contributors", note="As above."),
]

# --- SPDX expression handling --------------------------------------------------------------------------------------------
def tokens(expr):
    return re.findall(r"\(|\)|[^\s()]+", expr.replace("/", " OR "))

def evaluate(expr):
    """Returns (compatible, unknown_ids). OR: any compatible alternative is enough; AND: all must be; WITH: the base id."""
    toks = tokens(expr); pos = [0]; unknown = set()
    def peek(): return toks[pos[0]] if pos[0] < len(toks) else None
    def take(): pos[0] += 1; return toks[pos[0] - 1]
    def atom():
        t = take()
        if t == "(":
            v = orx(); take(); return v
        t = re.sub(r"\+$", "-or-later", t) if t.startswith(("GPL", "LGPL")) else t
        if peek() == "WITH": take(); take()
        if t not in COMPAT: unknown.add(t); return False
        return COMPAT[t]
    def andx():
        v = atom()
        while peek() == "AND": take(); r = atom(); v = v and r
        return v
    def orx():
        v = andx()
        while peek() == "OR": take(); r = andx(); v = v or r
        return v
    return orx(), unknown

# --- Rust ----------------------------------------------------------------------------------------------------------------
def rust_crates():
    env = dict(os.environ)
    subprocess.run([os.path.join(ROOT, "compositor/prepare-deps.sh")], check=True, stdout=subprocess.DEVNULL)
    m = json.loads(subprocess.run(["cargo", "metadata", "--format-version", "1", "--locked", "--filter-platform", "aarch64-linux-android"],
                                  cwd=ROOT, check=True, capture_output=True, text=True, env=env).stdout)
    pk = {p["id"]: p for p in m["packages"]}
    nodes = {n["id"]: n for n in m["resolve"]["nodes"]}
    seen, stack = set(), [i for i in m["workspace_members"]]
    while stack:  # normal and build dependencies only: dev-dependencies (test clients) are not shipped
        i = stack.pop()
        if i in seen: continue
        seen.add(i)
        for d in nodes[i]["deps"]:
            if any(k["kind"] in (None, "build") for k in d["dep_kinds"]): stack.append(d["pkg"])
    out = []
    for i in sorted(seen, key=lambda i: (pk[i]["name"], pk[i]["version"])):
        p = pk[i]
        if i in m["workspace_members"]: continue
        lic = p["license"] or ("LicenseRef-" + (p["license_file"] or "missing") if p["license_file"] else "NONE")
        out.append(dict(name=p["name"], version=p["version"], license=lic, by=", ".join(a.split("<")[0].strip() for a in p["authors"])[:120] or p["name"] + " authors", url=p["repository"] or p["homepage"] or ""))
    return out

# --- Gradle --------------------------------------------------------------------------------------------------------------
def gradle_coords():
    txt = os.environ.get("LICENSES_GRADLE_DEPS_FILE")
    txt = open(txt).read() if txt else subprocess.run(["./gradlew", "--no-daemon", "-q", ":app:dependencies", "--configuration", "githubReleaseRuntimeClasspath"],
                                                      cwd=ROOT, check=True, capture_output=True, text=True).stdout
    coords = set()
    for line in txt.splitlines():
        m = re.match(r"^[|+\\\- ]*([A-Za-z0-9_.\-]+):([A-Za-z0-9_.\-]+)(?::([^\s]+))?(?: -> ([^\s]+))?", line)
        if not m or not re.match(r"^[|+\\\- ]+[A-Za-z]", line) or line.startswith("project"): continue
        g, a, v, r = m.groups()
        ver = r or v
        if ver and re.match(r"^[0-9]", ver): coords.add((g, a, ver))
    return sorted(coords)

def find_pom(g, a, v):
    d = os.path.join(GRADLE_CACHE, g, a, v)
    if os.path.isdir(d):
        for h in os.listdir(d):
            p = os.path.join(d, h, f"{a}-{v}.pom")
            if os.path.isfile(p): return p
    return fetch_pom(g, a, v)

# Artifacts published with Gradle module metadata may have no POM in a fresh Gradle cache (CI): fetch it from the repositories we build from.
def fetch_pom(g, a, v):
    import tempfile, urllib.request
    dest = os.path.join(tempfile.gettempdir(), "androkern-poms", g, a, v, f"{a}-{v}.pom")
    if os.path.isfile(dest): return dest
    for base in ("https://dl.google.com/dl/android/maven2", "https://repo.maven.apache.org/maven2"):
        try:
            data = urllib.request.urlopen(f"{base}/{g.replace('.', '/')}/{a}/{v}/{a}-{v}.pom", timeout=30).read()
        except Exception:
            continue
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        open(dest, "wb").write(data)
        return dest
    return None

def strip_ns(root):
    for e in root.iter(): e.tag = e.tag.split("}")[-1]
    return root

def pom_info(g, a, v, depth=0):
    p = find_pom(g, a, v)
    if not p: return None
    r = strip_ns(ET.parse(p).getroot())
    lics = []
    for l in r.findall("./licenses/license"):
        name = (l.findtext("name") or "").strip(); url = (l.findtext("url") or "").strip()
        lics.append((name, url))
    by = ", ".join(filter(None, [(d.findtext("name") or d.findtext("organization") or "").strip() for d in r.findall("./developers/developer")]))
    by = by or (r.findtext("./organization/name") or "").strip()
    url = (r.findtext("url") or "").strip()
    if not lics and depth < 4:
        par = r.find("parent")
        if par is not None:
            up = pom_info(par.findtext("groupId"), par.findtext("artifactId"), par.findtext("version"), depth + 1)
            if up: return dict(licenses=up["licenses"], by=by or up["by"], url=url or up["url"])
    return dict(licenses=lics, by=by, url=url)

def spdx_from_pom(lics):
    ids = []
    for name, url in lics:
        n = name.lower().strip(); hit = None
        for pat, sid in POM_NAMES:
            if re.search(pat, n) or re.search(pat, url.lower().rsplit("/", 1)[-1]): hit = sid; break
        ids.append(hit or "UNKNOWN:" + (name or url))
    return " AND ".join(ids) if ids else "NONE"

# Corrections for artifacts whose POMs name no license or are published with a misleading one (checked by hand).
GRADLE_FIX = {}

def gradle_deps():
    out = []
    for g, a, v in gradle_coords():
        info = pom_info(g, a, v)
        if info is None:
            out.append(dict(name=f"{g}:{a}", version=v, license="NONE", by="", url="", note="no POM in the Gradle cache")); continue
        lic = GRADLE_FIX.get(f"{g}:{a}") or spdx_from_pom(info["licenses"])
        if g == "androidx.compose" and a == "compose-bom" and lic == "NONE": lic = "Apache-2.0"
        out.append(dict(name=f"{g}:{a}", version=v, license=lic, by=info["by"] or g, url=info["url"]))
    return out

# --- output --------------------------------------------------------------------------------------------------------------
KIND_TITLE = {"shipped": "Shipped inside the APK (native code)", "vendored": "Vendored source compiled into the app",
              "bundled": "Bundled data (fonts, themes)", "build": "Built by our scripts, downloaded on request",
              "guest": "Installed into the Linux guest at the user's request"}

SOURCE_OFFER = """\
## Source code for GPL and LGPL components

AndroKern itself is GPL-3.0-or-later; its complete source is the repository this file is in. For every component we ship
in binary form under the GPL or LGPL, the corresponding source is available as follows, and this paragraph is our written
offer of it:

- **PRoot** (GPL-2.0-or-later), shipped as `libproot.so` and its loaders: the exact upstream source is
  https://github.com/termux/proot at tag `v5.1.107.96` (the tarball and its SHA-256 are pinned in `runtime/proot/build.sh`).
  We apply no local patches to it. The build recipe is `runtime/proot/build.sh` in this repository, so the binary can be
  rebuilt from source.
- **talloc** (LGPL-3.0-or-later), statically linked into PRoot: upstream source https://www.samba.org/ftp/talloc/talloc-2.5.0.tar.gz
  (SHA-256 pinned in `runtime/proot/build.sh`); the build script and the two small files `runtime/proot/talloc-config.h` and
  `talloc-compat.c` are in this repository. Because talloc is linked statically, you may relink PRoot against a modified
  talloc by running `runtime/proot/build.sh` with the modified source in place of the pinned tarball.
- **Adwaita theme sources** (LGPL-2.1-or-later), bundled as data in `catalog/looks/data/adwaita.scss` (GTK 3.24.49, `gtk/theme/Adwaita`, with colour
  placeholders added by `tools/looks/bundle_adwaita_scss.py`): the file in this repository is the source form, and the recolored theme is
  compiled from it on the device. You may replace it with a modified version and rebuild the app.
- **Mesa** (MIT) and the Debian packages in the guest (mixed licenses, many GPL): Mesa's build script and patches are in
  `runtime/mesa`; Debian's source packages are available from https://deb.debian.org/debian (`deb-src`) and
  https://snapshot.debian.org, and each package's license text is in `/usr/share/doc/<package>/copyright` inside the guest.

If any of that is unavailable, write to the project's issue tracker and we will provide the source on request for at least
three years after the version that contains the binary was released.
"""

GUEST_NOTE = """\
## The Linux guest (Debian and its packages)

The root file system is the unmodified Debian `trixie` slim image from the `debuerreotype` project, downloaded at install
(pinned URL and SHA-256 in `catalog/distros/debian.conf`). Everything you later install with `apt` (and the XFCE, Firefox ESR,
PipeWire and Xwayland packages of the desktop add-on) is Debian software under its own licenses (GPL, LGPL, MIT, MPL and
others); it is downloaded by the guest's `apt` from Debian's mirrors, not shipped in the APK. Each package's license is in
`/usr/share/doc/<package>/copyright`, and its source is available with `apt source <package>`.
"""

ATTRIBUTION = """\
## Code and ideas adapted from other projects

| Project | License | What | Where it is attributed |
|---|---|---|---|
| [Tessera](https://github.com/daryan044/tessera-linux) (Daryan Kamaran Karim) | GPL-3.0-or-later | proot and Mesa build scripts, talloc config | file headers of `runtime/proot/build.sh`, `runtime/mesa/Dockerfile`, `runtime/mesa/NOTICE`, `runtime/proot/NOTICE` |
| [Local Desktop](https://github.com/localdesktop/localdesktop.github.io) | GPL-3.0 | Mesa patch (Zink without a DRM render node); frame pacing and hardware-buffer ideas | `runtime/mesa/patches/0001-*.patch` header, `runtime/mesa/NOTICE`; ideas credited in README |
| [tawc](https://github.com/wmww/tawc) | GPL-3.0 / MIT | EGL setup on Android, Smithay on Android approach | header of `compositor/src/android/egl.rs`, README |
| [Termux:X11](https://github.com/termux/termux-x11), [android-wayland-bridge](https://github.com/JoolsHattey/android-wayland-bridge) | GPL-3.0 / see upstream | ideas only (stylus handling, synchronized resize); no code copied | README |

Only source files that contain adapted code carry the original copyright line; the rest of the repository is
GPL-3.0-or-later by the policy in `docs/SECURITY.md` section "Licensing" and `REUSE.toml`.
"""

def md_table(rows, cols):
    lines = ["| " + " | ".join(cols) + " |", "|" + "---|" * len(cols)]
    for r in rows: lines.append("| " + " | ".join(str(x).replace("|", "/") for x in r) + " |")
    return "\n".join(lines)

def build(rust, gradle):
    allc = [(c, "static") for c in STATIC] + [(c, "rust") for c in rust] + [(c, "gradle") for c in gradle]
    problems = []
    for c, src in allc:
        ok, unk = evaluate(c["license"])
        c["compatible"] = ok
        if "UNKNOWN" in c["license"] or unk or c["license"] == "NONE": problems.append(f"unknown license for {c['name']} {c['version']}: {c['license']}")
        elif not ok: problems.append(f"GPL-3.0-or-later incompatible: {c['name']} {c['version']} ({c['license']})")
    md = ["# Third-party notices", "",
          "AndroKern is licensed GPL-3.0-or-later (see `LICENSE`). It includes, ships, or downloads the third-party components below.",
          "This file is generated by `scripts/licenses.sh` from `cargo metadata`, the Gradle dependency graph and a curated table; do not edit it by hand.",
          "The same data is shown in the app under Settings > About > Open source licenses.", "",
          "Every license below was checked for compatibility with GPL-3.0-or-later (Apache-2.0, MIT, BSD, ISC, Zlib, MPL-2.0 and LGPL-3.0 are; GPL-2.0-only is not and none is present). "
          f"Result: {'**no incompatible or unknown licenses**' if not problems else '**PROBLEMS: ' + str(len(problems)) + '**'}.", ""]
    for kind in ["shipped", "vendored", "bundled", "build", "guest"]:
        rows = [(c["name"], c["version"], c["license"], c["by"], c["url"], c["note"]) for c in STATIC if c["kind"] == kind]
        md += [f"## {KIND_TITLE[kind]}", "", md_table(rows, ["Component", "Version", "License", "Copyright holders", "Source", "Notes"]), ""]
    md += [SOURCE_OFFER, GUEST_NOTE, ATTRIBUTION]
    md += [f"## Rust crates (compositor, {len(rust)})", "", "Normal and build dependencies from `Cargo.lock` for the Android target; test-only crates are not shipped.", "",
           md_table([(c["name"], c["version"], c["license"], c["by"]) for c in rust], ["Crate", "Version", "License (SPDX)", "Authors"]), ""]
    md += [f"## Kotlin, AndroidX and Compose libraries ({len(gradle)})", "", "Resolved `githubReleaseRuntimeClasspath` of the app; licenses are read from each artifact's POM.", "",
           md_table([(c["name"], c["version"], c["license"], c["by"]) for c in gradle], ["Artifact", "Version", "License (SPDX)", "Publisher"]), ""]
    md += ["## License texts", "", "Full texts (or the generic text with each component's holders named above) are shown in the app and are in `LICENSE`, `licenses/` and `third_party/`.", ""]
    notices = "\n".join(md)

    # in-app asset: [components] tab separated, then [texts]
    a = ["# Generated by scripts/licenses.py; do not edit. Format: [components] lines name<TAB>version<TAB>license<TAB>holders<TAB>group, then [texts] blocks '=== <license id>'.", "[components]"]
    for kind in ["shipped", "vendored", "bundled", "build", "guest"]:
        for c in STATIC:
            if c["kind"] == kind: a.append("\t".join([c["name"], c["version"], c["license"], c["by"], KIND_TITLE[kind]]))
    for c in rust: a.append("\t".join([c["name"], c["version"], c["license"], c["by"], "Rust crates"]))
    for c in gradle: a.append("\t".join([c["name"], c["version"], c["license"], c["by"] or "", "Kotlin and AndroidX libraries"]))
    a += ["[source-offer]"] + [l for l in SOURCE_OFFER.splitlines()[2:]] + ["[texts]"]
    used = set()
    for c, _ in allc: used |= set(re.findall(r"[A-Za-z0-9.\-]+", c["license"].replace("+", "-or-later")))
    for lid in sorted(TEXTS):
        if lid in used or lid == "GPL-3.0-or-later":
            a.append(f"=== {lid}")
            for f in TEXTS[lid]: a.append(open(os.path.join(ROOT, f)).read().strip("\n") + "\n")
    return notices + "\n", "\n".join(a) + "\n", problems

def check_headers():
    problems = []
    files = subprocess.run(["git", "ls-files"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split()
    missing = 0
    for f in files:
        if f.startswith(("third_party/", "design/", "spikes/")) or not re.search(r"\.(kt|rs|sh|c|h|py|kts)$", f): continue
        try: head = open(os.path.join(ROOT, f), errors="replace").read(2000)
        except OSError: continue
        m = re.search(r"SPDX-License-Identifier:\s*([A-Za-z0-9.\-+ ()]+)", head)
        if m:
            sid = m.group(1).strip()
            if sid not in HEADER_OK: problems.append(f"{f}: SPDX header {sid!r} is not in the allowed set")
        else: missing += 1
    return problems, missing

def main():
    mode = sys.argv[1] if len(sys.argv) > 1 else "check"
    notices, asset, problems = build(rust_crates(), gradle_deps())
    hp, missing = check_headers()
    problems += hp
    if mode == "generate":
        open(NOTICES, "w").write(notices)
        os.makedirs(os.path.dirname(ASSET), exist_ok=True); open(ASSET, "w").write(asset)
        print(f"wrote {os.path.relpath(NOTICES, ROOT)} and {os.path.relpath(ASSET, ROOT)}")
    else:
        for path, want in ((NOTICES, notices), (ASSET, asset)):
            have = open(path).read() if os.path.exists(path) else None
            if have != want: problems.append(f"{os.path.relpath(path, ROOT)} is stale: run scripts/licenses.sh generate")
    print(f"{missing} own source files have no SPDX header (covered by REUSE.toml; new files should carry one)")
    for p in problems: print("LICENSE PROBLEM:", p, file=sys.stderr)
    if problems: sys.exit(1)
    print("licenses OK")

if __name__ == "__main__":
    main()
