# Boards for the Appearance (theme) setting: Dark (default), Light, Follow system. Phone and tablet, dark and light renderings.
import sys; sys.path.insert(0,'.')
from p7c import *
D=DARK; Lt=LIGHT
EXPL='Dark is the default. Follow system switches with Android’s setting.'
LABEL={'dark':'Dark','light':'Light','system':'Follow system'}
def swatch(T,kind,w=84,hh=56):
    """A miniature of the app in one palette: ground, a header bar, a card with a green button."""
    def mini(P,ww,x0,clip=''):
        return (f'<div style="position:absolute;left:{x0}px;top:0;width:{ww}px;height:{hh}px;background:{P["bg"]};{clip}">'
                f'<div style="position:absolute;left:6px;top:6px;width:{int(w*0.34)}px;height:5px;border-radius:3px;background:{P["text"]};opacity:.85"></div>'
                f'<div style="position:absolute;left:6px;top:17px;width:{w-12}px;height:{hh-34}px;border-radius:6px;background:{P["surf"]};border:1px solid {P["line"]};box-sizing:border-box"></div>'
                f'<div style="position:absolute;left:11px;top:{hh-15}px;width:{int(w*0.42)}px;height:8px;border-radius:4px;background:{P["acc"]}"></div></div>')
    if kind=='dark': inner=mini(DARK,w,0)
    elif kind=='light': inner=mini(LIGHT,w,0)
    else: inner=mini(DARK,w,0)+mini(LIGHT,w,0,'clip-path:polygon(100% 0,100% 100%,0 100%);')
    return f'<div aria-hidden="true" style="position:relative;width:{w}px;height:{hh}px;border-radius:10px;overflow:hidden;border:1px solid {T["line"]};flex:none">{inner}</div>'
def radio(on,T):
    if on: return f'<div style="width:22px;height:22px;border-radius:11px;background:{T["acc"]};display:flex;align-items:center;justify-content:center;flex:none">{ico(I["check"],14,T["accink"],2.8)}</div>'
    return f'<div style="width:22px;height:22px;border-radius:11px;border:2px solid {T["line"]};box-sizing:border-box;flex:none"></div>'
def tile(T,kind,sel,w=None,sw=(84,56)):
    """Compact choice: swatch and label, the radio as a corner badge (three across)."""
    bd=f'2px solid {T["acc"]}' if sel else f'1px solid {T["line"]}'
    pad='11px' if sel else '12px'
    return (f'<div role="radio" aria-checked="{"true" if sel else "false"}" style="position:relative;flex:1;min-width:0;display:flex;flex-direction:column;align-items:center;gap:8px;padding:{pad} 4px 10px;border-radius:16px;background:{T["acctint"] if sel else T["surf"]};border:{bd};box-sizing:border-box">'
            f'<div style="position:absolute;top:6px;right:6px">{radio(sel,T)}</div><div style="height:14px"></div>'
            f'{swatch(T,kind,*sw)}<div style="font-size:12.5px;line-height:1.25;text-align:center;font-weight:{700 if sel else 600}">{LABEL[kind]}</div></div>')
def appearance_card(T,sel,sysnow=None):
    sub=EXPL
    if sel=='system': sub+=f' Android is set to {sysnow} right now.'
    return card_(T,f'<div style="padding:12px 0 14px"><div style="font-size:15.5px;font-weight:700">Appearance</div><div style="font-size:12.5px;line-height:1.45;color:{T["muted"]};margin:3px 0 12px">{sub}</div><div role="radiogroup" aria-label="Theme" style="display:flex;gap:8px">{tile(T,"dark",sel=="dark")}{tile(T,"light",sel=="light")}{tile(T,"system",sel=="system")}</div></div>')
def card_(T,*a,hl=None):
    return f'<div style="padding:0 16px;border-radius:18px;background:{T["surf"]};border:1px solid {hl or T["line"]}">'+''.join(a)+'</div>'
def lrow(T,title,sub,right='',first=False):
    bt='' if first else f'border-top:1px solid {T["line"]};'
    return f'<div style="display:flex;align-items:center;gap:12px;padding:12px 0;{bt}min-height:48px;box-sizing:border-box"><div style="flex:1;min-width:0"><div style="font-size:15px;font-weight:600">{title}</div><div style="font-size:12.5px;line-height:1.4;color:{T["muted"]}">{sub}</div></div>{right}{ico(I["chev"],20,T["muted"])}</div>'
def desktop_card(T):
    return card_(T,f'<div style="padding:12px 0 14px"><div style="font-size:15.5px;font-weight:700">Desktop scale</div><div style="font-size:12.5px;line-height:1.45;color:{T["muted"]};margin:3px 0 10px">Whole numbers are fastest for desktop apps. Applies the next time the desktop starts.</div>{seg(["Auto","1×","2×","3×"],0,T)}<div class="m" style="font-size:11.5px;color:{T["muted"]};margin-top:8px">Auto = 2.5× · 1152 × 736</div></div>')
def list_card(T):
    return card_(T,lrow(T,'Keep Linux running','Notification, battery, background limit',chip('2 to check',T,'warn'),True)+lrow(T,'Report','Share diagnostics for a bug report')+lrow(T,'Doctor','7 passed · 1 warning')+lrow(T,'About','Version 0.1.0 · GPL-3.0'))
# ------------------------------------------------------------------ phone screens
def p_settings(T,sel,sysnow=None):
    return phone(appbar('Settings',T,False)+body(appearance_card(T,sel,sysnow),desktop_card(T),list_card(T),g=10),T)
def big(T,kind,sel,title,sub):
    return (f'<div role="radio" aria-checked="{"true" if sel else "false"}" style="display:flex;gap:14px;align-items:center;padding:14px;border-radius:18px;background:{T["acctint"] if sel else T["surf"]};border:{"2px solid "+T["acc"] if sel else "1px solid "+T["line"]};box-sizing:border-box">'
            f'{swatch(T,kind,96,64)}<div style="flex:1;min-width:0"><div style="font-size:16px;font-weight:700">{title}</div><div style="font-size:12.5px;line-height:1.45;color:{T["muted"]};margin-top:2px">{sub}</div></div>{radio(sel,T)}</div>')
def p_appearance(T,sel,sysnow='dark'):
    sysline=f'Switches with Android’s dark theme setting. Android is set to <b>{sysnow}</b> right now.'
    return phone(appbar('Appearance',T)+body(
        f'<p style="margin:0;font-size:14.5px;line-height:1.5;color:{T["muted"]}">{EXPL}</p>',
        big(T,'dark',sel=='dark','Dark','The default. Easy on the eyes, best on OLED.'),
        big(T,'light',sel=='light','Light','Brighter, higher contrast in daylight.'),
        big(T,'system',sel=='system','Follow system',sysline),
        note(T,'Changes apply at once and only to the app. The Linux desktop keeps its own theme, and the terminal keeps its colors.','mute','set'),g=12),T)
def pb(name,title,sub,items,T=D):
    w,hh,html=phones(title,sub,items,T); save(name,html); print(name,w,hh)
pb('PhoneSettingsTheme.dc.html','Phone: appearance setting','Settings with Appearance first (Dark is the default), the full Appearance screen, and Follow system while Android is in dark mode.',
   [('01 · SETTINGS, DARK (DEFAULT)',p_settings(D,'dark')),('02 · APPEARANCE',p_appearance(D,'dark')),('03 · FOLLOW SYSTEM, ANDROID DARK',p_settings(D,'system','dark'))])
pb('PhoneSettingsThemeLight.dc.html','Phone: appearance setting, light theme','What the app looks like after choosing Light, and Follow system while Android is in light mode.',
   [('01 · SETTINGS, LIGHT CHOSEN',p_settings(Lt,'light')),('02 · APPEARANCE, LIGHT',p_appearance(Lt,'light')),('03 · FOLLOW SYSTEM, ANDROID LIGHT',p_appearance(Lt,'system','light'))],Lt)
# ------------------------------------------------------------------ tablet frames (640x440)
NAV=[('Appearance','set'),('Desktop','desk'),('Keep Linux running','shield'),('Report','file'),('Doctor','check'),('About','globe')]
def side(T,active):
    items=''.join(f'<div style="display:flex;align-items:center;gap:10px;padding:8px 10px;border-radius:12px;font-size:13px;font-weight:{600 if n==active else 500};background:{T["surf2"] if n==active else "transparent"};color:{T["text"] if n==active else T["muted"]}">{ico(I[i],17,T["acc"] if n==active else T["muted"])}{n}</div>' for n,i in NAV)
    return f'<div style="width:190px;flex:none;box-sizing:border-box;padding:20px 10px;background:{T["deep"]};border-right:1px solid {T["line"]};display:flex;flex-direction:column;gap:4px"><div style="font-size:17px;font-weight:700;padding:0 10px 12px">Settings</div>{items}</div>'
def t_tile(T,kind,sel,sysnow=None):
    bd=f'2px solid {T["acc"]}' if sel else f'1px solid {T["line"]}'
    return (f'<div role="radio" aria-checked="{"true" if sel else "false"}" style="position:relative;flex:1;min-width:0;display:flex;flex-direction:column;align-items:center;gap:10px;padding:26px 8px 14px;border-radius:16px;background:{T["acctint"] if sel else T["surf"]};border:{bd};box-sizing:border-box">'
            f'<div style="position:absolute;top:9px;right:9px">{radio(sel,T)}</div>'
            f'{swatch(T,kind,112,74)}<div style="font-size:14px;font-weight:{700 if sel else 600};text-align:center">{LABEL[kind]}</div></div>')
def t_page(T,sel,sysnow='dark'):
    extra=f'<div style="font-size:13px;line-height:1.5;color:{T["muted"]}">Android is set to <b style="color:{T["text"]}">{sysnow}</b> right now, so the app is {sysnow}.</div>' if sel=='system' else ''
    main=(f'<div style="flex:1;min-width:0;padding:22px 26px;display:flex;flex-direction:column;gap:12px"><div style="font-size:20px;font-weight:700">Appearance</div>'
          f'<div style="font-size:13.5px;line-height:1.5;color:{T["muted"]}">{EXPL}</div>'
          f'<div role="radiogroup" aria-label="Theme" style="display:flex;gap:10px">{t_tile(T,"dark",sel=="dark")}{t_tile(T,"light",sel=="light")}{t_tile(T,"system",sel=="system")}</div>'
          f'{extra}{note(T,"Changes apply at once and only to the app. The Linux desktop keeps its own theme, and the terminal keeps its colors.","mute","set")}</div>')
    return tf(side(T,'Appearance')+main,640,440,T)
def t_order(T):
    main=(f'<div style="flex:1;min-width:0;padding:22px 26px;display:flex;flex-direction:column;gap:12px"><div style="font-size:20px;font-weight:700">Settings</div>'
          +card_(T,f'<div style="padding:10px 0 12px"><div style="font-size:14.5px;font-weight:700">Appearance</div><div style="font-size:12px;color:{T["muted"]};margin:2px 0 9px">{EXPL}</div><div role="radiogroup" aria-label="Theme" style="display:flex;gap:8px">{tile(T,"dark",True,sw=(64,42))}{tile(T,"light",False,sw=(64,42))}{tile(T,"system",False,sw=(64,42))}</div></div>')
          +card_(T,lrow(T,'Desktop scale','Auto · 2.5×',"",True)+lrow(T,'Keep Linux running','Notification, battery, background limit',chip('2 to check',T,'warn')))+'</div>')
    return tf(side(T,'Appearance')+main,640,440,T)
def tgrid(name,title,sub,frames,T=D):
    rows=(len(frames)+1)//2; H=130+rows*(440+60)+60
    inner='<div style="display:grid;grid-template-columns:repeat(2,640px);gap:28px 48px">'+''.join(f'<div>{cap(c,T)}{p}</div>' for c,p in frames)+'</div>'
    full(name,title,1500,H,board(1500,H,inner,T,'40px 48px',6,title,sub)); print(name,1500,H)
tgrid('TabletSettingsTheme.dc.html','Tablet: appearance setting','Appearance first in the Settings list, Dark selected by default, and Follow system while Android is in dark mode.',
   [('01 · SETTINGS ORDER, DARK (DEFAULT)',t_order(D)),('02 · APPEARANCE, DARK',t_page(D,'dark')),('03 · FOLLOW SYSTEM, ANDROID DARK',t_page(D,'system','dark'))])
tgrid('TabletSettingsThemeLight.dc.html','Tablet: appearance setting, light theme','What the app looks like after choosing Light, and Follow system while Android is in light mode.',
   [('01 · SETTINGS ORDER, LIGHT CHOSEN',t_order(Lt)),('02 · APPEARANCE, LIGHT',t_page(Lt,'light')),('03 · FOLLOW SYSTEM, ANDROID LIGHT',t_page(Lt,'system','light'))],Lt)
# ------------------------------------------------------------------ canvas.json: stack the four boards below the existing ones
import json,re
def _size(n):
    m=re.search(r'"width":(\d+),"height":(\d+)',open('project/'+n).read()); return int(m.group(1)),int(m.group(2))
_c=json.load(open('project/canvas.json'))
_new=[('PhoneSettingsTheme.dc.html','Phone: appearance setting'),('PhoneSettingsThemeLight.dc.html','Phone: appearance setting, light theme'),('TabletSettingsTheme.dc.html','Tablet: appearance setting'),('TabletSettingsThemeLight.dc.html','Tablet: appearance setting, light theme')]
_y=max(b['y']+b['h'] for k,b in _c['boards'].items() if k not in dict(_new))+100
for _n,_t in _new:
    if _n in _c['boards']: _y=_c['boards'][_n]['y']+_c['boards'][_n]['h']+100; continue
    _w,_h=_size(_n); _c['boards'][_n]={'h':_h,'title':_t,'w':_w,'x':0,'y':_y}; _c['order'].append(_n); _y+=_h+100
json.dump(_c,open('project/canvas.json','w'),indent=2,sort_keys=True)
print(len(_c['boards']),'boards')
