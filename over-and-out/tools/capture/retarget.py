import numpy as np,json
from scipy.ndimage import gaussian_filter1d as gf
import sys; from shots import SHOTS
clip=sys.argv[1]; Q=SHOTS[clip]; ld=Q['lands']; ct=Q['contact']; name=Q['name']
z=np.load(f'fit_{clip}.npz'); X=z['X']; T=z['T']; w=z['w']; N=len(X); W=np.load(clip+'_mp.npz')['W'][:N]*[1,-1,-1]
LS,RS,LE,RE,LW,RW,LH,RH,LK,RK,LA,RA,LT,RT,LQ,RQ,G=[X[:,i] for i in range(17)]
u=lambda v:v/np.linalg.norm(v,axis=-1,keepdims=True)
def frame(x,up):  # columns x,y,z ; x axis kept
    x=u(x); y=u(up-x*(up*x).sum(1,keepdims=True)); return np.stack([x,y,np.cross(x,y)],2)
def ypr(M): # Y*X*Z
    p=np.arcsin(np.clip(-M[:,1,2],-1,1)); y=np.arctan2(M[:,0,2],M[:,2,2]); r=np.arctan2(M[:,1,0],M[:,1,1]); return np.degrees(np.stack([np.unwrap(y),p,r],1))
dy=.0955-np.median(LA[ld+4:,1]); hc=(LH+RH)/2; sc=(LS+RS)/2; tor=u(sc-hc)
up=np.array([0,1.,0]); H=frame(LH-RH,.45*tor+.55*up); C=frame(LS-RS,tor); 
n=W[:,0]; e=(W[:,7]+W[:,8])/2; hx=u(gf(W[:,7]-W[:,8],2,axis=0)); fw=u(gf(n-e,2,axis=0)); hy=u(np.cross(fw,hx)); hx=u(np.cross(hy,fw)); a=np.radians(12) # nose sits a little below the ears at rest
hy,fw=hy*np.cos(a)-fw*np.sin(a)*-1*-1,fw*np.cos(a)+hy*np.sin(a); hy=u(np.cross(fw,hx)); HD=np.stack([hx,hy,fw],2)
q=np.array([0,-.0065,-.0105]); hip=hc+[0,dy,0]-np.einsum('nij,j->ni',H,q)-[0,1.010745,.004252]
off=np.array([hip[:,0].mean()*0+LA[ct-8,0]*.5+RA[ct-8,0]*.5,0,LA[ct-8,2]]); hip-=[off[0],0,off[2]-.0]
def foot(A,To,Q,sg):
    d=gf(To-Q,1.5,axis=0); yaw=np.degrees(np.unwrap(np.arctan2(d[:,0],d[:,2]))); pit=-np.degrees(np.arctan2(d[:,1],np.hypot(d[:,0],d[:,2]))); return d,yaw,pit
dl,yl,pl=foot(LA,LT,LQ,1); dr,yr,pr=foot(RA,RT,RQ,-1); prm=pr-pr[:20].mean()
pl-=np.median(pl[ld+4:]); pr-=pr[:20].mean(); pl[ld+1:]=0; pl[:Q['stance']]=0; pl=gf(np.minimum(pl,0),1.5); yl[ld+1:]=np.median(yl[ld+4:]); yl=gf(yl,2)
la=LA+[0,dy,0]-off; ra=RA+[0,dy,0]-off
lf=np.stack([la[:,0],np.clip(la[:,1]-.0955,0,1),la[:,2]],1); m=np.median(lf[ld+4:],0); lf[ld+1:]=m; lf[ld+1:,1]=0; lf[:Q['stance'],1]=0; lf=np.concatenate([gf(lf[:],1.2,axis=0)])
# back foot turns about its toe, which stays put: ball position fixed, heel height gives the lift
th=np.radians(np.arange(0,86)); hh=.067*np.cos(th)+.133*np.sin(th); ha=ra[:,1]-np.median(ra[:20,1])+.067; pr=np.array([np.degrees(th[np.argmin(np.abs(hh-h))]) for h in np.maximum(ha,.067)]); pr=np.clip(gf(np.maximum(1.5*(pr*.5+prm*.5),pr*.9),3),0,72)
ball=(RT+[0,dy,0]-off); yb=np.radians(yr); 
bm=np.median(ball,0); # rest ankle->ball is .133 forward
print('toe drift',np.ptp(ball,0).round(3),'yaw r',yr[::20].round(),'lift',pr[::12].round(),'yaw l',yl[::20].round(),'pl',pl[:ld+4:5].round())
k=-.045  # the toe point the tracker follows is the tip; the ball of the foot is behind it
bx=bm[0]+np.sin(yb)*k; bz=bm[2]+np.cos(yb)*k
rf=np.stack([bx-np.sin(yb)*.133,0*bx,bz-np.cos(yb)*.133],1)
s=w/(Q['scale']*1.05); s=np.clip((s-.02)/(.108-.012),0,1); ph=np.arcsin(s); f=np.arange(1,N+1); sg=np.where(f<ct-.5,1,-1); ph=ph*sg; ok=~np.isin(f,range(ct-4,ct+5)); ph=np.interp(f,f[ok],ph[ok]); 
ph=gf(ph,2.0); print('phi',dict(zip(f[::8],np.degrees(ph[::8]).round())),'at contact',np.degrees(ph[ct-1]).round())
f0=np.stack([-T[:,1],T[:,0],0*T[:,0]],1); 
A=u(f0-T*(f0*T).sum(1,keepdims=True)); B=np.cross(T,A); B*=np.sign(B[:,2:3]+1e-9); F=A*np.cos(ph)[:,None]+B*np.sin(ph)[:,None]
ro=np.radians(np.interp(f,*zip(*Q['roll']))); ro=gf(ro,3)  # small roll about the bat's own length so the wrists stay in a natural range
F=F*np.cos(ro)[:,None]+np.cross(T,F)*np.sin(ro)[:,None]
g=gf(G,1.0,axis=0)+[0,dy,0]-off
out=[]
def elbow(E,S,t0):  # which way the elbow points, away from the line shoulder to hand; steadied where the arm is nearly straight
    a=u(t0-S); e=E-S; e=e-a*(e*a).sum(1,keepdims=True); return u(gf(e,3.5,axis=0))
eL=elbow(LE,LS,LW); eR=elbow(RE,RS,RW)
hr,cr,hdr=ypr(H),ypr(C),ypr(HD)
cr[:,0]+=gf(np.interp(f,*zip(*Q['turn'])),3)  # our arms are about a tenth shorter than the filmed ones: a little more shoulder turn makes up for it
print('hip',hr[::20].round()); print('chest',cr[::20].round()); print('head',hdr[::20].round()); print('hipoff',hip[::20].round(2))
P2=np.load(clip+'_mp.npz')['L'][:N,:,:2]; em=(P2[:,7]+P2[:,8])/2; nd=(P2[:,0]-em)/Q['scale']; es=(P2[:,7]-P2[:,8])/Q['scale']
yaw=np.degrees(np.arctan2(nd[:,0]/.115,es[:,0]/.15)); pit=np.degrees(np.arcsin(np.clip(nd[:,1]/.12,-1,1)))-10; tilt=-np.degrees(np.arctan2(es[:,1],es[:,0]))
eye=(P2[:,2]-P2[:,5]); print('yaw2',yaw[::12].round(),'pit',pit[::12].round(),'eartilt',tilt[::12].round(),'eyetilt',-np.degrees(np.arctan2(eye[:,1],eye[:,0]))[::12].round())
hdr=np.stack([yaw,pit*Q['nod'][0]+Q['nod'][1],.4*(tilt-np.degrees(np.arctan2(eye[:,1],eye[:,0])))],1); hdr=gf(hdr,2.5,axis=0)
print('back lift',pr[::12].round())
sm=lambda v:gf(v,1.2,axis=0)
for t in range(N):
    out.append(dict(hip=hip[t],hipr=sm(hr)[t],chest=sm(cr)[t],head=sm(hdr)[t],lf=[*lf[t],yl[t],pl[t]],rf=[*rf[t],yr[t],pr[t]],grip=g[t],toe=T[t],face=F[t],kl=LK[t]-(LH[t]+LA[t])/2,kr=RK[t]-(RH[t]+RA[t])/2,pl=eL[t],pr=eR[t],sh=(LS+RS)[t]/2+[0,dy,0]-off))
json.dump([{k:[round(float(x),4) for x in v] for k,v in o.items()} for o in out],open(name+'.json','w'))
json.dump(dict(contact=ct,off=off.tolist(),dy=float(dy)),open(name+'_view.json','w'))
