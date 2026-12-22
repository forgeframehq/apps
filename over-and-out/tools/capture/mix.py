import cv2,glob,numpy as np,subprocess
from PIL import Image,ImageDraw,ImageFont
import os
f1=[p for p in glob.glob('/home/user/apps/over-and-out/game/**/*.ttf',recursive=True)]+glob.glob('/usr/share/fonts/truetype/*/*Bold.ttf'); font=ImageFont.truetype(f1[0],30); print(f1[0])
def lab(t):
    w=int(font.getlength(t))+36; im=Image.new('RGB',(w,50),(18,24,34)); ImageDraw.Draw(im).text((18,6),t,font=font,fill=(255,255,255)); return cv2.cvtColor(np.array(im),cv2.COLOR_RGB2BGR)
def tag(im,l,x,y=18): im[y:y+50,x:x+l.shape[1]]=l; return im
out='/mnt/project-files/over-and-out/pictures/cover-drive-from-clip.mp4'; p=subprocess.Popen(['ffmpeg','-v','error','-y','-f','rawvideo','-pix_fmt','bgr24','-s','1280x720','-r','30','-i','-','-c:v','libx264','-crf','18','-preset','slow','-pix_fmt','yuv420p','-movflags','+faststart',out],stdin=subprocess.PIPE)
n=0
def put(im,k=1):
    global n
    for _ in range(k): p.stdin.write(im.tobytes()); n+=1
A,B,C,D,E=map(lab,['Your clip','Our batter, same moment','Game view, real speed','Game view, slow motion','From the front, slow motion'])
def crop(im):
    o=np.full((720,640,3),(34,24,18),np.uint8); q=cv2.resize(im[:,250:1130],(636,509),interpolation=cv2.INTER_AREA); o[110:619,2:638]=q; return o
def side(f): 
    im=np.hstack([crop(cv2.imread('PuuLM/%04d.jpg'%f)),crop(cv2.imread('o/clip_%04d.jpg'%(f*10)))]); return tag(tag(im,A,2,54),B,642,54)
for t in range(int(134/24*30)): last=side(min(134,1+int(t*24/30))); put(last)
put(last,12)
def seq(v): return sorted(glob.glob('g/%s_*.jpg'%v))
up=lambda q:cv2.resize(cv2.imread(q),(1280,720),interpolation=cv2.INTER_CUBIC)
g=seq('game')
for r in range(2):
    im=tag(up(g[0]),C,18); put(im,10)
    for q in g[::2]: im=tag(up(q),C,18); put(im)
    put(im,16)
for q in g: im=tag(up(q),D,18); put(im)
put(im,15)
for q in seq('gamefront'): im=tag(up(q),E,18); put(im)
put(im,20); p.stdin.close(); p.wait(); print(n/30,'s',os.path.getsize(out)//1000,'kB')
