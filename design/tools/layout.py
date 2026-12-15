import re,json
def size(n):
    s=open('project/'+n+'.dc.html').read(); m=re.search(r'"width":(\d+),"height":(\d+)',s); return int(m.group(1)),int(m.group(2))
old=json.load(open('project/canvas.json'))
titles={k[:-8]:v['title'] for k,v in old['boards'].items()}
titles.update({'TabletWelcome':'Tablet: welcome and permissions','TabletSessions':'Tablet: sessions','TabletSessionStates':'Tablet: notifications, stopped and help','TabletDialogs':'Tablet: confirmations','TabletTerminalUI':'Tablet: terminal interaction','TabletDesktopUI':'Tablet: desktop interaction','TabletUpdateStates':'Tablet: update failures and recovery','TabletAbout':'Tablet: about, licences, reports, systems','TabletBackupFlow':'Tablet: backup and restore flow','TabletWindowing':'Tablet: split-screen and desktop mode','TabletSettingsLight':'Tablet: settings, light','PhoneGestures':'Phone: gestures and window chrome','PhoneLightMore':'Phone: new screens in the light theme','PhoneErrors2':'Phone: error variants of the new flows','PhoneLandscape2':'Phone: landscape, more screens'})
G=[('Brand',['Main','Loader']),('Splash',['Splash','SplashTablet']),
('Phone: first run and daily use',['Phone','PhoneHome','PhoneInstall','PhoneSessions','PhoneHelp']),
('Phone: terminal and desktop',['PhoneTerminalUI','PhoneDesktopUI','PhoneGestures','ResponsiveLayouts','PhoneLandscape','PhoneLandscape2']),
('Phone: data, updates and system',['PhoneSettings','PhoneBackupFlow','PhoneDialogs','PhoneUpdate','PhoneIntegrations','PhoneAbout']),
('Phone: states and light theme',['PhoneStates','PhoneErrors2','PhoneLight','PhoneLightMore']),
('Tablet: first run, home and sessions',['TabletWelcome','TabletSetup','TabletInstall','TabletHome','TabletSessions','TabletSessionStates']),
('Tablet: terminal and desktop',['TabletTerminal','TabletTerminalUI','TabletDesktop','TabletDesktopTiled','TabletDesktopKeyboard','TabletOverview','TabletDesktopUI','TabletWindowing','TabletP10k']),
('Tablet: data, updates and system',['TabletSettings','TabletBackups','TabletBackupFlow','TabletDialogs','TabletUpdate','TabletUpdateStates','TabletIntegrations','TabletAbout']),
('Tablet: states, light theme and portrait',['TabletStates','TabletHomeLight','TabletTerminalLight','TabletSettingsLight','TabletPortraitHome','TabletPortraitDesktop'])]
boards={};order=[];notes={};y=0;WIDTH=5600
for i,(g,names) in enumerate(G):
    if i>0: y+=260
    notes[f't{i+1}']={"kind":"title1","maxW":WIDTH,"text":g,"w":240,"x":0,"y":(-300 if i==0 else y-260)}
    x=0;rh=0
    for n in names:
        w,h=size(n)
        if x>0 and x+w>WIDTH: y+=rh+100; x=0; rh=0
        boards[n+'.dc.html']={"h":h,"title":titles[n],"w":w,"x":x,"y":y}; order.append(n+'.dc.html'); x+=w+80; rh=max(rh,h)
    y+=rh+100
bs=list(boards.items())
for i,(a,A) in enumerate(bs):
    for b,B in bs[i+1:]:
        if A['x']<B['x']+B['w'] and B['x']<A['x']+A['w'] and A['y']<B['y']+B['h'] and B['y']<A['y']+A['h']: print('OVERLAP',a,b)
c={"v":3,"attachments":{},"boards":boards,"createdOnFiles":old["createdOnFiles"],"designSystems":[],"launch":{"view":"canvas"},"notes":notes,"order":order,"pages":[],"title":old["title"]}
json.dump(c,open('project/canvas.json','w'),indent=2,sort_keys=True)
print(len(boards),'boards')
