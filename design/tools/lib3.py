from lib2 import *
WALL='background:linear-gradient(150deg,#0F3340 0%,#0E1A2B 55%,#1D1236 100%)'
def tnav(active,Th=DARK):
    items=[('home','Home'),('term','Terminal'),('desk','Desktop'),('bak','Backups'),('set','Settings')]
    return f'<nav aria-label="Main" style="width:248px;box-sizing:border-box;background:{Th["deep"]};border-right:1px solid {Th["line"]};padding:28px 16px;display:flex;flex-direction:column;gap:6px"><div style="display:flex;align-items:center;gap:10px;padding:0 6px 24px">{mark(32,Th)}<span style="font-size:20px;font-weight:600">Andro<span style="color:{Th["acc"]}">Kern</span></span></div>'+''.join(f'<div style="display:flex;align-items:center;gap:12px;height:48px;padding:0 14px;border-radius:12px;font-size:15px;font-weight:500;background:{Th["surf2"] if i==active else "transparent"};color:{Th["text"] if i==active else Th["muted"]}">{ico(I[k],22,Th["acc"] if i==active else Th["muted"])}{t}</div>' for i,(k,t) in enumerate(items))+f'<div style="flex:1"></div><div class="m" style="font-size:12px;color:{Th["muted"]};padding:0 6px">v0.1.0 · schema 1</div></nav>'
def full(name,title,w,h,inner,Th=DARK): save(name,HEAD(title,Th)+inner+TAIL(w,h))
def page(inner,Th=DARK): return f'<div style="width:1280px;height:800px;display:flex;background:{Th["bg"]};color:{Th["text"]}">{inner}</div>'
def tf(content,w=640,h=440,Th=DARK): return f'<div style="width:{w}px;height:{h}px;box-sizing:border-box;border-radius:20px;border:1px solid {Th["line"]};background:{Th["bg"]};display:flex;position:relative;overflow:hidden;flex:none;color:{Th["text"]}">{content}</div>'
def grid4(name,title,sub,frames,Th=DARK):
    inner='<div style="display:grid;grid-template-columns:repeat(2,640px);gap:28px 48px">'+''.join(f'<div>{cap(c,Th)}{p}</div>' for c,p in frames)+'</div>'
    full(name,title,1500,1180,board(1500,1180,inner,Th,'40px 48px',6,title,sub))
def col(*a,g=12,p='24px',st=''): return f'<div style="flex:1;display:flex;flex-direction:column;gap:{g}px;padding:{p};min-width:0;{st}">'+''.join(a)+'</div>'
def tcenter(icon,title,body,actions,Th=DARK):
    return tf(f'<div style="flex:1;display:flex;align-items:center;justify-content:center;padding:28px"><div style="width:440px;display:flex;flex-direction:column;align-items:center;gap:14px;text-align:center">{icon}<h2 style="margin:0;font-size:24px">{title}</h2><p style="margin:0;font-size:15px;line-height:1.55;color:{Th["muted"]}">{body}</p><div style="display:flex;gap:10px;margin-top:6px;align-self:stretch">{actions}</div></div></div>')
sm=lambda i: i.replace('width="96" height="96"','width="72" height="72"')
b1=lambda t,k='primary': btn(t,DARK,k,48,'flex:1;font-size:15px')
def over(under,dlg,Th=DARK): return tf(f'<div style="flex:1;display:flex">{under}</div><div style="position:absolute;inset:0;background:rgba(0,0,0,.62);display:flex;align-items:center;justify-content:center;padding:20px">{dlg}</div>')
def ghostrow(Th=DARK): return f'<div style="flex:1;padding:22px;display:flex;flex-direction:column;gap:10px;opacity:.5"><div style="font-size:20px;font-weight:700">Settings</div>'+''.join(f'<div style="height:44px;border-radius:12px;background:{Th["surf"]};border:1px solid {Th["line"]}"></div>' for _ in range(6))+'</div>'
def tdlg(title,body,btns,icon=''): return f'<div style="width:420px">{dialog(title,body,"<div style=\'display:flex;gap:10px\'>"+btns+"</div>",DARK,icon)}</div>'
ic=lambda s,bg=None: f'<div style="width:44px;height:44px;border-radius:12px;background:{bg or DARK["redtint"]};display:flex;align-items:center;justify-content:center">{s}</div>'
