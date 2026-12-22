import cv2,glob,numpy as np,subprocess
from PIL import Image,ImageDraw,ImageFont
import os,sys
from shots import SHOTS
clip,file=sys.argv[1:3]; last=SHOTS[clip]['last']
f1=[p for p in glob.glob('/home/user/apps/over-and-out/game/**/*.ttf',recursive=True)]+glob.glob('/usr/share/fonts/truetype/*/*Bold.ttf'); font=ImageFont.truetype(f1[0],30); print(f1[0])
def lab(t):
    w=int(font.getlength(t))+36; im=Image.new('RGB',(w,50),(18,24,34)); ImageDraw.Draw(im).text((18,6),t,font=font,fill=(255,255,255)); return cv2.cvtColor(np.array(im),cv2.COLOR_RGB2BGR)
def tag(im,l,x,y=18): im[y:y+50,x:x+l.shape[1]]=l; return im
out='/mnt/project-files/over-and-out/pictures/'+file; p=subprocess.Popen(['ffmpeg','-v','error','-y','-f','rawvideo','-pix_fmt','bgr24','-s','1280x720','-r','30','-i','-','-c:v','libx264','-crf','18','-preset','slow','-pix_fmt','yuv420p','-movflags','+faststart',out],stdin=subprocess.PIPE)
n=0
def put(im,k=1):
    global n
    for _ in range(k): p.stdin.write(im.tobytes()); n+=1
A,B,C,D,E=map(lab,['Your clip','Our batter, same moment','Your camera angle, real speed','Same camera zoomed in, half speed',''])
def crop(im):
    o=np.full((720,640,3),(34,24,18),np.uint8); q=cv2.resize(im[:,250:1130],(636,509),interpolation=cv2.INTER_AREA); o[110:619,2:638]=q; return o
def side(f): 
    im=np.hstack([crop(cv2.imread(f'{clip}/%04d.jpg'%f)),crop(cv2.imread('o/clip_%04d.jpg'%(f*10)))]); return tag(tag(im,A,2,54),B,642,54)
wide=sorted(glob.glob('w/gamewide_*')); zoom=sorted(glob.glob('w/gamezoom_*'))
for r in range(2):
    for q in wide: im=tag(cv2.imread(q),C,18); put(im)
    put(im,12)
for q in zoom: im=tag(cv2.imread(q),D,18); put(im)
put(im,18)
for t in range(int(last/24*30)): im=side(min(last,1+int(t*24/30))); put(im)
put(im,20); p.stdin.close(); p.wait(); print(n/30,'s',os.path.getsize(out)//1000,'kB')
