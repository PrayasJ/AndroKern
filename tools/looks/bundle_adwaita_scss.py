#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Release-time tool (not run on devices): builds catalog/looks/data/adwaita.scss, ONE self-contained SCSS file that the guest compiles with
# `sassc` to a GTK 3.24 Adwaita-derived theme in the Look Studio's palette (docs/LOOK-STUDIO-SPEC.md, docs/XFCE-THEMES.md 13.4).
#
# Input : the Debian `gtk+3.0` 3.24.49-3 source directory gtk/theme/Adwaita (LGPL-2.1-or-later, (c) The GTK Team):
#         gtk-contained.scss, _colors.scss, _drawing.scss, _common.scss, _colors-public.scss
# Output: the five files inlined in import order; `$variant` and the 14 palette variables of _colors.scss become @@placeholders@@ that
#         androkern-look replaces with sed; asset urls point at the resources compiled into libgtk (no asset files needed).
#
# usage: bundle_adwaita_scss.py <path to gtk/theme/Adwaita> [output]
import re, sys, os

PALETTE = ['base_color', 'text_color', 'bg_color', 'fg_color', 'selected_fg_color', 'selected_bg_color', 'borders_color',
           'headerbar_color', 'menu_color', 'popover_bg_color', 'sidebar_bg_color', 'warning_color', 'error_color', 'success_color']

src = sys.argv[1]
out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(__file__), '../../catalog/looks/data/adwaita.scss')

def rd(n): return open(os.path.join(src, n)).read()

colors = rd('_colors.scss')
for name in PALETTE:
    colors, n = re.subn(r'^\$%s:.*$' % name, '$%s: @@%s@@;' % (name, name), colors, flags=re.M)
    assert n == 1, name
common = rd('_common.scss').replace('url("assets/', 'url("resource:///org/gtk/libgtk/theme/Adwaita/assets/')
hdr = '''// SPDX-License-Identifier: LGPL-2.1-or-later
// SPDX-FileCopyrightText: The GTK Team
// GTK 3.24.49 Adwaita theme sources (Debian gtk+3.0 3.24.49-3, gtk/theme/Adwaita), inlined into one file by tools/looks/bundle_adwaita_scss.py.
// Placeholders (a name between two pairs of at signs) are replaced by /opt/androkern/bin/androkern-look before `sassc` runs. Derived work: keep this notice.
'''
body = hdr + "$variant: '@@variant@@';\n" + colors + '\n' + rd('_drawing.scss') + '\n' + common + '\n' + rd('_colors-public.scss')
open(out, 'w').write(body)
print('wrote', out, len(body), 'bytes')
