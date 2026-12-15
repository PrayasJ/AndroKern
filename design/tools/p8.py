# Boards for the "Keep Linux running" guidance card with the Shizuku path (PLAN.md, Phase 2, phantom process killer).
import sys; sys.path.insert(0,'.')
from p7c import *
D=DARK; Lt=LIGHT
CMD1='device_config put activity_manager max_phantom_processes 2147483647'
CMD2='settings put global settings_enable_monitor_phantom_procs false'
ADB='adb shell "settings put global settings_enable_monitor_phantom_procs false"'
START='adb shell sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh'
def mono(T,lines,fs=11.5):
    return f'<div class="m" style="padding:12px 14px;border-radius:12px;background:{T["deep"]};border:1px solid {T["line"]};font-size:{fs}px;line-height:1.55;color:{T["text"]};overflow-wrap:anywhere">'+'<br>'.join(lines)+'</div>'
def srow(T,title,sub,chip_html,first=False):
    bt='' if first else f'border-top:1px solid {T["line"]};'
    return f'<div style="display:flex;align-items:center;gap:12px;padding:12px 0;{bt}"><div style="flex:1;min-width:0"><div style="font-size:15px;font-weight:600">{title}</div><div style="font-size:12.5px;line-height:1.4;color:{T["muted"]}">{sub}</div></div>{chip_html}</div>'
def opt(T,ic,title,sub,right='',hl=False):
    return f'<div style="display:flex;gap:12px;align-items:flex-start;padding:13px 14px;border-radius:16px;background:{T["acctint"] if hl else T["surf"]};border:1px solid {T["acc"] if hl else T["line"]}"><div style="width:38px;height:38px;border-radius:11px;background:{T["surf2"]};display:flex;align-items:center;justify-content:center;flex:none">{ico(I[ic],21,T["acc"] if hl else T["muted"])}</div><div style="flex:1;min-width:0"><div style="font-size:14.5px;font-weight:600;display:flex;gap:8px;align-items:center;flex-wrap:wrap">{title}{right}</div><div style="font-size:12.5px;line-height:1.45;color:{T["muted"]};margin-top:2px">{sub}</div></div></div>'
def card_(T,*a,hl=None):
    return f'<div style="padding:4px 16px;border-radius:18px;background:{T["surf"]};border:1px solid {hl or T["line"]}">'+''.join(a)+'</div>'
def sh_icon(T,col=None):
    c=col or T['muted']
    return hexs(f'<path d="M40 38h16M40 46h16M40 54h10" stroke="{c}" stroke-width="4" stroke-linecap="round" fill="none"/>',c)
sm2=lambda i: i.replace('width="96" height="96"','width="72" height="72"')
RESTART='<b>May need repeating after a restart.</b> This is a one-time change, but Android can reset it when the device reboots; the card shows when that has happened.'
def hdr(T): return h('Keep Linux running','Android can stop background programs to save power. These settings keep terminals and installs alive.',T)
# ------------------------------------------------------------ phone screens
def k_overview(T):
    rows=srow(T,'Notification','Shows that sessions are running, which keeps them alive.',chip('On',T,'ok'),True)+srow(T,'Battery','Choose “Unrestricted” for AndroKern.',chip('Optimized',T,'warn'))
    lim=(f'<div style="font-size:15.5px;font-weight:700;margin-top:2px">Background process limit</div>'
         f'<div style="font-size:12.5px;line-height:1.5;color:{T["muted"]};margin-top:-6px">Android 12 and later stops background child processes once the device has more than 32. Pick one way to lift the limit:</div>'
         +opt(T,'shield','Shizuku',"One tap, no computer. Needs Shizuku running.",chip('Easiest',T,'ok'),True)
         +opt(T,'set','Developer options','On Android 14 and later: turn on “Disable child process restrictions”.')
         +opt(T,'term','adb command','Run it once from a computer. Copy it from here.'))
    return phone(appbar('Keep Linux running',T)+body(card_(T,rows),lim,g=10,p='0 24px')+foot(B('Fix it for me with Shizuku',T),btn('Copy the adb command',T,'secondary',48,'width:100%')),T)
def k_missing(T):
    return phone(appbar('Shizuku',T)+body(h('Shizuku is not installed','Shizuku is a free app that lets other apps run a few system commands, with your permission and without root. AndroKern would use it once, to lift the background process limit.',T),
        card_(T,srow(T,'Shizuku','Not installed',chip('Missing',T,'warn'),True)),
        f'<div style="font-size:15px;font-weight:700;margin-top:2px">After installing, start it either way</div>',
        opt(T,'wifi','On this device','Developer options › Wireless debugging, pair, then tap “Start” in Shizuku.'),
        opt(T,'term','From a computer','Run this once, with USB or wireless debugging on:'),mono(T,[START],11),g=10)
        +foot(B('Get Shizuku',T),btn('Use the adb command instead',T,'ghost',44,'width:100%')),T)
def k_stopped(T):
    return phone(appbar('Shizuku',T)+body(h('Shizuku is installed but not running','Shizuku has to be started before apps can use it. It stays on until the device restarts.',T),
        card_(T,srow(T,'Shizuku','Installed',chip('Stopped',T,'warn'),True)),
        f'<div style="font-size:15px;font-weight:700;margin-top:2px">Start it</div>',
        pitem(T,'Open Shizuku',0,'','wait').replace('border:2px solid','border:2px solid')+pitem(T,'Tap “Start via wireless debugging”',0,'','wait')+pitem(T,'Come back here and check again',0,'','wait'),
        note(T,'After a restart Shizuku stops, so this step may need repeating.','mute','warn'),g=10)
        +foot(B('Open Shizuku',T),btn('Check again',T,'secondary',48,'width:100%')),T)
def k_perm(T):
    dlg=f'<div style="padding:18px;border-radius:20px;background:{T["surf2"]};border:1px solid {T["line"]}"><div style="font-size:16px;font-weight:700">Allow AndroKern to use Shizuku?</div><div style="font-size:13px;line-height:1.5;color:{T["muted"]};margin-top:6px">This is Shizuku’s own prompt. It appears after you tap “Allow AndroKern” below.</div><div style="display:flex;gap:10px;margin-top:12px;justify-content:flex-end"><span style="font-size:14px;font-weight:600;color:{T["muted"]};padding:8px 10px">Deny</span><span style="font-size:14px;font-weight:700;color:{T["acc"]};padding:8px 10px">Allow</span></div></div>'
    return phone(appbar('Shizuku',T)+body(h('Allow AndroKern','Shizuku is running. AndroKern needs your permission to use it.',T),
        card_(T,srow(T,'Shizuku','Running',chip('Ready',T,'ok'),True)),dlg,
        f'<div style="font-size:14px;font-weight:700">What AndroKern will run</div>',mono(T,[CMD1,CMD2]),
        note(T,'Only these two commands, only after you tap. Nothing else.','mute','shield'),g=10)
        +foot(B('Allow AndroKern',T),btn('Not now',T,'ghost',44,'width:100%')),T)
def k_apply(T):
    return phone(appbar('Fixing the limit',T,False)+body(h('Applying…','Running two commands through Shizuku, then reading the values back.',T),
        mono(T,[f'<span style="color:{T["acc"]}">$</span> '+CMD1,f'<span style="color:{T["amber"]}">$</span> '+CMD2]),
        card_(T,pitem(T,'Raise the process limit',100,'done','done')+pitem(T,'Stop the process monitor',60,'running','active')+pitem(T,'Read the values back',0,'waiting','wait')),
        note(T,'You can leave this screen. The commands take a few seconds.','mute','shield'),g=12),T)
def k_done(T):
    vals=card_(T,srow(T,'max_phantom_processes','Read back from Android',f'<span class="m" style="font-size:12px;color:{T["acc"]};font-weight:700">2147483647</span>',True)+srow(T,'monitor_phantom_procs','Read back from Android',f'<span class="m" style="font-size:12px;color:{T["acc"]};font-weight:700">false</span>'))
    return phone(appbar('Keep Linux running',T)+body(f'<div style="display:flex;flex-direction:column;align-items:center;gap:10px;padding-top:6px">{sm2(hexs(okcore(T),T["acc"]))}<h1 style="margin:0;font-size:25px">Limit lifted</h1></div>',
        f'<p style="margin:0;font-size:14px;line-height:1.5;color:{T["muted"]};text-align:center">Android will no longer stop AndroKern’s background programs because of the process count.</p>',vals,note(T,RESTART,'warn','warn'),g=12)
        +foot(B('Done',T),btn('Undo this change',T,'secondary',48,'width:100%')),T)
def k_fail(T):
    return phone(appbar('Keep Linux running',T)+body(f'<div style="display:flex;flex-direction:column;align-items:center;gap:10px;padding-top:6px">{sm2(hexs(errcore(T),T["red"],"stroke-dasharray=\"14 9\""))}<h1 style="margin:0;font-size:25px">That did not work</h1></div>',
        f'<p style="margin:0;font-size:14px;line-height:1.5;color:{T["muted"]};text-align:center">Shizuku stopped before the second command finished. Nothing was changed that you cannot undo.</p>',
        note(T,'<span class="m" style="font-size:12px">Shizuku: connection lost (binder died)</span>','err','warn'),
        f'<div style="font-size:14px;font-weight:700;margin-top:2px">Or run it yourself</div>',mono(T,[ADB.replace('"','&quot;')]),g=12)
        +foot(B('Try again',T),btn('Copy the adb command',T,'secondary',48,'width:100%')),T)
# ------------------------------------------------------------ phone boards
def pb(name,title,sub,items,T=D):
    w,hh,html=phones(title,sub,items,T); save(name,html); print(name,w,hh)
pb('PhoneKeepRunning.dc.html','Phone: keep Linux running, with Shizuku','The guidance card and the Shizuku path: overview, not installed, stopped, permission, applying, done, failure.',
   [('01 · OVERVIEW, THREE WAYS',k_overview(D)),('02 · SHIZUKU NOT INSTALLED',k_missing(D)),('03 · INSTALLED, NOT RUNNING',k_stopped(D)),('04 · RUNNING, NEEDS PERMISSION',k_perm(D)),('05 · APPLYING',k_apply(D)),('06 · APPLIED AND VERIFIED',k_done(D)),('07 · FAILED, FALL BACK TO ADB',k_fail(D))])
pb('PhoneKeepRunningLight.dc.html','Phone: keep Linux running, light theme','Overview, permission, applying and applied on the light palette.',
   [('01 · OVERVIEW, THREE WAYS',k_overview(Lt)),('02 · RUNNING, NEEDS PERMISSION',k_perm(Lt)),('03 · APPLYING',k_apply(Lt)),('04 · APPLIED AND VERIFIED',k_done(Lt))],Lt)
# ------------------------------------------------------------ tablet frames (640x440)
def tk(T,title,left,right,acts=''):
    return tpage(T,'Settings › Keep Linux running'+(' › '+title if title else ''),tcol(*left,w=250,g=10)+tcol(*right,g=10),acts)
def tt_overview(T):
    rows=srow(T,'Notification','Keeps sessions alive.',chip('On',T,'ok'),True)+srow(T,'Battery','Choose “Unrestricted”.',chip('Optimized',T,'warn'))
    return tk(T,'',[ptxt('Android can stop background programs to save power. These settings keep terminals and installs alive.',T),card_(T,rows)],
        [f'<div style="font-size:15px;font-weight:700">Background process limit</div>',opt(T,'shield','Shizuku','One tap, no computer. Needs Shizuku running.',chip('Easiest',T,'ok'),True),opt(T,'set','Developer options','Android 14+: “Disable child process restrictions”.'),opt(T,'term','adb command','Run once from a computer.')])
def tt_missing(T):
    return tk(T,'Shizuku',[ptxt('Shizuku is a free app that lets other apps run a few system commands, with your permission and without root. AndroKern uses it once to lift the background process limit.',T),card_(T,srow(T,'Shizuku','Not installed',chip('Missing',T,'warn'),True))],
        [f'<div style="font-size:15px;font-weight:700">After installing, start it either way</div>',opt(T,'wifi','On this device','Developer options › Wireless debugging, pair, then “Start” in Shizuku.'),opt(T,'term','From a computer','Run once, with debugging on:'),mono(T,[START],10.5)],tb('Use adb instead',T,'ghost')+tb('Get Shizuku',T))
def tt_stopped(T):
    return tk(T,'Shizuku',[ptxt('Shizuku has to be started before apps can use it. It stays on until the device restarts.',T),card_(T,srow(T,'Shizuku','Installed',chip('Stopped',T,'warn'),True))],
        [f'<div style="font-size:15px;font-weight:700">Start it</div>',card_(T,pitem(T,'Open Shizuku',0,'','wait')+pitem(T,'Tap “Start via wireless debugging”',0,'','wait')+pitem(T,'Come back and check again',0,'','wait')),note(T,'After a restart Shizuku stops, so this may need repeating.','mute','warn')],tb('Check again',T,'secondary')+tb('Open Shizuku',T))
def tt_perm(T):
    dlg=f'<div style="padding:14px;border-radius:16px;background:{T["surf2"]};border:1px solid {T["line"]}"><div style="font-size:14.5px;font-weight:700">Allow AndroKern to use Shizuku?</div><div style="font-size:12px;color:{T["muted"]};margin-top:4px">Shizuku’s own prompt, shown after you tap “Allow AndroKern”.</div></div>'
    return tk(T,'Shizuku',[ptxt('Shizuku is running. AndroKern needs your permission to use it.',T),card_(T,srow(T,'Shizuku','Running',chip('Ready',T,'ok'),True)),dlg],
        [f'<div style="font-size:15px;font-weight:700">What AndroKern will run</div>',mono(T,[CMD1,CMD2],11),note(T,'Only these two commands, only after you tap.','mute','shield')],tb('Not now',T,'ghost')+tb('Allow AndroKern',T))
def tt_apply(T):
    return tk(T,'Applying',[ptxt('Running two commands through Shizuku, then reading the values back.',T),note(T,'You can leave this screen.','mute','shield')],
        [mono(T,[f'<span style="color:{T["acc"]}">$</span> '+CMD1,f'<span style="color:{T["amber"]}">$</span> '+CMD2],11),card_(T,pitem(T,'Raise the process limit',100,'done','done')+pitem(T,'Stop the process monitor',60,'running','active')+pitem(T,'Read the values back',0,'waiting','wait'))])
def tt_done(T):
    vals=card_(T,srow(T,'max_phantom_processes','Read back',f'<span class="m" style="font-size:12px;color:{T["acc"]};font-weight:700">2147483647</span>',True)+srow(T,'monitor_phantom_procs','Read back',f'<span class="m" style="font-size:12px;color:{T["acc"]};font-weight:700">false</span>'))
    return tk(T,'Done',[f'<div style="display:flex;gap:12px;align-items:center">{hexs(okcore(T),T["acc"],"",56)}<div style="font-size:19px;font-weight:700">Limit lifted</div></div>',ptxt('Android will no longer stop AndroKern’s background programs because of the process count.',T)],
        [vals,note(T,RESTART,'warn','warn')],tb('Undo this change',T,'secondary')+tb('Done',T))
def tt_fail(T):
    return tk(T,'Failed',[f'<div style="display:flex;gap:12px;align-items:center">{hexs(errcore(T),T["red"],"stroke-dasharray=\"14 9\"",56)}<div style="font-size:19px;font-weight:700">That did not work</div></div>',ptxt('Shizuku stopped before the second command finished. Nothing was changed that you cannot undo.',T),note(T,'<span class="m" style="font-size:12px">Shizuku: connection lost (binder died)</span>','err','warn')],
        [f'<div style="font-size:15px;font-weight:700">Or run it yourself</div>',mono(T,[ADB.replace('"','&quot;')],11)],tb('Copy the adb command',T,'secondary')+tb('Try again',T))
def tgrid(name,title,sub,frames,T=D):
    rows=(len(frames)+1)//2; H=130+rows*(440+60)+60
    inner='<div style="display:grid;grid-template-columns:repeat(2,640px);gap:28px 48px">'+''.join(f'<div>{cap(c,T)}{p}</div>' for c,p in frames)+'</div>'
    full(name,title,1500,H,board(1500,H,inner,T,'40px 48px',6,title,sub)); print(name,1500,H)
tgrid('TabletKeepRunning.dc.html','Tablet: keep Linux running, with Shizuku','The guidance card and the Shizuku path: overview, not installed, stopped, permission, applying, done, failure.',
   [('01 · OVERVIEW, THREE WAYS',tt_overview(D)),('02 · SHIZUKU NOT INSTALLED',tt_missing(D)),('03 · INSTALLED, NOT RUNNING',tt_stopped(D)),('04 · RUNNING, NEEDS PERMISSION',tt_perm(D)),('05 · APPLYING',tt_apply(D)),('06 · APPLIED AND VERIFIED',tt_done(D)),('07 · FAILED, FALL BACK TO ADB',tt_fail(D))])
tgrid('TabletKeepRunningLight.dc.html','Tablet: keep Linux running, light theme','Overview, permission, applying and applied on the light palette.',
   [('01 · OVERVIEW, THREE WAYS',tt_overview(Lt)),('02 · RUNNING, NEEDS PERMISSION',tt_perm(Lt)),('03 · APPLYING',tt_apply(Lt)),('04 · APPLIED AND VERIFIED',tt_done(Lt))],Lt)
# ------------------------------------------------------------ canvas.json: stack the four boards below the existing ones
import json,re
def _size(n):
    m=re.search(r'"width":(\d+),"height":(\d+)',open('project/'+n).read()); return int(m.group(1)),int(m.group(2))
_c=json.load(open('project/canvas.json'))
_new=[('PhoneKeepRunning.dc.html','Phone: keep Linux running, with Shizuku'),('PhoneKeepRunningLight.dc.html','Phone: keep Linux running, light theme'),('TabletKeepRunning.dc.html','Tablet: keep Linux running, with Shizuku'),('TabletKeepRunningLight.dc.html','Tablet: keep Linux running, light theme')]
_y=max(b['y']+b['h'] for k,b in _c['boards'].items() if k not in dict(_new))+100
for _n,_t in _new:
    if _n in _c['boards']: _y=_c['boards'][_n]['y']+_c['boards'][_n]['h']+100; continue
    _w,_h=_size(_n); _c['boards'][_n]={'h':_h,'title':_t,'w':_w,'x':0,'y':_y}; _c['order'].append(_n); _y+=_h+100
json.dump(_c,open('project/canvas.json','w'),indent=2,sort_keys=True)
print(len(_c['boards']),'boards')
