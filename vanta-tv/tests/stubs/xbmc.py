import time
LOGINFO=1; LOGERROR=4
LOGS=[]
def log(msg, level=1): LOGS.append((level,msg))
class Monitor:
    def abortRequested(self): return False
    def waitForAbort(self, t): time.sleep(min(t,0.03)); return False
PLAYED=[]; STATE={'playing':False,'stops':0}
class Player:
    def play(self, item=None, listitem=None, windowed=False, startpos=-1):
        PLAYED.append((item, listitem, windowed)); STATE['playing']=True
    def isPlaying(self): return STATE['playing']
    def stop(self): STATE['playing']=False; STATE['stops']+=1
BUILTINS=[]
def executebuiltin(cmd, *a, **k): BUILTINS.append(cmd)
import json as _json
SETTINGS={'filecache.memorysize':20}
def executeJSONRPC(text):
    q=_json.loads(text); p=q['params']
    if q['method']=='Settings.GetSettingValue': return _json.dumps({'id':1,'result':{'value':SETTINGS.get(p['setting'])}})
    if q['method']=='Settings.SetSettingValue': SETTINGS[p['setting']]=p['value']; return _json.dumps({'id':1,'result':True})
    return _json.dumps({'id':1,'error':{}})
def getIPAddress(): return '127.0.0.1'
