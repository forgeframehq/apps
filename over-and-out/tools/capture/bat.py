import numpy as np,cv2,glob
n='PuuLM'; L=np.load(n+'_mp.npz')['L']; R=[]
for i,f in enumerate(sorted(glob.glob(n+'/*.jpg'))):
    im=cv2.imread(f); hsv=cv2.cvtColor(im,cv2.COLOR_BGR2HSV).astype(int); m=((hsv[...,0]>5)&(hsv[...,0]<28)&(hsv[...,1]>38)&(hsv[...,2]>105)).astype(np.uint8)
    face=L[i,:11,:2].mean(0); cv2.circle(m,tuple(map(int,face)),46,0,-1) if not 118<i<193 else None
    if 118<i<193: # face may touch the bat: only blot out the skin side
        cv2.circle(m,tuple(map(int,L[i,0,:2]+[4,6])),26,0,-1)
    m=cv2.morphologyEx(m,cv2.MORPH_OPEN,np.ones((5,5),np.uint8)); k,lab,st,_=cv2.connectedComponentsWithStats(m)
    if k<2: R.append([np.nan]*7); continue
    j=1+np.argmax(st[1:,4]); ys,xs=np.nonzero(lab==j); P=np.stack([xs,ys],1).astype(float); c=P.mean(0); u,s,v=np.linalg.svd(P-c,full_matrices=False); d=v[0]
    hands=(L[i,15,:2]+L[i,16,:2])/2; t=(P-c)@d
    if (hands-c)@d>0: d=-d; t=-t
    a,b=np.percentile(t,[.5,99.5]); mid=(t>a+.25*(b-a))&(t<b-.2*(b-a)); w=np.percentile((P-c)@[-d[1],d[0]]*1.0,[2,98]) ; q=(P-c)[mid]@[-d[1],d[0]]; tt=t[mid]; bins=[np.ptp(q[(tt>=x)&(tt<x+4)]) for x in np.arange(tt.min(),tt.max()-4,4)]
    A=c+d*a; B=c+d*b; clip=float(ys.min()<3 or xs.max()>1276); R.append([*A,*B,np.median(bins),clip,len(P)])
R=np.array(R); np.save('bat.npy',R)
ln=np.hypot(*(R[:,2:4]-R[:,:2]).T)
for i in list(range(0,46,6))+list(range(46,100,2))+list(range(100,150,5)): print(i+1,R[i].round(0).tolist(),'len',ln[i].round(),'w',R[i,4].round(1))
