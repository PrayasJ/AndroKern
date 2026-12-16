#!/usr/bin/env python3
"""Rebuild docs/themes/screens/manifest.js for docs/xfce-themes-preview.html.

Scans docs/themes/screens/*.png and *.json (several renderers write there: a look may have images but no json yet),
merges docs/themes/looks-meta.json (palettes, ingredients, panel/chrome facts taken from docs/XFCE-THEMES.md section 6)
and writes window.LOOKS = [...] so the page works over file:// (no fetch). Run it again whenever images land:

    python3 docs/themes/build-manifest.py

Stdlib only. Cheap (a few ms).
"""
import json, os, re, sys, time

HERE = os.path.dirname(os.path.abspath(__file__))
SCREENS = os.path.join(HERE, 'screens')
# Order and titles follow docs/XFCE-THEMES.md section 6.
ORDER = [('androkern-dark', 'AndroKern Dark'), ('androkern-light', 'AndroKern Light'), ('material', 'Material'), ('dock', 'Dock (macOS-like)'),
         ('taskbar', 'Taskbar (Windows-like)'), ('high-contrast', 'High contrast'), ('classic', 'Classic Xfce'), ('nord', 'Nord Night'),
         ('mocha', 'Mocha (Catppuccin)'), ('tablet-xl', 'Tablet XL')]
SCENE_ORDER = ['widgets', 'files', 'terminal', 'panel-desktop', 'panel-menu', 'libadwaita', 'libadwaita-override', 'chrome', 'chrome-today']
SCENE_TITLE = {'widgets': 'Widgets (GTK 3)', 'files': 'Files (Thunar)', 'terminal': 'Terminal', 'panel-desktop': 'Panel + desktop', 'panel-menu': 'Panel + menu',
               'libadwaita': 'libadwaita: stock', 'libadwaita-override': 'libadwaita: with override', 'chrome': 'Window chrome (composite)', 'chrome-today': 'Chrome today (composite)'}
ALIAS = {'hc': 'high-contrast', 'contrast': 'high-contrast', 'tx': 'tablet-xl', 'ak-dark': 'androkern-dark', 'ak-light': 'androkern-light'}

def load(p):
    try:
        with open(p, encoding='utf-8') as f: return json.load(f)
    except Exception as e:
        if os.path.exists(p): print('skip', p, e, file=sys.stderr)
        return None

def main():
    meta = {m['slug']: m for m in (load(os.path.join(HERE, 'looks-meta.json')) or [])}
    files = sorted(os.listdir(SCREENS)) if os.path.isdir(SCREENS) else []
    slugs = [s for s, _ in ORDER]
    for f in files:               # looks that are not in ORDER (e.g. extra variants) are appended in file order
        m = re.match(r'(.+?)\.json$', f)
        if m and m.group(1) not in slugs and m.group(1) not in ALIAS: slugs.append(m.group(1))
    titles = dict(ORDER)
    byslug = {s: {'images': {}} for s in slugs}
    longest = sorted(slugs + list(ALIAS), key=len, reverse=True)
    for f in files:
        m = re.match(r'(.+)\.png$', f)
        if not m: continue
        stem = m.group(1)
        for s in longest:
            if stem.startswith(s + '-'):
                slug = ALIAS.get(s, s); scene = stem[len(s) + 1:]
                byslug.setdefault(slug, {'images': {}})['images'][scene] = f; break
    out = []
    for s in slugs:
        j = load(os.path.join(SCREENS, s + '.json')) or {}
        m = meta.get(s) or meta.get(re.sub(r'-overlay$', '', s), {})
        imgs = dict(byslug.get(s, {}).get('images', {}))
        byfile = {sc.get('file'): sc for sc in j.get('scenes', [])}
        # Normalise the libadwaita pair: 'libadwaita' = stock (no override), 'libadwaita-override' = with the generated gtk-4.0/gtk.css.
        # Renderers disagreed on the naming, so classify by the caption of each file (WITHOUT / stock => stock).
        pair = [imgs[k] for k in ('libadwaita', 'libadwaita-override') if k in imgs]
        for f in pair:
            cap = (byfile.get(f) or {}).get('caption', '')
            if cap:
                imgs['libadwaita' if re.search(r'WITHOUT|stock|no gtk-4\.0', cap, re.I) else 'libadwaita-override'] = f
        known = {}
        for sc, f in imgs.items():
            if f in byfile: known[sc] = byfile[f]
        scenes = []
        names = [x for x in SCENE_ORDER if x in imgs] + sorted(x for x in imgs if x not in SCENE_ORDER)
        for sc in names:
            f = imgs[sc]
            k = known.get(sc) or {}
            scenes.append(dict(scene=sc, title=SCENE_TITLE.get(sc, sc), file=f, bytes=os.path.getsize(os.path.join(SCREENS, f)),
                               caption=k.get('caption') or 'Real GTK render under Xvfb on x86_64 (Debian trixie userland); caption not yet published by the renderer.'))
        status = 'rendered' if len(scenes) >= 5 else ('partial' if scenes else 'pending')
        out.append(dict(slug=s, title=j.get('title') or titles.get(s) or m.get('title') or s, status=status, scenes=scenes,
                        themes=j.get('themes', {}), notes=j.get('notes', []), meta=m, has_json=bool(j)))
    js = 'window.MANIFEST_BUILT = %s;\nwindow.LOOKS = %s;\n' % (json.dumps(time.strftime('%Y-%m-%d %H:%M:%S')), json.dumps(out, ensure_ascii=False, separators=(',', ':')))
    p = os.path.join(SCREENS, 'manifest.js')
    tmp = p + '.tmp'
    with open(tmp, 'w', encoding='utf-8') as f: f.write(js)
    os.replace(tmp, p)
    n = sum(len(x['scenes']) for x in out)
    print('manifest.js: %d looks, %d images (%s)' % (len(out), n, ', '.join('%s:%d' % (x['slug'], len(x['scenes'])) for x in out)))

if __name__ == '__main__':
    main()
