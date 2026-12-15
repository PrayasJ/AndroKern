from lib import *
T=DARK
def phones(title,sub,items,T=DARK,gap=48,h=1040):
    n=len(items); w=n*390+(n-1)*gap+96
    inner=f'<div style="display:flex;gap:{gap}px">'+''.join(f'<div>{cap(c,T)}{p}</div>' for c,p in items)+'</div>'
    return w,h,HEAD(title,T)+board(w,h,inner,T,'40px 48px',6,title,sub)+TAIL(w,h)
def ghost(T=DARK,title='Settings'):
    rows=''.join(f'<div style="height:56px;border-radius:14px;background:{T["surf"]};border:1px solid {T["line"]}"></div>' for _ in range(7))
    return f'<div style="flex:1;padding:28px 24px;display:flex;flex-direction:column;gap:12px;opacity:.55"><div style="font-size:22px;font-weight:700;margin-bottom:6px">{title}</div>{rows}</div>'
def dim(under,top,T=DARK,align='center'):
    jc={'center':'center','bottom':'flex-end'}[align]
    return phone(f'{under}<div style="position:absolute;inset:0;background:rgba(0,0,0,.62);display:flex;flex-direction:column;justify-content:{jc};padding:{"0 24px" if align=="center" else "0"}">{top}</div>',T)
def dialog(title,body,buttons,T=DARK,icon=''):
    return f'<div style="background:{T["surf"]};border:1px solid {T["line"]};border-radius:24px;padding:24px;display:flex;flex-direction:column;gap:14px">{icon}<h2 style="margin:0;font-size:21px;line-height:1.25">{title}</h2><div style="font-size:15px;line-height:1.55;color:{T["muted"]}">{body}</div><div style="display:flex;flex-direction:column;gap:10px;margin-top:6px">{buttons}</div></div>'
def sheet(title,body,T=DARK,extra=''):
    return f'<div style="background:{T["surf"]};border-top:1px solid {T["line"]};border-radius:28px 28px 0 0;padding:12px 24px 28px;display:flex;flex-direction:column;gap:16px;{extra}"><div style="width:40px;height:4px;border-radius:2px;background:{T["line"]};align-self:center"></div><h2 style="margin:0;font-size:20px">{title}</h2>{body}</div>'
def seg(opts,sel,T=DARK):
    return f'<div style="display:flex;padding:4px;border-radius:14px;background:{T["bg"]};border:1px solid {T["line"]}">'+''.join(f'<div style="flex:1;height:44px;border-radius:10px;display:flex;align-items:center;justify-content:center;font-size:14px;font-weight:600;background:{T["acc"] if i==sel else "transparent"};color:{T["accink"] if i==sel else T["muted"]}">{o}</div>' for i,o in enumerate(opts))+'</div>'
def slider(pct,T=DARK):
    return f'<div style="position:relative;height:28px"><div style="position:absolute;left:0;right:0;top:12px;height:4px;border-radius:2px;background:{T["line"]}"></div><div style="position:absolute;left:0;width:{pct}%;top:12px;height:4px;border-radius:2px;background:{T["acc"]}"></div><div style="position:absolute;left:calc({pct}% - 14px);top:0;width:28px;height:28px;border-radius:14px;background:{T["acc"]}"></div></div>'
def center(icon_svg,title,body,actions,T=DARK):
    return phone(f'<div style="flex:1;padding:0 28px;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:18px;text-align:center">{icon_svg}<h1 style="margin:0;font-size:24px;line-height:1.2">{title}</h1><p style="margin:0;font-size:15px;line-height:1.55;color:{T["muted"]}">{body}</p></div><div style="padding:0 24px 28px;display:flex;flex-direction:column;gap:10px">{actions}</div>',T)
def hexs(inner,col,dash='',s=96): return f'<svg viewBox="0 0 96 96" width="{s}" height="{s}" aria-hidden="true" style="display:block"><path d="{HEXD}" fill="none" stroke="{col}" stroke-width="7" stroke-linejoin="round" {dash}/>{inner}</svg>'
def okcore(T=DARK): return f'<circle cx="48" cy="46" r="16" fill="{T["acc"]}"/><path d="M40 46 46 52 57 39" fill="none" stroke="{T["accink"]}" stroke-width="5" stroke-linecap="round" stroke-linejoin="round"/>'
def errcore(T=DARK): return f'<circle cx="48" cy="46" r="16" fill="{T["red"]}"/><path d="M48 38V47M48 54V54.5" stroke="{T["bg"]}" stroke-width="5" stroke-linecap="round"/>'
def corehex(T=DARK,col=None): return f'<circle cx="48" cy="46" r="13" fill="{T["amber"]}"/>'
def wall(inner,T=DARK,r=0): return f'<div style="flex:1;background:linear-gradient(160deg,#12303A,#0E1A2B 60%,#1B1233);position:relative;display:flex;flex-direction:column">{inner}</div>'
def mono(t,T=DARK,c=None): return f'<span class="m" style="color:{c or T["muted"]}">{t}</span>'
def trow(label,val,T=DARK,first=False): return row(label,'',f'<span style="font-size:14px;color:{T["muted"]}">{val}</span>',T,first)
