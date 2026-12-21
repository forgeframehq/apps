import subprocess,json,re
o=subprocess.run(['i686-w64-mingw32-nm','-n','game.exe'],capture_output=True,text=True).stdout
S=[(int(l.split()[0],16),l.split()[2]) for l in o.splitlines() if l.split()[1] in 'Tt' and not l.split()[2].startswith('.')]
h=subprocess.run(['i686-w64-mingw32-objdump','-h','game.exe'],capture_output=True,text=True).stdout
m=re.search(r'\.text\s+(\w+)\s+(\w+)',h);end=int(m[2],16)+int(m[1],16)
S=[s for s in dict(S).items() if s[0]<end]
F=[{"entry":a,"name":n,"cc":"","purge":0,"ranges":[[a,(S[i+1][0] if i+1<len(S) else end)]]} for i,(a,n) in enumerate(S)]
json.dump({"functions":F,"jumptables":[]},open('functions.json','w'))
