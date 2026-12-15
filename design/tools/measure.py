import re,subprocess,json,sys,os,glob
JS='''<script>
window.addEventListener('load',()=>{setTimeout(()=>{
const root=document.querySelector('#xdc > div[style*="width"]');
const rb=root.getBoundingClientRect();const out=[];
const all=root.querySelectorAll('*');
for(const e of all){const r=e.getBoundingClientRect();if(r.width===0||r.height===0)continue;
 if(e.closest('svg')&&e.tagName!=='svg')continue;
 const cs=getComputedStyle(e);if(cs.position==='absolute'&&false)continue;
 if(r.bottom>rb.bottom+1||r.right>rb.right+1){out.push(['spill',e.tagName,(e.textContent||'').trim().slice(0,40),Math.round(r.bottom-rb.bottom),Math.round(r.right-rb.right)]);}
 if((cs.overflow==='hidden'||cs.overflowY==='hidden')&&e.scrollHeight>e.clientHeight+2&&e.clientHeight>0){out.push(['clip',e.tagName,(e.textContent||'').trim().slice(0,40),e.scrollHeight-e.clientHeight]);}
}
const pre=document.createElement('pre');pre.id='RES';pre.textContent=JSON.stringify({root:[Math.round(rb.width),Math.round(rb.height)],scroll:[root.scrollWidth,root.scrollHeight],issues:out.slice(0,25)});document.body.appendChild(pre);
},700)});
</script>'''
def plain(src):
    s=re.sub(r'<script src="\./support\.js"></script>','',src)
    s=s.replace('<x-dc>','<div id="xdc" style="display:contents">').replace('</x-dc>','</div>').replace('<helmet>','').replace('</helmet>','')
    s=re.sub(r'<script type="text/x-dc".*?</script>','',s,flags=re.S)
    return s.replace('</body>',JS+'</body>')
def run(name,shot=False):
    src=open(f'project/{name}').read()
    p=f'render/{name}.html'; open(p,'w').write(plain(src))
    m=re.search(r'"width":(\d+),"height":(\d+)',src); w,h=int(m.group(1)),int(m.group(2))
    base=['google-chrome','--headless=new','--no-sandbox','--disable-gpu','--hide-scrollbars',f'--window-size={w},{h}','--virtual-time-budget=4000']
    d=subprocess.run(base+['--dump-dom','file://'+os.path.abspath(p)],capture_output=True,text=True,timeout=60).stdout
    m2=re.search(r'<pre id="RES">(.*?)</pre>',d,re.S)
    res=json.loads(m2.group(1).replace('&quot;','"').replace('&amp;','&').replace('&lt;','<').replace('&gt;','>')) if m2 else None
    if shot: subprocess.run(base+[f'--screenshot={os.path.abspath("render/"+name+".png")}','file://'+os.path.abspath(p)],capture_output=True,timeout=60)
    return (w,h),res
if __name__=='__main__':
    shot='--shot' in sys.argv
    names=[a for a in sys.argv[1:] if not a.startswith('--')] or sorted(os.path.basename(f) for f in glob.glob('project/*.dc.html'))
    for n in names:
        (w,h),res=run(n,shot)
        if not res: print(n,'NO RESULT'); continue
        iss=res['issues']
        print(f"{n}: frame {w}x{h} content {res['scroll'][0]}x{res['scroll'][1]} issues={len(iss)}")
        for i in iss[:6]: print('   ',i)
