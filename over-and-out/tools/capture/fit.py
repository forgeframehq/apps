import numpy as np,scipy.sparse as sp,scipy.sparse.linalg as sl
from scipy.ndimage import gaussian_filter1d as gf
import sys; from shots import SHOTS
clip=sys.argv[1]; Q=SHOTS[clip]; N=Q['last']; D=7.0; S=Q['scale']; k0=lambda f:f-1
z=np.load(clip+'_mp.npz'); L=z['L'][:N]; W=z['W'][:N]*[1,-1,-1]; R=np.load(f'bat_{clip}.npy')[:N]
J=[11,12,13,14,15,16,23,24,25,26,27,28,31,32,29,30]; nm='LS RS LE RE LW RW LH RH LK RK LA RA LT RT LQ RQ'.split(); ix={n:i for i,n in enumerate(nm)}; n=len(J)+1; G=len(J)
f=np.arange(N)
# bat direction in picture; straight through the frames where the clip bends it (contact)
d=R[:,2:4]-R[:,:2]; d[:,1]*=-1; ln=np.hypot(*d.T); ang=np.unwrap(np.arctan2(d[:,1],d[:,0]))
bad=(f+1>=Q['blur'][0])&(f+1<=Q['blur'][1]); 
ang=np.interp(f,f[~bad],ang[~bad]); ang=gf(ang,1.0)
# depth of the tip: behind the batter at the top of the swing, square through the ball, a little towards us at the finish
from scipy.interpolate import PchipInterpolator as P
tz=P(*zip(*Q['kz']))(f+1); c=np.sqrt(1-tz**2); T=np.stack([np.cos(ang)*c,np.sin(ang)*c,tz],1)
Bl={('LS','LE'):.2745,('RS','RE'):.2745,('LE','LW'):.2947,('RE','RW'):.2947,('LH','LK'):.468,('RH','RK'):.468,('LK','LA'):.447,('RK','RA'):.447,('LH','RH'):.22,('LS','RS'):.36,('LS','LH'):.49,('RS','RH'):.49,('LS','RH'):.56,('RS','LH'):.56,('LA','LT'):.17,('RA','RT'):.17,('LA','LQ'):.07,('RA','RQ'):.07,('LT','LQ'):.20,('RT','RQ'):.20,('LW','G'):.085,('RW','G2'):.085}
ls={('LS','RS'):.03,('LS','LH'):.03,('RS','RH'):.03,('LS','RH'):.05,('RS','LH'):.05}
X=np.zeros((N,n,3)); px=L[:,J,:2]; vis=L[:,J,2]
zz=W[:,J,2]; hipz=W[:,[23,24],2].mean(1)
X[:,:16,0]=(px[...,0]-640)/S; X[:,:16,1]=(640-px[...,1])/S; X[:,:16,2]=gf(zz,3,axis=0); X[:,G]=X[:,4:6].mean(1)
lf={k:0. for k in Bl}; keys=list(Bl); V=N*n*3; hipoff=np.zeros(N)
def run(X,lf,it=60):
  for k in range(it):
    I=[];K=[];A=[];b=[];r=[0]
    def add(cols,vals,rhs,w):
        for co,v in zip(cols,vals): I.append(r[0]);K.append(co);A.append(v*w)
        b.append(rhs*w); r[0]+=1
    v=lambda t,j,a:(t*n+j)*3+a
    per=1+X[...,2]/D
    for t in range(N):
        for j in range(16):
            s=[.03,.03,.03,.03,.06 if not Q['hands'] or t+1<Q['hands'][0][0] else .15,.06 if not Q['hands'] or t+1<Q['hands'][0][0] else .15,.025,.025,.02,.02,.015,.015,.02,.02,.02,.02][j]; vv=vis[t,j]
            if j in(4,5): s/=max(.15,vv)
            elif j==2: s/=max(.12,vv)
            add([v(t,j,0)],[1],(px[t,j,0]-640)/S/per[t,j],1/s); add([v(t,j,1)],[1],(640-px[t,j,1])/S/per[t,j],1/s)
            s=.10 if j not in(2,3,4,5) else .22
            add([v(t,j,2),v(t,6,2),v(t,7,2)],[1,-.5,-.5] if j not in(6,7) else ([.5,0,0] if 0 else [1,-.5,-.5]),zz[t,j]-hipz[t],1/s)
        # grip lies on the line of the bat seen in the picture, a hand's width from the visible blade
        o=R[t,:2]; e=d[t]/ln[t]; nn=np.array([-e[1],e[0]]); pg=per[t,G]
        q=np.array([(o[0]-640),(640-o[1])])/S/pg
        add([v(t,G,0),v(t,G,1)],nn,q@nn,1/.02 if not bad[t] else 1/.05)
        if not bad[t] and t+1<Q['reach_to'] and not Q['skip'][0]<t+1<Q['skip'][1]:   # the lower glove ends where the bat first shows
            add([v(t,G,0),v(t,G,1)],e,q@e-(.088+Q['butt'])*c[t],1/.02)
        room=.30*np.interp(X[t,G,0]-X[t,6:8,0].mean(),[-.42,-.22,.30,.48],[0,1,1,0])*np.interp(X[t,G,1]-X[t,6:8,1].mean(),[.35,.5],[1,0])   # hands in front of the body, not in it
        for j in (G,4,5):
            if room>.02 and X[t,j,2]-X[t,6:8,2].mean()<room+.01: add([v(t,j,2),v(t,6,2),v(t,7,2)],[1,-.5,-.5],room,1/.03)
        if Q['hands'] and t+1>=Q['hands'][0][0]:   # behind the head the hands are placed from the butt of the handle, which stays in sight
            hf,hx,hy=zip(*Q['hands'])
            add([v(t,G,0)],[1],(np.interp(t+1,hf,hx)-640)/S/pg,1/.02); add([v(t,G,1)],[1],(640-np.interp(t+1,hf,hy))/S/pg,1/.02)
    for t in range(1,N-1):
        for j in range(n):
            for a in range(3):
                s=(.0035 if a<2 else .0018) if j not in(4,5,16,2,3) else (.007 if a<2 else .004)
                add([v(t-1,j,a),v(t,j,a),v(t+1,j,a)],[1,-2,1],0,1/s)
    for t in range(N-1):  # planted feet
        for j in ([10,12,14] if t+1>=Q['lands'] or t+1<Q['stance'] else [])+([13] if t<200 else []):
            for a in range(3): add([v(t,j,a),v(t+1,j,a)],[1,-1],0,1/.002)
    cost=0
    for bi,key in enumerate(keys):
        L0=Bl[key]*np.exp(lf[key]); s=ls.get(key,.008)
        for t in range(N):
            a=ix[key[0]]; B=X[t,G] if key[1][0]=='G' else X[t,ix[key[1]]]; bj=G if key[1][0]=='G' else ix[key[1]]
            off=T[t]*.088 if key[1]=='G2' else 0*T[t]
            u=X[t,a]-B-off; m=np.linalg.norm(u)+1e-9; u=u/m; cost+=((m-L0)/s)**2
            add([v(t,a,0),v(t,a,1),v(t,a,2),v(t,bj,0),v(t,bj,1),v(t,bj,2),V+bi],[*u,*-u,-L0],L0+u@off-L0*lf[key],1/s)
        add([V+bi],[1],0,1/.05*6)
    # keep the depth of the hips fixed overall (camera cannot see it)
    add([v(0,13,2)],[1],0,100)
    M=sp.csr_matrix((A,(I,K)),shape=(r[0],V+len(keys))); bb=np.array(b)
    x=sl.spsolve((M.T@M+1e-6*sp.eye(M.shape[1])).tocsc(),M.T@bb)
    Xn=x[:V].reshape(N,n,3); dx=np.abs(Xn-X).max(); X=X+(Xn-X)*(.6 if k<it-6 else 1)
    for bi,key in enumerate(keys): lf[key]=lf[key]+(x[V+bi]-lf[key])*.6
    if k%6==5: print(k,'step',dx.round(4),'len cost',round(cost),flush=True)
    if dx<.002: break
  return X,lf
if __name__=='__main__':
  X,lf=run(X,lf,40)
  print({a+b:round(float(np.exp(q)),2) for (a,b),q in lf.items()})
  per=1+X[...,2]/D; e=np.hypot(X[:,:16,0]*per[:,:16]*S+640-px[...,0],640-X[:,:16,1]*per[:,:16]*S-px[...,1]); print('px err',dict(zip(nm,e.mean(0).round(1))))
  np.savez(f'fit_{clip}.npz',X=X,T=T,w=R[:,4],ang=ang)
  for t in range(0,N,12): print(t+1,'LH-RH',(X[t,6]-X[t,7]).round(2),'LS-RS',(X[t,0]-X[t,1]).round(2),'LE',(X[t,2]-X[t,0]).round(2),'RE',(X[t,3]-X[t,1]).round(2),'G-RS',(X[t,G]-X[t,1]).round(2),'LA-RA',(X[t,10]-X[t,11]).round(2))
  for t in range(1,N):
    q=np.abs(X[t]-X[t-1]).max(1); j=q.argmax()
    if q[j]>.09: print('jump',t+1,(nm+['G'])[j],q[j].round(2))
