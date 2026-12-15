import sys; sys.path.insert(0,'.')
from lib3 import *
D=DARK; Lt=LIGHT
# ---------------------------------------------------------------- building blocks
def dev(kind,T,col=None,s=34):
    c=col or T['acc']
    if kind=='tablet': g=f'<rect x="3" y="6" width="26" height="20" rx="3" fill="none" stroke="{c}" stroke-width="2"/><circle cx="26" cy="16" r="1" fill="{c}"/>'
    else: g=f'<rect x="9" y="3" width="14" height="26" rx="3" fill="none" stroke="{c}" stroke-width="2"/><path d="M14 25h4" stroke="{c}" stroke-width="2" stroke-linecap="round"/>'
    return f'<svg viewBox="0 0 32 32" width="{s}" height="{s}" aria-hidden="true" style="flex:none">{g}</svg>'
def devcard(kind,name,sub,T,active=False,w=None):
    bd=T['acc'] if active else T['line']
    return f'<div style="flex:1;min-width:0;display:flex;flex-direction:column;align-items:center;gap:6px;padding:14px 8px;border-radius:16px;background:{T["surf"]};border:1px solid {bd}">{dev(kind,T,T["acc"] if active else T["muted"],36)}<div style="font-size:15px;font-weight:600">{name}</div><div style="font-size:12px;color:{T["muted"]}">{sub}</div></div>'
def arrow(T,col=None): return f'<svg viewBox="0 0 32 16" width="30" height="16" aria-hidden="true" style="flex:none"><path d="M2 8H28M22 2l6 6-6 6" fill="none" stroke="{col or T["amber"]}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/></svg>'
def pair(T,a=('tablet','Brave Ark','This device'),b=('phone','OnePlus 13','Other device'),act=0,flip=False):
    return f'<div style="display:flex;align-items:center;gap:10px">{devcard(a[0],a[1],a[2],T,act==0)}{arrow(T)}{devcard(b[0],b[1],b[2],T,act==1)}</div>'
def qr(T,s=190):
    n=25; seed=[7]
    def rnd():
        seed[0]=(seed[0]*1103515245+12345)&0x7fffffff; return (seed[0]>>16)&1
    fin=lambda x,y: x<8 and y<8 or x>n-9 and y<8 or x<8 and y>n-9
    m=s/ (n+2)
    out=''
    for y in range(n):
        for x in range(n):
            if fin(x,y): continue
            if rnd(): out+=f'<rect x="{(x+1)*m:.1f}" y="{(y+1)*m:.1f}" width="{m+.4:.1f}" height="{m+.4:.1f}"/>'
    def finder(x0,y0): 
        X=(x0+1)*m; Y=(y0+1)*m
        return f'<rect x="{X}" y="{Y}" width="{7*m}" height="{7*m}" fill="#0E1116"/><rect x="{X+m}" y="{Y+m}" width="{5*m}" height="{5*m}" fill="#fff"/><rect x="{X+2*m}" y="{Y+2*m}" width="{3*m}" height="{3*m}" fill="#0E1116"/>'
    return f'<svg viewBox="0 0 {s} {s}" width="{s}" height="{s}" role="img" aria-label="QR code for pairing" style="display:block;border-radius:14px;background:#fff;flex:none"><g fill="#0E1116">{out}</g>{finder(0,0)}{finder(n-7,0)}{finder(0,n-7)}</svg>'
def codebox(T,code='482 915',fs=34):
    a,b=code.split(' ')
    dg=lambda t:''.join(f'<span class="m" style="width:{fs*.78:.0f}px;height:{fs*1.5:.0f}px;border-radius:10px;background:{T["surf2"]};border:1px solid {T["line"]};display:inline-flex;align-items:center;justify-content:center;font-size:{fs}px;font-weight:700">{c}</span>' for c in t)
    return f'<div style="display:flex;gap:6px;align-items:center;justify-content:center">{dg(a)}<span style="width:8px"></span>{dg(b)}</div>'
def words(T,ws=('maple','river','seven'),fs=20):
    return '<div style="display:flex;gap:8px;justify-content:center;flex-wrap:wrap">'+''.join(f'<span class="m" style="padding:10px 16px;border-radius:12px;background:{T["acctint"]};color:{T["acc"]};font-size:{fs}px;font-weight:700">{w}</span>' for w in ws)+'</div>'
def timer(T,t='1:48',pct=88):
    return f'<div style="display:flex;align-items:center;gap:10px;justify-content:center;font-size:13px;color:{T["muted"]}"><span class="m" style="color:{T["amber"]};font-weight:700">{t}</span><span>until the code expires</span></div>'
def ckb(on,T,dis=False):
    if on: return f'<div style="width:26px;height:26px;border-radius:8px;background:{T["acc"]};display:flex;align-items:center;justify-content:center;flex:none">{ico(I["check"],16,T["accink"],2.8)}</div>'
    return f'<div style="width:26px;height:26px;border-radius:8px;border:2px solid {T["line"] if not dis else T["line"]};box-sizing:border-box;flex:none"></div>'
def citem(T,title,sub,size,on,tag='',first=False,extra=''):
    bt='' if first else f'border-top:1px solid {T["line"]};'
    sb=f'<span style="font-size:12.5px;color:{T["muted"]};line-height:1.35">{sub}</span>' if sub else ''
    return f'<div style="display:flex;align-items:center;gap:12px;padding:11px 0;{bt}">{ckb(on,T)}<div style="flex:1;min-width:0;display:flex;flex-direction:column;gap:2px"><span style="font-size:15px;font-weight:600;display:flex;gap:8px;align-items:center;flex-wrap:wrap">{title}{tag}</span>{sb}{extra}</div><span class="m" style="font-size:13px;color:{T["muted"]};white-space:nowrap">{size}</span></div>'
def pitem(T,name,pct,detail,state='active'):
    ic={'done':f'<div style="width:22px;height:22px;border-radius:11px;background:{T["acc"]};display:flex;align-items:center;justify-content:center;flex:none">{ico(I["check"],14,T["accink"],2.8)}</div>','active':f'<div style="width:22px;height:22px;border-radius:11px;border:3px solid {T["line"]};border-top-color:{T["amber"]};box-sizing:border-box;flex:none"></div>','wait':f'<div style="width:22px;height:22px;border-radius:11px;border:2px solid {T["line"]};box-sizing:border-box;flex:none"></div>','pause':f'<div style="width:22px;height:22px;border-radius:11px;background:{T["amber"]};display:flex;align-items:center;justify-content:center;flex:none">{ico(I["pause"],12,T["bg"],2.4)}</div>'}[state]
    b=bar(pct,T,6) if state in('active','pause') else ''
    col=T['text'] if state!='wait' else T['muted']
    return f'<div style="display:flex;gap:12px;padding:9px 0;align-items:flex-start">{ic}<div style="flex:1;min-width:0;display:flex;flex-direction:column;gap:5px"><div style="display:flex;justify-content:space-between;gap:8px"><span style="font-size:14.5px;font-weight:{600 if state=="active" else 500};color:{col}">{name}</span><span class="m" style="font-size:12px;color:{T["muted"]};white-space:nowrap">{detail}</span></div>{b}</div></div>'
def note(T,text,kind='mute',icon=None):
    c={'mute':(T['surf'],T['muted'],T['line']),'warn':(T['surf'],T['amber'],T['amber']),'err':(T['redtint'],T['red'],T['red']),'ok':(T['acctint'],T['acc'],T['acc'])}[kind]
    ic=ico(I[icon],20,c[1]) if icon else ''
    return f'<div style="display:flex;gap:10px;align-items:flex-start;padding:12px 14px;border-radius:14px;background:{c[0]};border:1px solid {c[2] if kind!="mute" else T["line"]};font-size:13px;line-height:1.5;color:{T["text"] if kind=="mute" else c[1] if kind=="ok" else T["text"]}"><span style="flex:none;margin-top:1px">{ic}</span><div>{text}</div></div>'
def stat(T,items):
    return '<div style="display:flex;gap:10px">'+''.join(f'<div style="flex:1;padding:12px;border-radius:14px;background:{T["surf"]};border:1px solid {T["line"]}"><div class="m" style="font-size:11px;letter-spacing:1px;color:{T["muted"]}">{k}</div><div style="font-size:18px;font-weight:700;margin-top:4px">{v}</div></div>' for k,v in items)+'</div>'
def foot(*b): return '<div style="padding:12px 24px 28px;display:flex;flex-direction:column;gap:10px">'+''.join(b)+'</div>'
def body(*a,g=14,p='4px 24px 0'): return f'<div style="flex:1;padding:{p};display:flex;flex-direction:column;gap:{g}px;overflow:hidden;min-height:0">'+''.join(a)+'</div>'
def h(t,s,T): return f'<div><h1 style="margin:0;font-size:25px;line-height:1.2">{t}</h1><p style="margin:8px 0 0;font-size:14.5px;line-height:1.5;color:{T["muted"]}">{s}</p></div>'
def B(t,T,k='primary',hh=54): return btn(t,T,k,hh,'width:100%')
# ---------------------------------------------------------------- phone screens
def p_settings(T):
    r=lambda ic,t,s,hl=False: f'<div style="display:flex;align-items:center;gap:14px;padding:14px 16px;border-radius:16px;background:{T["acctint"] if hl else T["surf"]};border:1px solid {T["acc"] if hl else T["line"]}"><div style="width:40px;height:40px;border-radius:12px;background:{T["surf2"]};display:flex;align-items:center;justify-content:center">{ico(I[ic],22,T["acc"] if hl else T["muted"])}</div><div style="flex:1"><div style="font-size:15.5px;font-weight:600">{t}</div><div style="font-size:12.5px;color:{T["muted"]}">{s}</div></div>{ico(I["chev"],20,T["muted"])}</div>'
    return phone(appbar('Settings',T,False)+body(r('bak','Backups','Last: today 09:12'),r('disk','Storage','4.1 GB used'),r('globe','Move to another device','Send or receive your setup over Wi-Fi',True),r('up','Updates','Up to date'),r('shield','Privacy','No telemetry'),r('check','Doctor','All checks passed'),g=10),T)
def p_role(T):
    c=lambda ic,t,s,pr=False: f'<div style="padding:20px;border-radius:20px;background:{T["surf"]};border:1px solid {T["acc"] if pr else T["line"]};display:flex;flex-direction:column;gap:10px"><div style="display:flex;align-items:center;gap:12px"><div style="width:48px;height:48px;border-radius:14px;background:{T["acctint"]};display:flex;align-items:center;justify-content:center">{ico(I[ic],26,T["acc"])}</div><div style="font-size:19px;font-weight:700">{t}</div></div><div style="font-size:14px;line-height:1.5;color:{T["muted"]}">{s}</div></div>'
    return phone(appbar('Move to another device',T)+body(h('Bring your setup along','Send your files and settings to a new phone or tablet, directly over your Wi-Fi. Nothing goes through the internet.',T),c('up','Send my setup','This is the device that has your data. You choose what to send.',True),c('bak','Receive a setup','This is the new device. It waits for a code from the old one.'),note(T,'Both devices need AndroKern 0.2 or newer, and to be on the same Wi-Fi. Keep them plugged in for large transfers.','mute','wifi'),g=14),T)
def p_pair_send(T):
    return phone(appbar('Send my setup',T)+body(pair(T,act=0),f'<div style="display:flex;justify-content:center">{qr(T,196)}</div>',f'<div style="text-align:center;font-size:13.5px;color:{T["muted"]}">On the new device choose <b style="color:{T["text"]}">Receive a setup</b>, then scan this code or type</div>',codebox(T),timer(T),f'<div style="display:flex;align-items:center;gap:10px;justify-content:center;font-size:13.5px;color:{T["muted"]}"><span class="hx-breathe" style="width:10px;height:10px;border-radius:5px;background:{T["amber"]}"></span>Waiting for the other device…</div>',g=14),T)+''
def p_confirm(T,send=True):
    me,other=('Brave Ark','OnePlus 13') if send else ('OnePlus 13','Brave Ark')
    pr=pair(T,('tablet','Brave Ark','Sending'),('phone','OnePlus 13','Receiving'),act=0 if send else 1)
    return phone(appbar('Check the other device',T)+body(h('Do the words match?','Both screens must show exactly the same three words before anything is sent. If not, stop: someone else may be on your network.',T),pr,f'<div style="padding:20px 14px;border-radius:20px;background:{T["surf"]};border:1px solid {T["line"]}">{words(T)}</div>',note(T,('Nothing is sent until <b>both</b> devices confirm.'),'mute','shield'),g=16),T)+''
def p_confirm_full(T,send=True):
    s=p_confirm(T,send)
    return s.replace('</div></div>','</div></div>',1)
def with_foot(screen_html,foot_html):
    # insert footer before the closing of the phone frame
    i=screen_html.rfind('</div>')
    return screen_html[:i]+foot_html+'</div>'
def p_confirm_s(T,send=True):
    return with_foot(p_confirm(T,send),foot(B('Confirm: they match',T),B("These don't match",T,'danger',48)))
def p_choose(T):
    tag=lambda t,k='mute': chip(t,T,k)
    items=(citem(T,'Home folder','alice · 2,184 files · 3 of 4 folders picked','3.2 GB',True,'',True,f'<span style="font-size:12.5px;color:{T["acc"]};font-weight:600">Pick folders ›</span>')
        +citem(T,'Shell and dotfiles','zsh, Oh My Zsh, Powerlevel10k config','42 MB',True)
        +citem(T,'Installed system','Debian with all packages (same architecture)','790 MB',True,tag('or just the list'))
        +citem(T,'Desktop add-on','XFCE packages and settings','1 MB',True)
        +citem(T,'App settings and layout','Theme, font size, layout choices','12 KB',True))
    sens=citem(T,'Sensitive items','SSH keys, GPG keys, browser profiles','180 MB',False,tag('off','warn'),True)
    return phone(appbar('Choose what to send',T)+body(f'<div style="padding:0 16px;border-radius:18px;background:{T["surf"]};border:1px solid {T["line"]}">{items}</div>',f'<div style="padding:0 16px;border-radius:18px;background:{T["surf"]};border:1px solid {T["amber"]}">{sens}</div>',stat(T,[('TOTAL','4.0 GB'),('TIME','about 6 min')]),note(T,'The new device has <b>38 GB</b> free: enough.','ok','check'),g=10,p='0 24px')+foot(B('Start sending',T)),T)
def p_progress(T,recv=False,paused=False):
    ttl='Receiving' if recv else 'Sending'
    its=pitem(T,'Home folder',62,'2.0 of 3.2 GB','pause' if paused else 'active')+pitem(T,'Shell and dotfiles',100,'42 MB','done')+pitem(T,'Installed system',0,'waiting','wait')+pitem(T,'Desktop add-on',0,'waiting','wait')+pitem(T,'App settings',0,'waiting','wait')
    big=f'<div style="padding:18px;border-radius:20px;background:{T["surf"]};border:1px solid {T["line"]}"><div style="display:flex;justify-content:space-between;align-items:baseline"><span style="font-size:32px;font-weight:700">41%</span><span class="m" style="font-size:13px;color:{T["muted"]}">{"38 MB/s" if not paused else "paused"}</span></div><div style="margin:10px 0 8px">{bar(41,T,10)}</div><div class="m" style="display:flex;justify-content:space-between;font-size:12px;color:{T["muted"]}"><span>1.7 of 4.0 GB</span><span>{"about 3 min left" if not paused else "resume when ready"}</span></div></div>'
    stage=note(T,'Files are checked as they arrive and only put in place at the end, so a cancel leaves the new device untouched.','mute','shield') if recv else note(T,'Keep this screen on if you can. A notification keeps the transfer running if you switch apps.','mute','wifi')
    return phone(appbar(f'{ttl} your setup',T,False)+body(pair(T,('tablet','Brave Ark',''),('phone','OnePlus 13',''),act=1 if recv else 0),big,f'<div style="padding:4px 14px;border-radius:18px;background:{T["surf"]};border:1px solid {T["line"]}">{its}</div>',stage,g=12,p='0 24px')+foot(btn('Resume' if paused else 'Pause',T,'primary' if paused else 'secondary',50,'width:100%'),btn('Cancel transfer',T,'ghost',44,'width:100%')),T)
def p_enter(T):
    return phone(appbar('Receive a setup',T)+body(h('Scan or type the code','Open Move to another device on the old device, choose Send my setup, and scan the code it shows.',T),f'<div style="height:210px;border-radius:20px;background:#05070A;border:1px solid {T["line"]};position:relative;display:flex;align-items:center;justify-content:center"><div style="width:140px;height:140px;border-radius:16px;border:3px solid {T["acc"]}"></div><div style="position:absolute;bottom:12px;font-size:12px;color:#98A4B3">Point the camera at the QR code</div></div>',f'<div style="text-align:center;font-size:13px;color:{T["muted"]}">or type the 6-digit code</div>',codebox(T,'482 91_',30),g=14)+foot(B('Find the other device',T,'secondary',52)),T)
def p_finding(T):
    return phone(appbar('Receive a setup',T)+f'<div style="flex:1;display:flex;flex-direction:column;align-items:center;justify-content:center;gap:18px;text-align:center;padding:0 28px">{loader("chase",104,T,"Searching")}<div><h1 style="margin:0;font-size:23px">Looking on your Wi-Fi…</h1><p style="margin:8px 0 0;font-size:14.5px;color:{T["muted"]};line-height:1.5">Found <b style="color:{T["text"]}">Brave Ark</b> with code 482 915. Making a private connection.</p></div><div style="align-self:stretch;text-align:left">{stage("Same Wi-Fi network","done","Home-5G",T)}{stage("Found Brave Ark","done","192.168.1.24",T)}{stage("Secure connection","active","checking the code",T)}{stage("Compare words","wait","",T)}</div></div>'+foot(btn('Cancel',T,'ghost',44,'width:100%')),T)
def p_done(T,recv=False):
    its=[('Home folder','3.2 GB'),('Shell and dotfiles','42 MB'),('Installed system','790 MB'),('Desktop add-on','1 MB'),('App settings','12 KB')]
    lst=''.join(f'<div style="display:flex;justify-content:space-between;padding:9px 0;{"border-top:1px solid "+T["line"] if i else ""};font-size:14.5px"><span style="display:flex;gap:10px;align-items:center">{ico(I["check"],16,T["acc"],2.6)}{n}</span><span class="m" style="color:{T["muted"]};font-size:13px">{s}</span></div>' for i,(n,s) in enumerate(its))
    if recv: extra=note(T,'Your previous data on this device is kept as <b>home.before-restore</b> until you delete it in Storage.','warn','folder'); acts=B('Open terminal',T)+btn('Delete the previous data',T,'ghost',44,'width:100%')
    else: extra=note(T,'Nothing was deleted or changed on this device. You can keep using it, or wipe it later from Settings.','mute','shield'); acts=B('Done',T)
    return phone(f'<div style="flex:1;padding:36px 24px 0;display:flex;flex-direction:column;gap:14px;overflow:hidden"><div style="display:flex;flex-direction:column;align-items:center;gap:12px;text-align:center">{hexs(okcore(T),T["acc"],"",84)}<h1 style="margin:0;font-size:25px">{"Your setup arrived" if recv else "Transfer complete"}</h1><p style="margin:0;font-size:14.5px;color:{T["muted"]}">4.0 GB in 5 min 41 s · checksum verified</p></div><div style="padding:6px 16px;border-radius:18px;background:{T["surf"]};border:1px solid {T["line"]}">{lst}</div>{extra}</div>'+foot(acts),T)
def p_pick(T):
    fl=''.join(citem(T,n,s,z,on,'',i==0) for i,(n,s,z,on) in enumerate([('Documents','612 files','1.4 GB',True),('Projects','1,340 files','1.7 GB',True),('Pictures','98 files','112 MB',True),('Downloads','134 files','2.6 GB',False)]))
    under=f'<div style="flex:1">{ghost(T,"Choose what to send")}</div>'
    return dim(under,sheet('Pick folders',f'<div style="padding:0 14px;border-radius:16px;background:{T["bg"]};border:1px solid {T["line"]}">{fl}</div><div style="font-size:12.5px;color:{T["muted"]}">Hidden files (dotfiles) are always included with Shell and dotfiles.</div>'+B('Use these 3 folders',T,'primary',50),T),T,'bottom')
def p_sensitive(T):
    under=f'<div style="flex:1">{ghost(T,"Choose what to send")}</div>'
    return dim(under,dialog('Send your private keys?',f'This includes SSH keys, GPG keys and browser profiles (saved logins). They are sent encrypted, but anyone who confirms the transfer on the new device gets them.<div style="margin-top:10px">{ico(I["warn"],18,T["amber"])}<span style="margin-left:8px;color:{T["text"]}">Only continue if the new device is yours.</span></div>',B('Include private keys',T,'danger',50)+B('Leave them out',T,'secondary',50),T),T)
def p_cancel(T):
    under=f'<div style="flex:1">{ghost(T,"Sending")}</div>'
    return dim(under,dialog('Cancel the transfer?','Nothing has been changed on the new device, and your data here is untouched. You can start again later; finished parts are not reused.',B('Keep sending',T,'primary',50)+B('Cancel transfer',T,'danger',50),T),T)
def err(T,icon,title,body_,acts,sub=''):
    return center(icon,title,body_+sub,acts,T)
def p_interrupted(T):
    ic=hexs(f'<rect x="38" y="35" width="6" height="22" rx="2" fill="{T["amber"]}"/><rect x="52" y="35" width="6" height="22" rx="2" fill="{T["amber"]}"/>',T['line'])
    return err(T,ic,'Connection lost','The Wi-Fi dropped at 41% (1.7 of 4.0 GB). When the devices see each other again the transfer continues from where it stopped, nothing is sent twice.',B('Try to reconnect now',T)+btn('Keep waiting',T,'secondary',48,'width:100%')+btn('Cancel transfer',T,'ghost',44,'width:100%'),f'<div class="m" style="margin-top:12px;font-size:12px;color:{T["amber"]}">Retrying… attempt 3</div>')
def p_wrong(T):
    ic=hexs(errcore(T),T['red'],'stroke-dasharray="14 9"')
    return err(T,ic,'That code is not right','The code did not match. After 3 wrong tries the pairing locks, and a new code is needed. 2 tries left.',B('Type it again',T)+btn('Scan the QR code instead',T,'secondary',48,'width:100%'))
def p_expired(T):
    ic=hexs(f'<circle cx="48" cy="46" r="17" fill="none" stroke="{T["amber"]}" stroke-width="4"/><path d="M48 36V47L55 52" fill="none" stroke="{T["amber"]}" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/>',T['line'])
    return err(T,ic,'The code expired','Codes last 2 minutes so nobody can use an old one. Start again on the old device to get a new code.',B('Get a new code',T)+btn('Back',T,'ghost',44,'width:100%'))
def p_space(T):
    ic=hexs(f'<path d="M36 52V42L48 34 60 42V52Z M44 52V46H52V52" fill="none" stroke="{T["red"]}" stroke-width="4" stroke-linejoin="round"/>',T['red'])
    st=stat(T,[('NEEDED','4.0 GB'),('FREE HERE','1.9 GB')])
    return err(T,ic,'Not enough space on this device','The new device needs 2.1 GB more. Free some space, or send less: leave out the installed system and reinstall the package list instead (saves 790 MB), or skip some folders.',B('Choose what to send again',T)+btn('Open Storage settings',T,'secondary',48,'width:100%')+btn('Cancel',T,'ghost',44,'width:100%'),f'<div style="margin-top:14px">{st}</div>')
def p_version(T):
    ic=hexs(corehex(T),T['amber'])
    return err(T,ic,'Update the app on the new device first','The new device runs AndroKern 0.1.0; the data on the old one is from 0.2.0 and needs the newer version to be read safely. Nothing was sent.',B('Check for updates',T)+btn('Send only files, not the system',T,'secondary',48,'width:100%')+btn('Back',T,'ghost',44,'width:100%'))
def p_router(T):
    ic=hexs(f'<path d="M34 50C40 42 56 42 62 50M40 56C44 51 52 51 56 56M48 62H48.5" fill="none" stroke="{T["amber"]}" stroke-width="4" stroke-linecap="round"/><path d="M32 34L64 66" stroke="{T["red"]}" stroke-width="4" stroke-linecap="round"/>',T['line'])
    return err(T,ic,"Your router blocks this","The two devices are on the same Wi-Fi but the router does not let them talk to each other (guest network or client isolation). A direct link between the two devices works without the router.",B('Use Wi-Fi Direct',T)+btn('Use one device’s hotspot',T,'secondary',48,'width:100%')+btn('Try the Wi-Fi again',T,'ghost',44,'width:100%'))
# ---------------------------------------------------------------- phone boards
def pb(name,title,sub,items,T=D,wide6=False):
    w,hh,html=phones(title,sub,items,T); save(name,html); print(name,w,hh)
pb('PhoneMigrateSend.dc.html','Phone: move to another device, sending','From Settings to the first confirm: choose a role, pair with a QR code, check the three words, choose what to send.',[('01 · SETTINGS ENTRY',p_settings(D)),('02 · CHOOSE A ROLE',p_role(D)),('03 · PAIR (OLD DEVICE)',with_foot(p_pair_send(D),foot(btn('Cancel',D,'ghost',44,'width:100%')))),('04 · CHECK THE WORDS',p_confirm_s(D,True)),('05 · CHOOSE WHAT TO SEND',p_choose(D))])
pb('PhoneMigrateReceive.dc.html','Phone: move to another device, receiving','The new device: scan or type the code, find the other device, check the words, receive, done.',[('01 · SCAN OR TYPE THE CODE',p_enter(D)),('02 · FINDING THE OTHER DEVICE',p_finding(D)),('03 · CHECK THE WORDS',p_confirm_s(D,False)),('04 · RECEIVING',p_progress(D,True)),('05 · DONE',p_done(D,True))])
pb('PhoneMigrateMore.dc.html','Phone: sending progress, summary and sheets','Progress on the old device, its summary, the folder picker, the private-keys warning and the cancel confirmation.',[('01 · SENDING',p_progress(D)),('02 · PAUSED',p_progress(D,False,True)),('03 · TRANSFER COMPLETE',p_done(D)),('04 · PICK FOLDERS',p_pick(D)),('05 · PRIVATE KEYS WARNING',p_sensitive(D)),('06 · CANCEL',p_cancel(D))])
pb('PhoneMigrateStates.dc.html','Phone: move to another device, problems','Interrupted transfer that resumes, wrong and expired code, not enough space, version mismatch, and a router that blocks device-to-device traffic.',[('01 · CONNECTION LOST, WILL RESUME',p_interrupted(D)),('02 · WRONG CODE',p_wrong(D)),('03 · CODE EXPIRED',p_expired(D)),('04 · NOT ENOUGH SPACE',p_space(D)),('05 · UPDATE THE NEW DEVICE FIRST',p_version(D)),('06 · ROUTER BLOCKS THE DEVICES',p_router(D))])
pb('PhoneMigrateLight.dc.html','Phone: move to another device, light theme','The main path on the light palette: role, pairing, check the words, choose what to send, and progress.',[('01 · CHOOSE A ROLE',p_role(Lt)),('02 · PAIR (OLD DEVICE)',with_foot(p_pair_send(Lt),foot(btn('Cancel',Lt,'ghost',44,'width:100%')))),('03 · CHECK THE WORDS',p_confirm_s(Lt,True)),('04 · CHOOSE WHAT TO SEND',p_choose(Lt)),('05 · SENDING',p_progress(Lt))],Lt)
# ---------------------------------------------------------------- tablet frames (640x440)
def tpage(T,title,bodyh,acts='',left=None):
    return tf(f'<div style="flex:1;display:flex;flex-direction:column;padding:22px 26px;gap:12px;min-width:0"><div style="font-size:20px;font-weight:700">{title}</div><div style="flex:1;display:flex;gap:20px;min-height:0">{bodyh}</div>{("<div style=display:flex;gap:10px;justify-content:flex-end>"+acts+"</div>") if acts else ""}</div>',640,440,T)
tb=lambda t,T,k='primary': btn(t,T,k,44,'font-size:14.5px;padding:0 22px')
def tcol(*a,w=None,g=10): return f'<div style="{"width:"+str(w)+"px;flex:none;" if w else "flex:1;"}display:flex;flex-direction:column;gap:{g}px;min-width:0">'+''.join(a)+'</div>'
ptxt=lambda t,T: f'<div style="font-size:14px;line-height:1.55;color:{T["muted"]}">{t}</div>'
def t_role(T):
    c=lambda ic,t,s,pr=False: f'<div style="flex:1;padding:18px;border-radius:18px;background:{T["surf"]};border:1px solid {T["acc"] if pr else T["line"]};display:flex;flex-direction:column;gap:10px"><div style="width:44px;height:44px;border-radius:12px;background:{T["acctint"]};display:flex;align-items:center;justify-content:center">{ico(I[ic],24,T["acc"])}</div><div style="font-size:17px;font-weight:700">{t}</div><div style="font-size:13px;line-height:1.5;color:{T["muted"]}">{s}</div></div>'
    return tpage(T,'Settings › Move to another device',tcol(ptxt('Send your files and settings to a new device directly over your Wi-Fi. Nothing goes through the internet.',T),f'<div style="display:flex;gap:14px;flex:1">{c("up","Send my setup","This device has your data. You choose what to send.",True)}{c("bak","Receive a setup","This is the new device. It waits for a code from the old one.")}</div>',note(T,'Both devices need AndroKern 0.2 or newer and the same Wi-Fi.','mute','wifi')))
def t_pair(T):
    return tpage(T,'Send my setup',tcol(f'<div style="display:flex;justify-content:center;align-items:center;flex:1">{qr(T,210)}</div>',w=250)+tcol(pair(T,act=0),ptxt('On the new device choose <b>Receive a setup</b>, then scan this code or type it.',T),codebox(T,'482 915',28),timer(T),f'<div style="display:flex;gap:10px;align-items:center;font-size:13px;color:{T["muted"]}"><span class="hx-breathe" style="width:10px;height:10px;border-radius:5px;background:{T["amber"]}"></span>Waiting for the other device…</div>',g=12),tb('Cancel',T,'secondary'))
def t_confirm(T,send=True):
    return tpage(T,'Check the other device',tcol(pair(T,('tablet','Brave Ark','Sending'),('phone','OnePlus 13','Receiving'),act=0 if send else 1),f'<div style="padding:18px 10px;border-radius:18px;background:{T["surf"]};border:1px solid {T["line"]}">{words(T,fs=16)}</div>',g=14)+tcol(ptxt('Both screens must show exactly the same three words before anything is sent. If they differ, stop: someone else may be on your network.',T),note(T,'Nothing is sent until <b>both</b> devices confirm.','mute','shield'),g=12),tb("These don't match",T,'danger')+tb('Confirm: they match',T))
def t_choose(T):
    items=(citem(T,'Home folder','3 of 4 folders · Pick…','3.2 GB',True,'',True)+citem(T,'Shell and dotfiles','zsh, Oh My Zsh, Powerlevel10k','42 MB',True)+citem(T,'Installed system','or just the package list','790 MB',True)+citem(T,'Desktop add-on and app settings','XFCE, theme, layout','1 MB',True))
    sens=citem(T,'Sensitive items','SSH, GPG keys, browser profiles','180 MB',False,chip('off',T,'warn'),True)
    return tpage(T,'Choose what to send',tcol(f'<div style="padding:0 14px;border-radius:16px;background:{T["surf"]};border:1px solid {T["line"]}">{items}</div>',f'<div style="padding:0 14px;border-radius:16px;background:{T["surf"]};border:1px solid {T["amber"]}">{sens}</div>',g=10)+tcol(stat(T,[('TOTAL','4.0 GB'),('TIME','≈ 6 min')]),note(T,'The new device has <b>38 GB</b> free: enough.','ok','check'),ptxt('Private keys are only sent if you turn them on, and the other device must confirm.',T),g=12,w=230),tb('Start sending',T))
def t_progress(T,recv=False):
    its=pitem(T,'Home folder',62,'2.0 of 3.2 GB','active')+pitem(T,'Shell and dotfiles',100,'42 MB','done')+pitem(T,'Installed system',0,'waiting','wait')+pitem(T,'Desktop add-on, settings',0,'waiting','wait')
    big=f'<div style="padding:16px;border-radius:18px;background:{T["surf"]};border:1px solid {T["line"]}"><div style="display:flex;justify-content:space-between;align-items:baseline"><span style="font-size:30px;font-weight:700">41%</span><span class="m" style="font-size:12px;color:{T["muted"]}">38 MB/s</span></div><div style="margin:8px 0">{bar(41,T,10)}</div><div class="m" style="display:flex;justify-content:space-between;font-size:11.5px;color:{T["muted"]}"><span>1.7 of 4.0 GB</span><span>about 3 min left</span></div></div>'
    return tpage(T,'Receiving your setup' if recv else 'Sending your setup',tcol(big,note(T,'Files are checked as they arrive and put in place only at the end.' if recv else 'A notification keeps the transfer running if you switch apps. Keep the screen on if you can.','mute','shield' if recv else 'wifi'),g=12,w=250)+tcol(f'<div style="padding:2px 14px;border-radius:16px;background:{T["surf"]};border:1px solid {T["line"]}">{its}</div>'),tb('Cancel transfer',T,'ghost')+tb('Pause',T,'secondary'))
def t_enter(T):
    return tpage(T,'Receive a setup',tcol(f'<div style="flex:1;border-radius:18px;background:#05070A;border:1px solid {T["line"]};display:flex;align-items:center;justify-content:center;position:relative"><div style="width:130px;height:130px;border-radius:14px;border:3px solid {T["acc"]}"></div><div style="position:absolute;bottom:10px;font-size:11.5px;color:#98A4B3">Point the camera at the QR code</div></div>',w=240)+tcol(ptxt('Open Move to another device on the old device, choose Send my setup, then scan its code, or type the 6 digits:',T),codebox(T,'482 91_',26),f'<div>{stage("Same Wi-Fi network","done","Home-5G",T)}{stage("Found Brave Ark","active","192.168.1.24",T)}{stage("Compare words","wait","",T)}</div>',g=12),tb('Find the other device',T))
def t_done(T,recv=True):
    its=[('Home folder','3.2 GB'),('Shell and dotfiles','42 MB'),('Installed system','790 MB'),('Desktop add-on, settings','1 MB')]
    lst=''.join(f'<div style="display:flex;justify-content:space-between;padding:8px 0;{"border-top:1px solid "+T["line"] if i else ""};font-size:14px"><span style="display:flex;gap:10px;align-items:center">{ico(I["check"],15,T["acc"],2.6)}{n}</span><span class="m" style="color:{T["muted"]};font-size:12.5px">{s}</span></div>' for i,(n,s) in enumerate(its))
    return tpage(T,'Your setup arrived',tcol(f'<div style="display:flex;gap:14px;align-items:center">{hexs(okcore(T),T["acc"],"",64)}<div><div style="font-size:19px;font-weight:700">Transfer complete</div><div style="font-size:13px;color:{T["muted"]}">4.0 GB in 5 min 41 s · checksum verified</div></div></div>',f'<div style="padding:2px 14px;border-radius:16px;background:{T["surf"]};border:1px solid {T["line"]}">{lst}</div>',g=14)+tcol(note(T,'Your previous data here is kept as <b>home.before-restore</b> until you delete it in Storage.','warn','folder'),ptxt('Next: open the terminal, or set up the desktop add-on from Home.',T),g=12,w=230),tb('Delete the previous data',T,'ghost')+tb('Open terminal',T))
def t_err(T,icon,title,txt,acts,extra=''):
    return tf(f'<div style="flex:1;display:flex;align-items:center;justify-content:center;padding:24px"><div style="width:470px;display:flex;flex-direction:column;align-items:center;gap:12px;text-align:center">{icon}<h2 style="margin:0;font-size:22px">{title}</h2><p style="margin:0;font-size:14px;line-height:1.55;color:{T["muted"]}">{txt}</p>{extra}<div style="display:flex;gap:10px;margin-top:4px">{acts}</div></div></div>',640,440,T)
sm=lambda i: i.replace('width="96" height="96"','width="64" height="64"')
def t_interrupted(T): return t_err(T,sm(hexs(f'<rect x="38" y="35" width="6" height="22" rx="2" fill="{T["amber"]}"/><rect x="52" y="35" width="6" height="22" rx="2" fill="{T["amber"]}"/>',T['line'])),'Connection lost','The Wi-Fi dropped at 41%. When the devices see each other again the transfer continues where it stopped; nothing is sent twice.',tb('Cancel transfer',T,'ghost')+tb('Reconnect now',T),f'<div class="m" style="font-size:12px;color:{T["amber"]}">Retrying… attempt 3</div>')
def t_space(T): return t_err(T,sm(hexs(f'<path d="M36 52V42L48 34 60 42V52Z M44 52V46H52V52" fill="none" stroke="{T["red"]}" stroke-width="4" stroke-linejoin="round"/>',T['red'])),'Not enough space on this device','Needs 2.1 GB more. Free some space, or send less: reinstall the package list instead of the system (saves 790 MB), or skip folders.',tb('Storage settings',T,'secondary')+tb('Choose again',T),f'<div style="align-self:stretch">{stat(T,[("NEEDED","4.0 GB"),("FREE HERE","1.9 GB")])}</div>')
def t_version(T): return t_err(T,sm(hexs(corehex(T),T['amber'])),'Update the app on the new device first','This device runs AndroKern 0.1.0; the data on the old one is from 0.2.0. Nothing was sent.',tb('Send only files',T,'secondary')+tb('Check for updates',T))
def t_router(T): return t_err(T,sm(hexs(f'<path d="M34 50C40 42 56 42 62 50M40 56C44 51 52 51 56 56M48 62H48.5" fill="none" stroke="{T["amber"]}" stroke-width="4" stroke-linecap="round"/><path d="M32 34L64 66" stroke="{T["red"]}" stroke-width="4" stroke-linecap="round"/>',T['line'])),'Your router blocks this','Same Wi-Fi, but the router does not let the devices talk (guest network or client isolation). A direct link works without the router.',tb('Hotspot',T,'secondary')+tb('Use Wi-Fi Direct',T))
def tbd(name,title,sub,frames,T=D):
    grid4(name,title,sub,frames,T); print(name)
tbd('TabletMigrateSend.dc.html','Tablet: move to another device, sending','Choose a role, pair with a QR code, check the three words, choose what to send.',[('01 · SETTINGS › MOVE TO ANOTHER DEVICE',t_role(D)),('02 · PAIR (OLD DEVICE)',t_pair(D)),('03 · CHECK THE WORDS',t_confirm(D,True)),('04 · CHOOSE WHAT TO SEND',t_choose(D))])
tbd('TabletMigrateReceive.dc.html','Tablet: move to another device, receiving','The new device: find the other device, check the words, receive, done.',[('01 · SCAN OR TYPE THE CODE',t_enter(D)),('02 · CHECK THE WORDS',t_confirm(D,False)),('03 · RECEIVING',t_progress(D,True)),('04 · DONE',t_done(D))])
tbd('TabletMigrateStates.dc.html','Tablet: move to another device, problems','Connection lost and resumed, not enough space, version mismatch, and a router that blocks the devices.',[('01 · CONNECTION LOST, WILL RESUME',t_interrupted(D)),('02 · NOT ENOUGH SPACE',t_space(D)),('03 · UPDATE THE NEW DEVICE FIRST',t_version(D)),('04 · ROUTER BLOCKS THE DEVICES',t_router(D))])
tbd('TabletMigrateLight.dc.html','Tablet: move to another device, light theme','Role, pairing, choose what to send and progress on the light palette.',[('01 · CHOOSE A ROLE',t_role(Lt)),('02 · PAIR (OLD DEVICE)',t_pair(Lt)),('03 · CHOOSE WHAT TO SEND',t_choose(Lt)),('04 · SENDING',t_progress(Lt))],Lt)
