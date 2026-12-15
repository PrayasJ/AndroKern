import json
DARK=dict(bg='#0E1116',deep='#0A0D11',surf='#151A21',surf2='#1C232C',line='#2A3340',text='#E6EDF3',muted='#98A4B3',acc='#3DDC97',accink='#06241A',acctint='#13241F',amber='#FFB454',blue='#6CB6FF',red='#FF8A80',redtint='#2A1717',key='#2A3340',term='#151A21',termdeep='#12161C')
LIGHT=dict(bg='#F4F6F8',deep='#E9EDF1',surf='#FFFFFF',surf2='#EEF2F5',line='#D5DDE5',text='#14202B',muted='#52606F',acc='#0B7A52',accink='#FFFFFF',acctint='#E3F4EC',amber='#9A5B00',blue='#1D5FA8',red='#B3261E',redtint='#FCE8E6',key='#D5DDE5',term='#FFFFFF',termdeep='#F0F3F6')
ANIM='''.m{font-family:'JetBrains Mono',ui-monospace,monospace}
button{font-family:inherit;cursor:pointer}
.hx-draw{stroke-dasharray:100;animation:hxd 2.6s ease-in-out infinite}
@keyframes hxd{0%{stroke-dashoffset:100;opacity:1}50%,88%{stroke-dashoffset:0;opacity:1}100%{stroke-dashoffset:0;opacity:0}}
.hx-core{transform-box:fill-box;transform-origin:center;animation:hxc 2.6s ease-in-out infinite}
@keyframes hxc{0%,30%{transform:scale(0);opacity:1}48%{transform:scale(1.18)}58%,88%{transform:scale(1);opacity:1}100%{transform:scale(1);opacity:0}}
.hx-pulse{transform-box:fill-box;transform-origin:center;animation:hxp 1.8s ease-out infinite}
@keyframes hxp{0%{transform:scale(.8);opacity:.7}100%{transform:scale(2.6);opacity:0}}
.hx-chase{stroke-dasharray:22 78;animation:hxs 1.6s linear infinite}
@keyframes hxs{to{stroke-dashoffset:-100}}
.hx-fill{transform-box:fill-box;transform-origin:50% 100%;animation:hxf 3.2s ease-in-out infinite}
@keyframes hxf{0%{transform:scaleY(0);opacity:1}70%,92%{transform:scaleY(1);opacity:1}100%{transform:scaleY(1);opacity:0}}
.hx-breathe{transform-box:fill-box;transform-origin:center;animation:hxb 1.8s ease-in-out infinite}
@keyframes hxb{50%{transform:scale(1.15)}}
.cur{animation:blink 1s steps(1) infinite}
@keyframes blink{50%{opacity:0}}
@media (prefers-reduced-motion:reduce){*{animation:none!important}}'''
def HEAD(title,T=DARK):
    return f'''<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>{title}</title>
<script src="./support.js"></script>
</head>
<body>
<x-dc>
<helmet>
<link href="https://fonts.googleapis.com/css2?family=Inter:wght@400;500;600;700&family=JetBrains+Mono:wght@400;500;700&display=swap" rel="stylesheet">
<style>
body{{margin:0;background:{T['bg']};font-family:Inter,system-ui,sans-serif;color:{T['text']}}}
{ANIM}
</style>
</helmet>
'''
def TAIL(w,h): return f'''</x-dc>
<script type="text/x-dc" data-dc-script data-props='{{"$preview":{{"width":{w},"height":{h}}}}}'>
class Component extends DCLogic {{
  renderVals() {{ return {{}}; }}
}}
</script>
</body>
</html>
'''
HEXD='M48 8 82 27V65L48 84 14 65V27Z'
def mark(s,T=DARK,label=None):
    aria=f'role="img" aria-label="{label}"' if label else 'aria-hidden="true"'
    return f'<svg viewBox="0 0 96 96" width="{s}" height="{s}" {aria} style="display:block"><path d="{HEXD}" fill="none" stroke="{T["acc"]}" stroke-width="7" stroke-linejoin="round"/><circle cx="48" cy="46" r="13" fill="{T["amber"]}"/></svg>'
def loader(kind,s,T=DARK,label='Loading'):
    base=f'<path d="{HEXD}" fill="none" stroke="{T["line"]}" stroke-width="7" stroke-linejoin="round"/>'
    hx=lambda cls,extra='',col=None: f'<path class="{cls}" pathLength="100" d="{HEXD}" fill="none" stroke="{col or T["acc"]}" stroke-width="7" stroke-linejoin="round" stroke-linecap="round" {extra}/>'
    core=lambda cls='': f'<circle class="{cls}" cx="48" cy="46" r="13" fill="{T["amber"]}"/>'
    if kind=='draw': body=hx('hx-draw')+core('hx-core')
    elif kind=='pulse': body=f'<path d="{HEXD}" fill="none" stroke="{T["acc"]}" stroke-width="7" stroke-linejoin="round"/><circle class="hx-pulse" cx="48" cy="46" r="13" fill="none" stroke="{T["amber"]}" stroke-width="3"/>'+core('hx-breathe')
    elif kind=='fill': body=f'<clipPath id="c{s}{kind}"><path d="{HEXD}"/></clipPath><g clip-path="url(#c{s}{kind})"><rect class="hx-fill" x="14" y="8" width="68" height="76" fill="{T["acc"]}" opacity=".35"/></g>'+f'<path d="{HEXD}" fill="none" stroke="{T["acc"]}" stroke-width="7" stroke-linejoin="round"/>'+core()
    else: body=base+hx('hx-chase')+core('hx-breathe')
    return f'<svg viewBox="0 0 96 96" width="{s}" height="{s}" role="img" aria-label="{label}" style="display:block">{body}</svg>'
def ico(d,s=22,c='#E6EDF3',sw=1.8): return f'<svg viewBox="0 0 24 24" width="{s}" height="{s}" fill="none" stroke="{c}" stroke-width="{sw}" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">{d}</svg>'
I={'home':'<path d="M4 11l8-7 8 7v9H4z"/>','term':'<path d="M5 8l5 4-5 4M12 17h7"/>','desk':'<rect x="3" y="4" width="18" height="12" rx="2"/><path d="M8 20h8M12 16v4"/>','bak':'<path d="M12 4v12M7 11l5 5 5-5M5 20h14"/>','up':'<path d="M12 20V8M7 13l5-5 5 5M5 4h14"/>','set':'<circle cx="12" cy="12" r="3"/><path d="M12 3v3M12 18v3M3 12h3M18 12h3M5.6 5.6l2.1 2.1M16.3 16.3l2.1 2.1M5.6 18.4l2.1-2.1M16.3 7.7l2.1-2.1"/>','check':'<path d="M5 12l4 4 10-10"/>','warn':'<path d="M12 4 3 20h18zM12 10v4M12 17v.01"/>','x':'<path d="M6 6l12 12M18 6 6 18"/>','chev':'<path d="M9 6l6 6-6 6"/>','back':'<path d="M15 6l-6 6 6 6"/>','kb':'<rect x="3" y="6" width="18" height="12" rx="2"/><path d="M7 10h.01M11 10h.01M15 10h.01M8 14h8"/>','shield':'<path d="M12 3 5 6v5c0 5 3 8 7 10 4-2 7-5 7-10V6z"/>','file':'<path d="M6 3h8l4 4v14H6z"/>','wifi':'<path d="M3 9a14 14 0 0 1 18 0M6 13a9 9 0 0 1 12 0M9 17a4 4 0 0 1 6 0M12 20v.01"/>','disk':'<ellipse cx="12" cy="6" rx="8" ry="3"/><path d="M4 6v12c0 2 4 3 8 3s8-1 8-3V6"/>','pause':'<path d="M9 5v14M15 5v14"/>','globe':'<circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c3 3 3 15 0 18M12 3c-3 3-3 15 0 18"/>','folder':'<path d="M3 7h7l2 2h9v10H3z"/>','lock':'<rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/>'}
def cap(t,T=DARK): return f'<div class="m" style="font-size:13px;letter-spacing:1px;color:{T["muted"]};margin-bottom:14px">{t}</div>'
def phone(content,T=DARK,w=390,h=844,r=40,extra=''):
    return f'<div style="width:{w}px;height:{h}px;box-sizing:border-box;border-radius:{r}px;border:1px solid {T["line"]};background:{T["bg"]};overflow:hidden;display:flex;flex-direction:column;flex:none;position:relative;{extra}">{content}</div>'
def prompt(cmd,T=DARK): return f'<div><span style="color:{T["acc"]}">alice</span><span style="color:{T["muted"]}">@debian</span> <span style="color:{T["blue"]}">~</span> <span style="color:{T["amber"]}">❯</span> {cmd}</div>'
def cur(T=DARK,w=9,h=17): return f'<span class="cur" style="display:inline-block;width:{w}px;height:{h}px;background:{T["text"]};vertical-align:-3px"></span>'
def btn(text,T=DARK,kind='primary',h=56,extra=''):
    if kind=='primary': st=f'border:0;background:{T["acc"]};color:{T["accink"]}'
    elif kind=='outline': st=f'border:1px solid {T["acc"]};background:transparent;color:{T["acc"]}'
    elif kind=='danger': st=f'border:1px solid {T["red"]};background:transparent;color:{T["red"]}'
    else: st=f'border:0;background:{T["surf2"]};color:{T["text"]}'
    return f'<button style="height:{h}px;border-radius:{h//3+2}px;{st};font-size:16px;font-weight:700;padding:0 20px;{extra}">{text}</button>'
def board(w,h,inner,T=DARK,pad='40px 48px',gap=6,title=None,sub=None):
    t=''
    if title: t=f'<h1 style="margin:0;font-size:32px;font-weight:700;letter-spacing:-0.5px">{title}</h1>'
    if sub: t+=f'<p style="margin:0 0 20px;font-size:15px;color:{T["muted"]}">{sub}</p>'
    return f'<div style="width:{w}px;height:{h}px;box-sizing:border-box;padding:{pad};background:{T["bg"]};display:flex;flex-direction:column;gap:{gap}px;color:{T["text"]}">{t}{inner}</div>\n'
def stage(name,state,detail='',T=DARK):
    if state=='done': ic=f'<div style="width:24px;height:24px;border-radius:12px;background:{T["acc"]};display:flex;align-items:center;justify-content:center">{ico(I["check"],15,T["accink"],2.6)}</div>'; col=T['text']
    elif state=='active': ic=f'<div style="width:24px;height:24px;border-radius:12px;border:3px solid {T["line"]};border-top-color:{T["amber"]};box-sizing:border-box"></div>'; col=T['text']
    elif state=='error': ic=f'<div style="width:24px;height:24px;border-radius:12px;background:{T["red"]};display:flex;align-items:center;justify-content:center">{ico(I["x"],14,T["bg"],2.6)}</div>'; col=T['text']
    else: ic=f'<div style="width:24px;height:24px;border-radius:12px;border:2px solid {T["line"]};box-sizing:border-box"></div>'; col=T['muted']
    d=f'<span style="font-size:13px;color:{T["muted"]}">{detail}</span>' if detail else ''
    return f'<div style="display:flex;align-items:center;gap:14px;min-height:40px">{ic}<div style="display:flex;flex-direction:column;gap:1px;flex:1"><span style="font-size:15px;font-weight:{600 if state=="active" else 500};color:{col}">{name}</span>{d}</div></div>'
def bar(pct,T=DARK,h=8): return f'<div style="height:{h}px;border-radius:{h//2}px;background:{T["line"]};overflow:hidden"><div style="width:{pct}%;height:100%;background:{T["acc"]};border-radius:{h//2}px"></div></div>'
def card(inner,T=DARK,pad=20,extra=''): return f'<div style="background:{T["surf"]};border:1px solid {T["line"]};border-radius:18px;padding:{pad}px;{extra}">{inner}</div>'
def row(title,sub,right,T=DARK,first=False):
    bt='' if first else f'border-top:1px solid {T["line"]};'
    s=f'<span style="font-size:13px;color:{T["muted"]};line-height:1.4">{sub}</span>' if sub else ''
    return f'<div style="display:flex;align-items:center;gap:14px;padding:14px 0;{bt}min-height:44px;box-sizing:border-box"><div style="flex:1;display:flex;flex-direction:column;gap:2px"><span style="font-size:15px;font-weight:500">{title}</span>{s}</div>{right}</div>'
def toggle(on,T=DARK):
    bg=T['acc'] if on else T['line']; x='22px' if on else '2px'; kn=T['accink'] if on else T['muted']
    return f'<div style="width:46px;height:28px;border-radius:14px;background:{bg};position:relative;flex:none"><div style="position:absolute;top:2px;left:{x};width:24px;height:24px;border-radius:12px;background:{kn}"></div></div>'
def chip(text,T=DARK,kind='ok'):
    c={'ok':(T['acctint'],T['acc']),'warn':(T['surf2'],T['amber']),'err':(T['redtint'],T['red']),'mute':(T['surf2'],T['muted'])}[kind]
    return f'<span style="font-size:12px;font-weight:600;padding:4px 10px;border-radius:999px;background:{c[0]};color:{c[1]};white-space:nowrap">{text}</span>'
def keys(T=DARK,pad=8):
    def r(n,p): return f'<div style="display:flex;gap:6px;padding:0 {p}px">'+''.join(f'<div style="flex:1;height:44px;border-radius:8px;background:{T["key"]}"></div>' for _ in range(n))+'</div>'
    return f'<div style="background:{T["termdeep"]};padding:8px 0 22px;display:flex;flex-direction:column;gap:8px">{r(10,6)}{r(9,22)}{r(7,44)}</div>'
def extrakeys(T=DARK,h=44,pad=8):
    return f'<div style="display:flex;gap:6px;padding:{pad}px;background:{T["deep"]}">'+''.join(f'<button class="m" style="flex:1;height:{h}px;border:0;border-radius:10px;background:{T["surf2"]};color:{T["text"]};font-size:13px;font-weight:600">{k}</button>' for k in ['ESC','TAB','CTRL','ALT','←','↓','↑','→'])+'</div>'
def tabs(T=DARK,names=('alice@debian','build'),pad='12px 12px 0'):
    out=''
    for i,n in enumerate(names):
        a=i==0
        out+=f'<div class="m" style="display:flex;align-items:center;gap:8px;padding:0 14px;height:40px;border-radius:12px 12px 0 0;font-size:13px;background:{T["term"] if a else "transparent"};color:{T["text"] if a else T["muted"]}">{n}{"<span style=color:"+T["muted"]+">×</span>" if a else ""}</div>'
    return f'<div style="display:flex;gap:6px;padding:{pad};background:{T["deep"]}">{out}<div style="display:flex;align-items:center;padding:0 12px;height:40px;font-size:18px;color:{T["muted"]}">+</div></div>'
def appbar(title,T=DARK,back=True,right=''):
    b=f'<div style="width:44px;height:44px;display:flex;align-items:center;justify-content:center;margin-left:-10px">{ico(I["back"],24,T["text"])}</div>' if back else ''
    return f'<div style="display:flex;align-items:center;gap:6px;padding:20px 24px 8px">{b}<h1 style="margin:0;font-size:22px;font-weight:700;flex:1">{title}</h1>{right}</div>'
def save(name,html): open(f'project/{name}','w').write(html)
