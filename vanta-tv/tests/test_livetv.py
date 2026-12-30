import sys, os, re, json, base64, gzip, threading, time, tempfile, shutil, http.server, urllib.parse
sys.path.insert(0, os.path.join(os.path.dirname(__file__), 'stubs'))
ROOT=os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
sys.path.insert(0, os.path.join(ROOT, 'livetv/resources/lib'))
import xbmc, xbmcgui, core, ui, websetup, layout as L, urllib.request
ui.GROUP_DELAY=0
class Showing:
    """The channel list (300) or poster grid (310) copy that is on screen: the window swaps between two copies."""
    def __init__(self, win, base):
        object.__setattr__(self, 'win', win); object.__setattr__(self, 'base', base)
    def _c(self):
        return self.win.getControl(self.base + (1 if self.win.buf else 0))
    def __getattr__(self, k): return getattr(self._c(), k)
    def __setattr__(self, k, v): setattr(self._c(), k, v)
xbmcgui.VALID_IDS=set(int(i) for i in re.findall(r'id="(\d+)"', open(ROOT+'/livetv/resources/skins/Default/1080i/script-livetv-main.xml').read()))

NOW=int(time.time()); SLOT=NOW//1800*1800
b64=lambda s: base64.b64encode(s.encode()).decode()
CATS=[{"category_id":"1","category_name":"News"},{"category_id":"2","category_name":"Sports"}]
STREAMS=[{"num":i,"name":("News %d"%i if i%2 else "Sport Arena %d"%i),"stream_id":100+i,"stream_icon":"http://x/l%d.png"%i,"category_id":"1" if i%2 else "2"} for i in range(1,41)]
STREAMS.append({"name":"Orphan","stream_id":999,"stream_icon":None,"category_id":None})
def epg(sid):
    if sid==103: return []
    rows=[{"title":b64("Old show"),"description":b64("x"),"start_timestamp":str(SLOT-7200),"stop_timestamp":str(SLOT-600)}]
    t=SLOT-600
    for n,mins in enumerate((45,30,90,60,120,60)):
        rows.append({"title":b64("Show %d on %d é"%(n,sid)),"description":b64("About show %d"%n),"start_timestamp":str(t),"stop_timestamp":t+mins*60}); t+=mins*60
    return rows
VODC=[{"category_id":"7","category_name":"Action"}]
VODS=[{"name":"Big Movie","stream_id":5001,"stream_icon":"http://x/p.jpg","category_id":"7","container_extension":"mkv","rating":"7.5"},{"name":"Small Film","stream_id":5002,"category_id":"7","container_extension":None}]
SERC=[{"category_id":"9","category_name":"Drama"}]
SERS=[{"name":"The Show","series_id":77,"cover":"http://x/c.jpg","category_id":"9","plot":"A plot.","rating":"8"}]
SERINFO={"episodes":{"2":[{"id":"902","episode_num":1,"title":"Two-One","container_extension":"mp4","season":2}],"1":[{"id":"812","episode_num":"2","title":"One-Two","container_extension":"mkv"},{"id":"811","episode_num":1,"title":"One-One","container_extension":"mkv"}]}}
def x(ts): return time.strftime('%Y%m%d%H%M%S +0000', time.gmtime(ts))
M3U='''#EXTM3U url-tvg="BASE/guide.xml.gz"
#EXTINF:-1 tvg-id="alpha.tv" tvg-name="Alpha" tvg-logo="http://x/a.png" group-title="Kids",Alpha, the First
http://host/a.ts
#EXTINF:-1 group-title="Kids",Beta
http://host/b.ts

#EXTINF:0,Gamma
#EXTGRP:Docs
http://host/c.m3u8
http://host/bare.ts
'''
XMLTV='<?xml version="1.0"?><tv><channel id="alpha.tv"><display-name>Alpha HD</display-name></channel><channel id="b1"><display-name>Beta</display-name></channel>'+''.join('<programme start="%s" stop="%s" channel="%s"><title>%s</title><desc>D</desc></programme>'%(x(s),x(e),c,t) for c,s,e,t in (("alpha.tv",SLOT-3600,NOW+1500,"A-now"),("alpha.tv",NOW+1500,NOW+5400,"A-next"),("b1",SLOT,SLOT+3600,"B-now"),("zzz",SLOT,SLOT+60,"ignored"),("alpha.tv",SLOT+90*86400,SLOT+90*86400+60,"far")))+'</tv>'
class H(http.server.BaseHTTPRequestHandler):
    def log_message(self,*a): pass
    def do_GET(self):
        u=urllib.parse.urlsplit(self.path); q=urllib.parse.parse_qs(u.query)
        body=b''; code=200
        if u.path=='/player_api.php':
            ok=q.get('username')==['bob'] and q.get('password')==['p@ss w']
            act=q.get('action',[None])[0]
            if not ok: d={"user_info":{"auth":0}}
            elif act is None: d={"user_info":{"auth":1,"status":"Active"},"server_info":{}}
            elif act=='get_live_categories': d=CATS
            elif act=='get_live_streams': d=STREAMS
            elif act=='get_short_epg': d={"epg_listings":[] if q['stream_id']==['109'] else epg(int(q['stream_id'][0]))}
            elif act=='get_simple_data_table': d={"epg_listings":epg(int(q['stream_id'][0]))}
            elif act=='get_vod_categories': d=VODC
            elif act=='get_vod_streams': d=VODS
            elif act=='get_vod_info': d={"info":{"plot":"Explosions.","genre":"Action","duration":"01:50:00","releasedate":"2020"}}
            elif act=='get_series_categories': d=SERC
            elif act=='get_series': d=SERS
            elif act=='get_series_info': d=SERINFO
            else: d={}
            body=json.dumps(d).encode()
        elif u.path=='/list.m3u': body=M3U.replace('BASE',BASE).encode()
        elif u.path=='/guide.xml.gz': body=gzip.compress(XMLTV.encode())
        elif u.path=='/html': body=b'<html>not json</html>'
        else: code=404
        self.send_response(code); self.end_headers(); self.wfile.write(body)
srv=http.server.ThreadingHTTPServer(('127.0.0.1',0),H); port=srv.server_address[1]
threading.Thread(target=srv.serve_forever,daemon=True).start()
BASE='http://127.0.0.1:%d'%port
A=xbmcgui.Action
def wait(cond, t=4.0):
    end=time.time()+t
    while time.time()<end:
        if cond(): return True
        time.sleep(0.03)
    return False

# ---------------- core
g,c,gu=core.parse_m3u(M3U)
assert [i['name'] for i in g]==['Kids','Docs','Other'] and gu=='BASE/guide.xml.gz'
assert [i['n'] for i in c]==['Alpha, the First','Beta','Gamma','bare.ts'] and c[0]['e']=='alpha.tv'
assert core.xmltv_time('20261129133000 +0100')==core.xmltv_time('20261129123000 +0000')==core.xmltv_time('20261129123000')
assert core.normalize_server('host.tv:8080/')=='http://host.tv:8080' and core.normalize_server('https://h/get.php?username=a&password=b')=='https://h'
assert core.split_xtream_link('http://h:80/get.php?username=a&password=b&type=m3u')==('http://h:80','a','b') and core.split_xtream_link('http://h:80') is None
d=tempfile.mkdtemp(); st=core.Store(d)
for bad,msg in ((dict(type='xtream',server=BASE,username='bob',password='nope'),'Login failed'),(dict(type='xtream',server=BASE+'/html',username='a',password='b'),'server'),(dict(type='m3u',url='ftp://x'),'http'),(dict(type='xtream',server='http://127.0.0.1:9',username='a',password='b'),'reach')):
    bad['id']='t'
    try: st.fetch(bad); raise SystemExit('should fail %r'%bad)
    except core.LiveTVError as e: assert msg in str(e),(msg,str(e))

# ---------------- first run: add an Xtream playlist
xbmcgui.SCRIPT[:]=[('select',0),('input',BASE),('input','bob'),('input','p@ss w'),('input','Home TV')]
w=ui.LiveTV('x.xml','/p','Default','1080i'); w._boot(); w.setup(st); w.onInit()
assert not xbmcgui.SCRIPT and [p['name'] for p in st.playlists]==['Home TV']
assert w.props['xtream']=='1' and w.props['section']=='live' and w.props['mode']=='list'
gl,cl,gr=w.getControl(100),Showing(w, 300),Showing(w, 310)
labels=lambda: [i.label for i in gl.items]
assert labels()==['Home TV','Search','Favourites','Recently watched','All channels','News','Sports','Other','Add playlist'], labels()
assert [i.props['kind'] for i in gl.items]==['pl']+['grp']*7+['add'] and gl.items[0].props['open']=='1' and gl.items[0].label2=='Xtream'
assert gl.pos==5 and len(cl.items)==20 and cl.items[0].label=='News 1' and gl.items[4].label2=='41' and gl.items[2].label2==''
assert w.getFocusId()==100
w.onClick(100); assert w.getFocusId() in (300,301)
cl.pos=2; w.onAction(A(4)); assert w.props['ch.name']=='News 5' and w.props['hint'].startswith('OK to preview')
assert wait(lambda: 'Show 0 on 105' in w.props.get('info.t1','')), w.props
assert w.props['info.h1'].startswith('NOW') and w.props['info.t2'].startswith('Show 1') and w.props['info.h2'].startswith('NEXT')
bar=w.getControl(L.C_PANE_BAR); assert bar.visible and 4<=bar.w<=L.PANE_BAR_W
# "now on" text fills in for the rows around the selection
assert wait(lambda: all(cl.items[i].props.get('now') for i in (2,3,5,6,8)), 8), [i.props.get('now') for i in cl.items[:12]]
assert 'Show 0 on 107' in cl.items[3].props['now'] and cl.items[1].props['now']==''      # 103 has no guide at all
cl.pos=1; w.onAction(A(3)); assert wait(lambda: w.props.get('info.t1')=='No programme information') and not bar.visible
cl.pos=4; w.onAction(A(4)); assert wait(lambda: 'Show 0 on 109' in w.props.get('info.t1','')), w.props   # found through the fallback lookup

# ---------------- preview first, then full screen
cl.pos=2; w.onAction(A(3)); w.onClick(w.items_id())
url,li,windowed=xbmc.PLAYED[-1]
assert url==BASE+'/live/bob/p%40ss%20w/105.ts' and windowed is True
assert w.props['mode']=='list' and w.getFocusId() in (300,301) and w.props['playing.name']=='News 5'      # still browsing, picture in the pane
w._sync(); assert w.props['hint'].startswith('OK for full screen')
assert st.state['recent'][st.active()['id']]==['x105']
cl.pos=3; w.onAction(A(4)); assert w.props['ch.name']=='News 7' and w.props['hint'].startswith('OK to preview') and w.props['playing.name']=='News 5'
n=len(xbmc.PLAYED); cl.pos=2; w.onAction(A(3)); w.onClick(w.items_id())
assert len(xbmc.PLAYED)==n and w.props['mode']=='full' and w.getFocusId()==900                  # second OK: full screen, no restart
assert w.props['banner']=='1' and w.props['banner.name']=='News 5' and w.props['banner.num']=='3'
w.onAction(A(92)); assert w.props['mode']=='full' and w.props['banner']=='' and w.getFocusId()==900      # Back clears the bar, picture stays
w.show_banner()
assert 'Show 0 on 105' in w.props['banner.now'] and w.props['banner.next'].startswith('Next') and 'Show 1' in w.props['banner.next']
ob=w.getControl(L.C_OSD_BAR); assert ob.visible and 4<=ob.w<=L.OSD_BAR_W
# zapping
w.onAction(A(4)); assert xbmc.PLAYED[-1][0].endswith('/107.ts') and w.props['banner.name']=='News 7' and cl.pos==3
w.onAction(A(3)); w.onAction(A(3)); assert xbmc.PLAYED[-1][0].endswith('/103.ts') and cl.pos==1
assert w.props['banner.now']=='' or w.props['banner.now']=='No programme information'
for _ in range(2): w.onAction(A(3))
assert xbmc.PLAYED[-1][0].endswith('/139.ts')                                                   # wraps round
# OK while watching: the bar with options takes focus
w.banner_until=time.time()-1; assert wait(lambda: w.props['banner']=='')
w.onClick(900); assert w.props['banner']=='1' and w.osd and w.getFocusId()==801 and w.props['osd.fav']=='Favourite'
w.setFocusId(803); w.onAction(A(2)); w.onClick(803)
assert st.is_favourite(st.active()['id'],'x139') and w.props['osd.fav']=='Unfavourite' and cl.items[19].props['fav']=='1' and w.props['mode']=='full'
n=len(xbmc.PLAYED); w.onAction(A(4)); assert len(xbmc.PLAYED)==n+1 and not w.osd and w.getFocusId()==900     # Up/Down still zap from the bar
w.onAction(A(3)); assert xbmc.PLAYED[-1][0].endswith('/139.ts')
w.onClick(900); w.onAction(A(92)); assert w.props['banner']=='' and w.getFocusId()==900 and w.props['mode']=='full'   # Back hides the bar only
w.onClick(900); xbmcgui.SCRIPT[:]=[('context',0)]; w.onClick(804); assert xbmc.BUILTINS[-1]=='ActivateWindow(osdaudiosettings)'
w.onClick(900); w.onClick(801); assert w.props['mode']=='list' and w.getFocusId() in (300,301) and w.props['banner']==''      # Channels
cl.pos=19; w.onAction(A(4)); w.onClick(w.items_id()); assert w.props['mode']=='full'
w.onClick(900); w.onClick(802); assert w.props['mode']=='guide'                                                       # Guide
w.onAction(A(92)); assert w.props['mode']=='full'
stops=xbmc.STATE['stops']; w.onClick(900); w.onClick(805); assert w.props['mode']=='list' and w.playing is None and xbmc.STATE['stops']==stops+1
# "first OK = full screen" setting
st.set_setting('preview', False); cl.pos=0; w.onAction(A(3)); w.onClick(w.items_id()); assert w.props['mode']=='full'
st.set_setting('preview', True)
# stream dies -> back to the list with a message
assert wait(lambda: w.playing and w.playing['started'])
xbmc.STATE['playing']=False
assert wait(lambda: w.props['mode']=='list' and w.playing is None, 6), (w.props['mode'], w.playing)
assert any(s[0]=='note' and 'stopped' in s[1] for s in xbmcgui.SHOWN)
orig=xbmc.Player.play
def deadplay(self,*a,**k): xbmc.PLAYED.append((a[0],a[1],True)); xbmc.STATE['playing']=False
xbmc.Player.play=deadplay; cl.pos=0; w.onAction(A(3)); w.onClick(w.items_id()); assert w.props['mode']=='list' and w.playing
w.playing['since']-=30; assert wait(lambda: w.playing is None, 4)
assert any(s[0]=='note' and 'did not start' in s[1] for s in xbmcgui.SHOWN); xbmc.Player.play=orig

# ---------------- guide grid
w.setFocusId(100); gl.pos=5; w.onAction(A(3)); cl.pos=0; w.setFocusId(w.items_id()); w.onAction(A(3))
w.onClick(L.C_GUIDE); assert w.props['mode']=='guide' and w.getFocusId()==900
assert w.getControl(L.time_id(0)).label==time.strftime('%H:%M',time.localtime(SLOT)) and w.getControl(L.row_name_id(0)).label=='1   News 1'
assert wait(lambda: all(w.listings(ch) is not None for ch in w.g_rows[:L.ROWS]) and not w.g_dirty, 8)
def cells(r): return [(w.getControl(L.cell_id(r,c)).xy[0], w.getControl(L.cell_bg_id(r,c)).w, w.getControl(L.cell_label_id(r,c)).label) for c in range(L.CELLS) if w.getControl(L.cell_id(r,c)).visible]
row0=cells(0); assert [t for _,_,t in row0][:3]==['Show 0 on 101 é','Show 1 on 101 é','Show 2 on 101 é'], row0
assert row0[0][0]==L.GRID_X and row0[0][1]==int(35*60*290/1800)-6, row0
assert row0[1][0]==L.GRID_X+int(35*60*290/1800) and all(x+wd<=L.GRID_X+L.GRID_W for x,wd,_ in row0), row0
assert [t for _,_,t in cells(1)]==['No information']
assert w.props['g.channel']=='News 1' and w.props['g.title']=='Show 0 on 101 é' and w.getControl(L.C_NOWLINE).visible
ring=w.getControl(L.C_CURSOR); assert ring.xy==(row0[0][0], L.GRID_Y) and ring.w==row0[0][1]
w.onAction(A(2)); assert w.props['g.title']=='Show 1 on 101 é' and ring.xy[0]==row0[1][0]
w.onAction(A(2)); w.onAction(A(2)); assert w.props['g.title']=='Show 3 on 101 é' and w.g_t0>SLOT and not w.getControl(L.C_NOWLINE).visible
for _ in range(5): w.onAction(A(1))
assert w.props['g.title']=='Show 0 on 101 é' and w.g_t0==SLOT
for _ in range(8): w.onAction(A(4))
assert w.g_row==8 and w.g_top==3 and w.getControl(L.row_name_id(5)).label=='9   News 17' and ring.xy[1]==L.GRID_Y+5*L.ROW_H
w.onAction(A(6)); w.onAction(A(6)); w.onAction(A(6)); assert w.g_row==19 and w.g_top==14
w.onAction(A(5)); assert w.g_row==13
w.onClick(900); assert w.props['mode']=='full' and xbmc.PLAYED[-1][0].endswith('/127.ts') and cl.pos==13
w.onAction(A(2)); assert w.props['mode']=='guide' and w.g_row==13
w.onAction(A(92)); assert w.props['mode']=='full'
w.onAction(A(92)); assert w.props['mode']=='list'

# ---------------- movies and series
stops=xbmc.STATE['stops']; w.onClick(L.C_MOVIES)
assert w.props['section']=='vod' and labels()==['Home TV','Search','Favourites','Recently watched','All movies','Action','Add playlist'] and [i.label for i in gr.items]==['Big Movie','Small Film']
assert xbmc.STATE['stops']==stops+1 and w.playing is None                       # live preview stops when leaving Live TV
assert gr.items[0].props.get('now','')=='' and gr.items[0].props['rating']=='7.5' and cl.items==[]
w.onClick(100); assert w.getFocusId() in (310,311); w.onAction(A(4)); assert wait(lambda: w.props.get('info.d1')=='Explosions.') and w.props['info.h1']=='Rating 7.5' and '2020' in w.props['info.t1'] and w.props['hint'].startswith('OK to play')
w.onClick(w.items_id()); url,li,windowed=xbmc.PLAYED[-1]; assert url==BASE+'/movie/bob/p%40ss%20w/5001.mkv' and windowed is False and w.props['mode']=='list'
gr.pos=1; w.onAction(A(4)); w.onClick(w.items_id()); assert xbmc.PLAYED[-1][0].endswith('/5002.mp4')
w.onClick(L.C_GUIDE); assert w.props['mode']=='list'
w.onClick(L.C_SERIES); assert w.props['section']=='series' and [i.label for i in gr.items]==['The Show']
w.onClick(100); w.onAction(A(4)); assert w.props['info.d1']=='A plot.'
xbmcgui.SCRIPT[:]=[('select',0),('select',-1),('select',1),('select',0)]; w.onClick(w.items_id()); assert not xbmcgui.SCRIPT
sel=[s for s in xbmcgui.SHOWN if s[0]=='select'][-4:]
assert sel[0][2]==['Season 1   (2 episodes)','Season 2   (1 episodes)'] and sel[1][2]==['1. One-One','2. One-Two']
assert xbmc.PLAYED[-1][0]==BASE+'/series/bob/p%40ss%20w/902.mp4' and xbmc.PLAYED[-1][2] is False
xbmcgui.SCRIPT[:]=[('context',0)]; w.onAction(A(117)); assert st.is_favourite(st.active()['id'],'r77')
w.onClick(L.C_LIVE); assert w.props['section']=='live' and gl.pos==2 and [i.label for i in cl.items]==['News 39'] and gr.items==[]
# ---------------- one search across everything
gl.pos=1; w.onAction(A(3)); assert 'search channels, programmes, movies and series' in w.props['empty']
xbmcgui.SCRIPT[:]=[('input','arena 1')]; w.onClick(100)
assert labels()==['Home TV','Search: arena 1','Channels','On now and next','Movies','Series','Close search','Add playlist'], labels()
assert [i.label2 for i in gl.items][2:6]==['5','0','0','0'] and gl.pos==2
assert [i.label for i in cl.items]==['Sport Arena 10','Sport Arena 12','Sport Arena 14','Sport Arena 16','Sport Arena 18'] and w.getFocusId() in (300,301)
assert w.props['group']=='Search: arena 1   /   Channels'
w.onClick(w.items_id()); assert xbmc.PLAYED[-1][0].endswith('/110.ts') and w.props['mode']=='list'          # results play like any channel
w.onAction(A(92)); assert w.getFocusId()==100 and not w.closed
w.setFocusId(w.items_id()); assert wait(lambda: len(w.epg_cache)>=5, 8), len(w.epg_cache); w.setFocusId(100)   # guide data arrives for the rows on screen
gl.pos=1; w.onAction(A(3)); xbmcgui.SCRIPT[:]=[('input','show')]; w.onClick(100)                   # edit the search
counts=[i.label2 for i in gl.items][2:6]; assert counts[0]=='0' and int(counts[1])>=5 and counts[2:]==['0','1'], counts
assert gl.pos==3 and w.props['section']=='live' and all('Show' in i.props['now'] for i in cl.items) and len(cl.items)==int(counts[1])
assert w.getFocusId() in (300,301)
gl.pos=5; w.setFocusId(100); w.onAction(A(4)); assert w.props['section']=='series' and [i.label for i in gr.items]==['The Show'] and cl.items==[]
w.onClick(100); assert w.getFocusId() in (310,311)
xbmcgui.SCRIPT[:]=[('select',1),('select',0)]; w.onClick(w.items_id()); assert xbmc.PLAYED[-1][0].endswith('/series/bob/p%40ss%20w/902.mp4')
gl.pos=4; w.setFocusId(100); w.onAction(A(3)); assert w.props['section']=='vod' and gr.items==[] and 'Nothing here matches' in w.props['empty']
xbmcgui.SCRIPT[:]=[('input','zzzz')]; w.onClick(L.C_SEARCH); assert [i.label2 for i in gl.items][2:6]==['0','0','0','0'] and w.getFocusId()==100
assert any(x[0]=='note' and 'Nothing matches' in x[1] for x in xbmcgui.SHOWN)
gl.pos=6; w.onAction(A(4)); assert 'back to your groups' in w.props['empty']
w.onClick(100); assert w.props['section']=='live' and labels()==['Home TV','Search','Favourites','Recently watched','All channels','News','Sports','Other','Add playlist'] and w.found is None

# ---------------- playlists in the side panel: add from the phone, open, close, switch
srvbox={}
real=websetup.SetupServer.start
def spy(self): srvbox['s']=self; return real(self)
websetup.SetupServer.start=spy
def phone():
    assert wait(lambda: 's' in srvbox and srvbox['s'].port, 5); s=srvbox['s']; u='http://127.0.0.1:%d'%s.port
    page=urllib.request.urlopen(u+'/').read().decode(); assert 'Send to TV' in page and 'Code shown on the TV' in page
    post=lambda f: urllib.request.urlopen(u+'/add', urllib.parse.urlencode(f).encode()).read().decode()
    assert 'does not match' in post({'code':'0000' if s.code!='0000' else '1111','kind':'m3u','url':BASE+'/list.m3u'})
    assert 'must start with http' in post({'code':s.code,'kind':'m3u','url':'list.m3u'})
    assert 'Fill in' in post({'code':s.code,'kind':'xtream','server':BASE})
    assert 'Look at your TV' in post({'code':s.code,'kind':'m3u','name':'Kids <b>','url':BASE+'/list.m3u'})
t=threading.Thread(target=phone); t.start()
xbmcgui.SCRIPT[:]=[('select',2)]; gl.pos=len(gl.items)-1; w.setFocusId(100); w.onAction(A(4)); assert 'add another playlist' in w.props['empty']
w.onClick(100); t.join(); assert not xbmcgui.SCRIPT
assert any('http://127.0.0.1:%d'%srvbox['s'].port in p[1] and srvbox['s'].code in p[1] for p in xbmcgui.PROGRESS) and srvbox['s'].httpd is None
assert st.active()['name']=='Kids <b>' and w.props['xtream']=='' and labels()==['Home TV','Kids <b>','Search','Favourites','Recently watched','All channels','Kids','Docs','Other','Add playlist'], labels()
assert gl.items[1].props['open']=='1' and gl.items[0].props['open']=='' and gl.items[1].label2=='M3U'
assert wait(lambda: not w.guide_loading and st.guide(st.active()) is not None, 6) and w.props['guide.status']==''
gd=st.guide(st.active()); assert sorted(len(v) for v in gd.values())==[1,2], gd
assert wait(lambda: 'A-now' in cl.items[0].props.get('now','') and 'B-now' in cl.items[1].props.get('now','')), [i.props for i in cl.items]
w.onClick(100); cl.pos=0; w.onAction(A(4)); assert wait(lambda: w.props.get('info.t1')=='A-now' and w.props.get('info.t2')=='A-next'), w.props
w.onClick(L.C_MOVIES); assert w.props['section']=='live'
cl.pos=1; w.onAction(A(4)); w.onClick(L.C_GUIDE); assert w.props['mode']=='guide' and [t for _,_,t in cells(0)][:2]==['A-now','A-next'] and [t for _,_,t in cells(1)][0]=='B-now'
w.onClick(900); assert xbmc.PLAYED[-1][0]=='http://host/b.ts' and xbmc.PLAYED[-1][2] is True and w.props['mode']=='full' and 'B-now' in w.props['banner.now']
w.onAction(A(92)); assert w.props['mode']=='full' and w.props['banner']==''
w.onAction(A(92)); assert w.props['mode']=='list'
# close the open playlist, then open the other one from its name
w.setFocusId(100); gl.pos=1; w.onAction(A(3)); assert 'close this playlist' in w.props['empty']
w.onClick(100); assert labels()==['Home TV','Kids <b>','Add playlist'] and gl.pos==1 and 'open this playlist' in w.props['empty'] and cl.items==[]
w.onClick(100); assert len(labels())==10 and gl.items[1].props['open']=='1'                      # reopen the same one
stops=xbmc.STATE['stops']; gl.pos=0; w.onAction(A(3)); w.onClick(100)
assert st.active()['name']=='Home TV' and xbmc.STATE['stops']==stops+1 and w.playing is None and w.props['xtream']=='1'
assert labels()==['Home TV','Search','Favourites','Recently watched','All channels','News','Sports','Other','Kids <b>','Add playlist'] and gl.items[0].props['open']=='1'
# hold OK on a playlist name: rename / guide link / remove
gl.pos=8; w.onAction(A(3)); xbmcgui.SCRIPT[:]=[('select',2),('input','Kids list')]; w.onAction(A(117)); assert st.playlists[1]['name']=='Kids list' and labels()[8]=='Kids list'
xbmcgui.SCRIPT[:]=[('select',4),('input',BASE+'/guide.xml.gz')]; w.onAction(A(117)); assert st.playlists[1]['guide'].endswith('guide.xml.gz')
pid2=st.playlists[1]['id']; assert any(n.startswith('guide_'+pid2) for n in os.listdir(d))
xbmcgui.SCRIPT[:]=[('select',3),('yesno',True)]; w.onAction(A(117))
assert len(st.playlists)==1 and not any(pid2 in n for n in os.listdir(d)) and labels()[-1]=='Add playlist' and len(labels())==9
# settings
xbmcgui.SCRIPT[:]=[('select',2),('select',3),('select',4),('select',2),('select',-1)]; w.onClick(L.C_PLAYLISTS); assert not xbmcgui.SCRIPT
assert st.setting('preview') is False and st.setting('ext')=='m3u8' and xbmc.SETTINGS['filecache.memorysize']==128
menu=[s for s in xbmcgui.SHOWN if s[0]=='select' and s[1]=='Live TV settings'][-1][2]
assert menu[2].endswith('full screen') and menu[3].endswith('HLS') and menu[4].endswith('Very large (128 MB)'), menu
gl.pos=5; w.onAction(A(3)); w.setFocusId(w.items_id()); cl.pos=0; w.onAction(A(3)); w.onClick(w.items_id()); assert xbmc.PLAYED[-1][0].endswith('/101.m3u8') and w.props['mode']=='full'
st.set_setting('preview', True); st.set_setting('ext','ts'); w.onAction(A(92)); w.onAction(A(92)); assert w.props['mode']=='list'
# ---------------- backup to the phone and restore from it
st.toggle_favourite(st.active()['id'],'x101'); got={}; old=srvbox['s']
def phone_backup():
    assert wait(lambda: srvbox['s'] is not old and srvbox['s'].port, 5); sv=srvbox['s']; u='http://127.0.0.1:%d'%sv.port
    assert 'Download backup' in urllib.request.urlopen(u+'/').read().decode()
    assert 'does not match' in urllib.request.urlopen(u+'/download?code=x').read().decode() and not sv.done
    r=urllib.request.urlopen(u+'/download?code='+sv.code); assert 'attachment' in r.headers['Content-Disposition']; got['text']=r.read().decode()
t=threading.Thread(target=phone_backup); t.start(); xbmcgui.SCRIPT[:]=[('select',6)]; w.onClick(L.C_PLAYLISTS); t.join()
saved=json.loads(got['text']); assert saved['kind']=='livetv-backup' and [p['name'] for p in saved['playlists']]==['Home TV'] and 'x101' in saved['state']['fav'][st.active()['id']]
assert any(x[0]=='note' and 'Backup downloaded' in x[1] for x in xbmcgui.SHOWN)
d9=tempfile.mkdtemp(); st9=core.Store(d9); w9=ui.LiveTV('x.xml','/p','Default','1080i'); w9._boot(); w9.setup(st9)
xbmcgui.SCRIPT[:]=[('select',-1)]; w9.onInit(); old=srvbox['s']                      # a fresh install: nothing set up
def phone_restore():
    assert wait(lambda: srvbox['s'] is not old and srvbox['s'].port, 5); sv=srvbox['s']; u='http://127.0.0.1:%d'%sv.port
    post=lambda f: urllib.request.urlopen(u+'/restore', urllib.parse.urlencode(f).encode()).read().decode()
    assert 'Send to TV' in urllib.request.urlopen(u+'/').read().decode()
    assert 'does not match' in post({'code':'zz','data':got['text']})
    assert 'does not look like a backup' in post({'code':sv.code,'data':'hello'})
    assert 'not a Live TV backup' in post({'code':sv.code,'data':'{"a":1}'})
    assert 'Look at your TV' in post({'code':sv.code,'data':got['text']})
t=threading.Thread(target=phone_restore); t.start(); xbmcgui.SCRIPT[:]=[('select',7)]; w9.onClick(L.C_PLAYLISTS); t.join()
assert [p['name'] for p in st9.playlists]==['Home TV'] and 'x101' in st9.favourites(st9.active()['id']) and st9.setting('preview') is True
assert [i.label for i in w9.getControl(100).items][:3]==['Home TV','Search','Favourites'] and len(Showing(w9, 300).items)>0 and w9.props['playlist']=='Home TV'
w9.shutdown(); shutil.rmtree(d9); st.toggle_favourite(st.active()['id'],'x101')
try: core.Store.check_backup({'kind':'livetv-backup','playlists':[{'id':'a','name':'n','type':'m3u','url':'ftp://x'}]}); raise SystemExit('bad backup accepted')
except core.LiveTVError: pass
# cancelled phone setup leaves everything as it was
xbmcgui.CANCEL['now']=True; xbmcgui.SCRIPT[:]=[('select',1)]; w.onClick(L.C_PLAYLISTS); xbmcgui.CANCEL['now']=False
assert len(st.playlists)==1 and srvbox['s'].httpd is None
# bad login when adding: saved, message shown, nothing breaks
xbmcgui.SCRIPT[:]=[('select',1)]; old=srvbox['s']
def bad():
    assert wait(lambda: srvbox['s'] is not old and srvbox['s'].port, 5); s=srvbox['s']
    urllib.request.urlopen('http://127.0.0.1:%d/add'%s.port, urllib.parse.urlencode({'code':s.code,'kind':'xtream','server':BASE+'/get.php?username=bob&password=wrong','name':'Broken'}).encode()).read()
t=threading.Thread(target=bad); t.start(); w.onClick(L.C_PLAYLISTS); t.join()
assert any(s[0]=='ok' and 'Login failed' in s[1] for s in xbmcgui.SHOWN)
assert st.active()['name']=='Broken' and 'not been loaded' in w.props['empty'] and w.getFocusId()==100
w.onClick(L.C_GUIDE); assert w.props['mode']=='list'
# window comes back after Kodi's own player: position kept
gl.pos=0; w.onAction(A(3)); w.onClick(100); assert st.active()['name']=='Home TV'
gl.pos=6; w.onAction(A(4)); cl.pos=7; w.setFocusId(w.items_id()); w.onAction(A(4))
w.onInit(); assert gl.pos==6 and cl.pos==7 and w.getFocusId() in (300,301) and w.props['mode']=='list'
# leaving: Back on channels -> side panel -> out, and playback is stopped
cl.pos=0; w.onClick(w.items_id()); w.onClick(w.items_id()); assert w.props['mode']=='full'; stops=xbmc.STATE['stops']
w.onAction(A(92)); w.onAction(A(92)); w.onAction(A(92)); assert w.getFocusId()==100 and not w.closed
w.onAction(A(92)); assert w.closed and not w.alive and xbmc.STATE['stops']==stops+1
# everything persists
st2=core.Store(d); assert [p['name'] for p in st2.playlists]==['Home TV','Broken']
assert set(st2.favourites(st2.playlists[0]['id']))=={'x139','r77'}
assert len(st2.channels(st2.playlists[0],'vod')['channels'])==2 and len(st2.channels(st2.playlists[0],'series')['channels'])==1
time.sleep(0.4)
errs=[m for l,m in xbmc.LOGS if 'failed' in m]; assert not errs, errs
# ---------------- moving through groups quickly loads only the group the selection stops on
ui.GROUP_DELAY=0.35; st2.set_active(st2.playlists[0]['id'])
w4=ui.LiveTV('x.xml','/p','Default','1080i'); w4._boot(); w4.setup(st2); w4.onInit(); g4,c4=w4.getControl(100),Showing(w4, 300)
labels4=lambda: [i.label for i in g4.items]; start=g4.pos; first=[i.label for i in c4.items]; fills=[]
real_fill=w4._fill_channels
def counted(): fills.append(g4.pos); real_fill()
w4._fill_channels=counted; w4.setFocusId(100)
for step in range(3): g4.pos=labels4().index('News')+step; w4._sync()        # News -> Sports -> Other within a moment
assert fills==[] and [i.label for i in c4.items]==first and w4.props['group']=='Other'   # old list stays, header follows
assert wait(lambda: fills==[labels4().index('Other')], 2), fills
assert [i.label for i in c4.items]==['Orphan'] and c4.items[0].props['two']=='1'
w4.shutdown(); ui.GROUP_DELAY=0
# ---------------- size: 40,000 channels, and a 60 MB guide file
big={"time":0,"groups":[{"id":str(i),"name":"G%d"%i} for i in range(200)],"channels":[{"k":"x%d"%i,"n":"Channel %d"%i,"l":"","g":str(i%200),"s":i,"e":"c%d"%i} for i in range(40000)],"guide":""}
st2._cache[(st2.playlists[0]['id'],'live')]=big; st2.set_active(st2.playlists[0]['id']); t=time.time()
w3=ui.LiveTV('x.xml','/p','Default','1080i'); w3._boot(); w3.setup(st2); w3.onInit()
w3.getControl(100).pos=4; w3.onAction(A(3)); dt=time.time()-t
assert len(Showing(w3, 300).items)==1500 and 'first 1500 of 40000' in w3.props['group']
w3.shutdown()
p=os.path.join(d,'big.xml'); t=time.time()
with open(p,'w') as f:
    f.write('<tv>'+''.join('<channel id="c%d"><display-name>Channel %d</display-name></channel>'%(i,i) for i in range(3000)))
    for i in range(3000):
        for h in range(-24,96):
            f.write('<programme start="%s" stop="%s" channel="c%d"><title>T%d</title><desc>%s</desc></programme>'%(x(SLOT+h*1800),x(SLOT+h*1800+1800),i,h,'d'*60))
    f.write('</tv>')
size=os.path.getsize(p)/1e6; t=time.time(); out=core.parse_xmltv(p, big['channels']); dx=time.time()-t
assert len(out)==3000 and 70<=len(out['x5'])<=80, (len(out), len(out.get('x5',[])))
shutil.rmtree(d)
# Changing group must never clear the list that is on screen (that empty frame was the blink on the Fire Stick)
w6=ui.LiveTV('x.xml','/p','Default','1080i'); w6._boot(); w6.setup(st2); w6.onInit()
cleared_visible=[]
real_reset=xbmcgui.Control.reset
def watched_reset(ctrl):
    showing=w6.getControl(w6.items_id())
    if ctrl is showing and showing.items: cleared_visible.append(w6.items_id())
    real_reset(ctrl)
xbmcgui.Control.reset=watched_reset
g6=w6.getControl(100); w6.setFocusId(100)
for pos in (4,5,4,6,5):
    before=[i.label for i in Showing(w6,300).items]; buf=w6.buf
    g6.pos=pos; w6.onAction(A(4)); w6._sync()
    assert w6.buf!=buf and w6.props['buf']==w6.buf, 'the filled copy was swapped in'
xbmcgui.Control.reset=real_reset
assert not cleared_visible, cleared_visible
w6.setFocusId(w6.items_id()); g6.pos=6; w6.onAction(A(4)); assert w6.getFocusId()==w6.items_id()   # focus follows the swap
print('ALL LIVE TV TESTS PASSED  (open 40k channels %.2fs; parse %.0f MB guide %.1fs)'%(dt,size,dx))
