INPUT_ALPHANUM=0; NOTIFICATION_INFO='info'
class InfoTag:
    def setTitle(self,t): self.title=t
class ListItem:
    def __init__(self, label='', label2='', path='', offscreen=False):
        self.label=label; self.label2=label2; self.path=path; self.props={}; self.art={}
    def setLabel2(self,v): self.label2=v
    def setArt(self,d): self.art.update(d)
    def setProperty(self,k,v): self.props[k]=v
    def getVideoInfoTag(self): return InfoTag()
class Control:
    """Stands in for list, label, image and group controls."""
    def __init__(self): self.items=[]; self.pos=-1; self.xy=None; self.w=None; self.visible=True; self.label=None; self.image=None
    def reset(self): self.items=[]; self.pos=-1
    def addItems(self, items):
        self.items.extend(items)
        if self.pos<0 and self.items: self.pos=0
    def selectItem(self,i): assert 0<=i<len(self.items),(i,len(self.items)); self.pos=i
    def getSelectedPosition(self): return self.pos
    def size(self): return len(self.items)
    def setPosition(self,x,y): assert isinstance(x,int) and isinstance(y,int),(x,y); self.xy=(x,y)
    def setWidth(self,w): assert isinstance(w,int) and w>0,w; self.w=w
    def setVisible(self,v): self.visible=bool(v)
    def setLabel(self,t): assert isinstance(t,str),t; self.label=t
    def setImage(self,t): assert isinstance(t,str),t; self.image=t
class Window:
    PROPS={}
    def __init__(self,*a): pass
    def getProperty(self,k): return Window.PROPS.get(k,'')
    def setProperty(self,k,v): Window.PROPS[k]=v
    def clearProperty(self,k): Window.PROPS.pop(k,None)
VALID_IDS=None
class WindowXML:
    def __init__(self,*a,**k): pass
    def _boot(self):
        self._c={}; self._focus=100; self.props={}; self.closed=False
    def getControl(self,i):
        assert VALID_IDS is None or i in VALID_IDS, 'control %s is not in the window XML' % i
        return self._c.setdefault(i, Control())
    def setProperty(self,k,v): assert isinstance(v,str),(k,v); self.props[k]=v
    def setFocusId(self,i):
        assert VALID_IDS is None or i in VALID_IDS, i
        self._focus=i
    def getFocusId(self): return self._focus
    def close(self): self.closed=True
    def doModal(self): pass
class Action:
    def __init__(self,i): self.i=i
    def getId(self): return self.i
SCRIPT=[]   # queued answers for dialogs
SHOWN=[]
def _next(kind, *info):
    SHOWN.append((kind,)+info)
    assert SCRIPT, 'unexpected dialog %s %r' % (kind, info)
    k,v=SCRIPT.pop(0); assert k==kind,(k,kind,info); return v
class Dialog:
    def input(self, heading, defaultt='', type=0, option=0, autoclose=0): return _next('input', heading)
    def select(self, heading, items, **k): return _next('select', heading, list(items))
    def yesno(self, heading, message, **k): return _next('yesno', heading)
    def ok(self, heading, message): SHOWN.append(('ok',message)); return True
    def notification(self, heading, message, icon=None, time=0, sound=True): SHOWN.append(('note',message))
    def contextmenu(self, items): return _next('context', list(items))
PROGRESS=[]; CANCEL={'now':False}
class DialogProgress:
    def create(self,*a): PROGRESS.append(a)
    def update(self,*a): pass
    def close(self): pass
    def iscanceled(self): return CANCEL['now']
