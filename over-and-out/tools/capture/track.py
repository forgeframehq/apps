import sys,glob,numpy as np,cv2,mediapipe as mp
from mediapipe.tasks import python as P; from mediapipe.tasks.python import vision as V
n=sys.argv[1]; o=V.PoseLandmarkerOptions(base_options=P.BaseOptions(model_asset_path='pose.task',delegate=P.BaseOptions.Delegate.CPU),running_mode=V.RunningMode.VIDEO,min_tracking_confidence=.3,min_pose_detection_confidence=.3)
L,W=[],[]
with V.PoseLandmarker.create_from_options(o) as d:
    for i,f in enumerate(sorted(glob.glob(n+'/*.jpg'))):
        r=d.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB,data=cv2.cvtColor(cv2.imread(f),cv2.COLOR_BGR2RGB)),int(i*1000/24))
        if not r.pose_landmarks: L.append(np.full((33,3),np.nan)); W.append(np.full((33,3),np.nan)); continue
        L.append([(p.x*1280,p.y*704,p.visibility) for p in r.pose_landmarks[0]]); W.append([(p.x,p.y,p.z) for p in r.pose_world_landmarks[0]])
np.savez(n+'_mp.npz',L=np.array(L),W=np.array(W)); print(n,np.isnan(np.array(L)[:,0,0]).sum(),'missing')
