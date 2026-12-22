import numpy as np,cv2
R=np.load('bat.npy'); W=np.load('PuuLM_mp.npz')['W']; L=np.load('PuuLM_mp.npz')['L']
for f in list(range(1,46,8))+list(range(44,64,2))+list(range(70,130,5))+[140,150,170]:
    im=cv2.imread('PuuLM/%04d.jpg'%f); h=cv2.cvtColor(im,cv2.COLOR_BGR2HSV).astype(int); m=((h[...,0]>5)&(h[...,0]<28)&(h[...,1]>38)&(h[...,2]>105))
    A,B=R[f-1][:2],R[f-1][2:4]; d=(B-A)/np.hypot(*(B-A)); n=np.array([-d[1],d[0]]); ln=np.hypot(*(B-A)); w=[]
    for t in np.arange(.02,1,.07):
        c=A+(B-A)*t; q=(c+np.outer(np.arange(-45,46),n)).round().astype(int); ok=(q[:,0]>=0)&(q[:,0]<1280)&(q[:,1]>=0)&(q[:,1]<704); w.append(int(m[q[ok,1],q[ok,0]].sum()))
    print(f,'len',int(ln),w)
print((L[::12,[11,12,13,14,15,16,23,24,25,26,27,28],2]).round(1))
X=W[::12][:,[11,12,13,14,15,16,23,24,25,26,27,28,31,32]]; 
for k in range(3): print('xyz'[k]); print(X[...,k].round(2))
