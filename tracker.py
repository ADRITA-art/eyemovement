"""MediaPipe helper for EyeMouse.java. Prints one line per frame:
   tx ty lid yaw pitch nx ny scale ear      (or "none" when no face is seen)
and shows a mirrored camera preview with the face mesh and iris points.
Setup: pip install mediapipe==0.10.21 opencv-contrib-python   (not the -headless build: it has no window)
"""
import sys
from collections import deque
import cv2
import mediapipe as mp
import numpy as np

WIN = "EyeMouse preview"
cam = int(sys.argv[1]) if len(sys.argv) > 1 else 0
# DirectShow opens in ~1 s on Windows; the default Media Foundation backend can take 10+ s at 720p
cap = cv2.VideoCapture(cam, cv2.CAP_DSHOW) if sys.platform == "win32" else cv2.VideoCapture(cam)
cap.set(cv2.CAP_PROP_FOURCC, cv2.VideoWriter_fourcc(*"MJPG"))  # needed for 30 fps at 720p on most webcams
cap.set(cv2.CAP_PROP_FRAME_WIDTH, 1280)   # more pixels per iris = steadier iris landmarks
cap.set(cv2.CAP_PROP_FRAME_HEIGHT, 720)
fm = mp.solutions.face_mesh
mpd = mp.solutions.drawing_utils
mesh = fm.FaceMesh(max_num_faces=1, refine_landmarks=True, min_detection_confidence=0.6, min_tracking_confidence=0.6)

cv2.namedWindow(WIN, cv2.WINDOW_NORMAL)
cv2.resizeWindow(WIN, 640, 360)
cv2.setWindowProperty(WIN, cv2.WND_PROP_TOPMOST, 1)


def show(img, text):
    img = cv2.flip(img, 1)  # mirror, so it behaves like a mirror
    cv2.putText(img, text, (12, 34), cv2.FONT_HERSHEY_SIMPLEX, 1.0, (0, 255, 255), 2)
    cv2.imshow(WIN, img)
    cv2.waitKey(1)


# (outer corner, inner corner, upper lid, lower lid, iris centre) per eye; the 4 iris ring points follow the centre
EYES = [(33, 133, 159, 145, 468), (263, 362, 386, 374, 473)]
MEDIAN_FRAMES = 5   # median over this many frames removes landmark spikes; more = steadier but ~33 ms lag per frame
hist = deque(maxlen=MEDIAN_FRAMES)

while cap.isOpened():
    ok, frame = cap.read()
    if not ok:
        break
    h, w = frame.shape[:2]
    res = mesh.process(cv2.cvtColor(frame, cv2.COLOR_BGR2RGB))
    if not res.multi_face_landmarks:
        hist.clear()
        print("none", flush=True)
        show(frame, "no face")
        continue
    face = res.multi_face_landmarks[0]
    lm = face.landmark
    P = lambda i: (lm[i].x * w, lm[i].y * h)  # pixels, so distances are not skewed by aspect ratio
    iris = lambda c: tuple(sum(P(k)[d] for k in range(c, c + 5)) / 5 for d in (0, 1))  # centre + ring average
    tx = ty = lid = ear = 0.0
    for o, i, u, l, c in EYES:
        (ox, oy), (ix, iy), (ux, uy), (lx, ly), (cx, cy) = P(o), P(i), P(u), P(l), iris(c)
        vx, vy = ix - ox, iy - oy
        width = (vx * vx + vy * vy) ** 0.5
        tx += ((cx - ox) * vx + (cy - oy) * vy) / (width * width) / 2          # iris along eye axis
        ty += (((cx - (ox + ix) / 2) * -vy + (cy - (oy + iy) / 2) * vx) / width) / width / 2  # iris off axis
        lid += (cy - uy) / (ly - uy + 1e-6) / 2                                 # iris between the lids
        ear += (((ux - lx) ** 2 + (uy - ly) ** 2) ** 0.5) / width / 2           # eye openness

    # Head pose from 3D landmarks (MediaPipe z uses the same scale as x): face normal = (eye-to-eye) x (chin-to-forehead).
    # Unlike a 2D nose offset, this is not thrown off by head tilt (roll) or sliding sideways.
    Q = lambda i: np.array([lm[i].x * w, lm[i].y * h, lm[i].z * w])
    normal = np.cross(Q(263) - Q(33), Q(10) - Q(152))
    if normal[2] < 0:
        normal = -normal  # keep it pointing one way so the angles stay near 0 instead of wrapping at +-180
    yaw = float(np.arctan2(normal[0], normal[2]))
    pitch = float(np.arctan2(normal[1], normal[2]))
    (ax, ay), (bx, by), (nx, ny) = P(33), P(263), P(1)
    dist = ((bx - ax) ** 2 + (by - ay) ** 2) ** 0.5  # face size = distance to camera
    hist.append((tx, ty, lid, yaw, pitch, nx / w, ny / h, dist / w, ear))
    print(" ".join(f"{v:.5f}" for v in np.median(hist, axis=0)), flush=True)

    mpd.draw_landmarks(frame, face, fm.FACEMESH_TESSELATION, None, mpd.DrawingSpec(color=(110, 110, 110), thickness=1))
    mpd.draw_landmarks(frame, face, fm.FACEMESH_CONTOURS, None, mpd.DrawingSpec(color=(0, 255, 0), thickness=2))
    mpd.draw_landmarks(frame, face, fm.FACEMESH_IRISES, None, mpd.DrawingSpec(color=(255, 255, 0), thickness=2))
    for _, _, _, _, c in EYES:
        cv2.circle(frame, tuple(int(v) for v in iris(c)), 4, (0, 0, 255), -1)   # iris centres (5-point average)
    show(frame, f"eye openness {ear:.2f}")
