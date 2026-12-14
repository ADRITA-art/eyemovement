# EyeMouse

Control your mouse cursor with your head and eyes using a normal webcam. Close one eye for about half a second to click.

- **Java** moves and clicks the mouse and runs the calibration.
- **Python + MediaPipe** reads the webcam and finds your face, eyes and irises. It also shows a live preview with the face mesh drawn on it.

Java starts the Python helper automatically. You only run the Java program.

## How it works

1. `tracker.py` reads the webcam. MediaPipe Face Mesh finds 478 face points, including both irises. From those the helper works out your head direction (3D) and where the irises sit inside your eyes. It sends these numbers to Java once per frame.
2. **Calibration**: 16 red dots appear one after another. You point your nose at each dot and look at its centre. EyeMouse learns how your head and eye readings match screen positions.
3. **Tracking**: the cursor glides to where you point.
   - A *fixation lock* holds the cursor perfectly still while you keep looking at one spot.
   - Holding one eye closed for about 0.4 s gives a left click. Normal blinks are too short to click.

## Requirements

| | Version |
|---|---|
| Java JDK | 17 or newer (`java -version`) |
| Python | 3.9 – 3.12 (3.11 recommended). MediaPipe 0.10.21 has no builds for 3.13+ |
| Webcam | Any built-in or USB webcam |

---

## Setup on Windows

1. **Install Java.** Install a JDK, for example [Eclipse Temurin 21](https://adoptium.net/), then check it:
   ```powershell
   java -version
   ```
2. **Install Python 3.11** from [python.org](https://www.python.org/downloads/). Tick **"Add python.exe to PATH"** in the installer.
3. **Create a virtual environment and install MediaPipe** in the project folder:
   ```powershell
   cd D:\path\to\eye_movement_final
   python -m venv .venv
   .venv\Scripts\activate
   pip install mediapipe==0.10.21
   ```
   MediaPipe brings OpenCV with it (`opencv-contrib-python`), so you don't need to install OpenCV separately.
4. **Compile:**
   ```powershell
   javac EyeMouse.java Calibration.java
   ```
5. **Run:**
   ```powershell
   java EyeMouse .venv\Scripts\python.exe
   ```

Windows needs no extra permissions. If the camera doesn't open, check **Settings → Privacy & security → Camera** and turn on *Let desktop apps access your camera*.

---

## Setup on macOS

1. **Install Java and Python** with [Homebrew](https://brew.sh/):
   ```bash
   brew install --cask temurin
   brew install python@3.11
   java -version
   ```
2. **Create a virtual environment and install MediaPipe** in the project folder:
   ```bash
   cd /path/to/eye_movement_final
   python3.11 -m venv .venv
   source .venv/bin/activate
   pip install mediapipe==0.10.21
   ```
3. **Compile:**
   ```bash
   javac EyeMouse.java Calibration.java
   ```
4. **Run:**
   ```bash
   java EyeMouse .venv/bin/python
   ```
5. **Grant permissions.** macOS blocks these by default. In **System Settings → Privacy & Security**:
   - **Camera**: allow the app you run EyeMouse from (Terminal, iTerm or IntelliJ IDEA).
   - **Accessibility**: add and enable that same app. Without this, the cursor won't move and clicks won't happen, and macOS shows no error.

   **Quit and reopen** the terminal or IntelliJ after granting permissions, then run EyeMouse again.

---

## Running from IntelliJ IDEA

1. Open the project folder in IntelliJ.
2. Open **Run → Edit Configurations → + → Application**.
   - **Main class:** `EyeMouse`
   - **Working directory:** the project folder. This is required, because the program finds `tracker.py` there.
   - **Program arguments:** the full path to the virtual environment's Python:
     - Windows: `D:\path\to\eye_movement_final\.venv\Scripts\python.exe`
     - macOS: `/path/to/eye_movement_final/.venv/bin/python`
3. After any code change, run **Build → Rebuild Project**. Otherwise old compiled classes can run against a newer `tracker.py`.

The camera preview opens as its own window, separate from IntelliJ. IntelliJ's Run panel shows only the text output.

---

## Using it

1. Start the program. Wait about 5–10 s while the camera and MediaPipe load. The **EyeMouse preview** window appears.
2. **Calibrate:**
   - Sit about 50–60 cm from the screen with your face well lit from the front.
   - For each red dot, turn your head to point your nose at it and look at the white centre.
   - Hold still for as long as each dot is shown. Calibration takes about 40 s.
3. The console prints something like `Calibrated on 16 dots, RMS error 70 px`.
   - Below about 80 px is a good calibration.
   - Above about 150 px means you should restart and calibrate again.
4. **Move:** point with small head turns, and fine-tune with your eyes.
5. **Click:** close one eye for about half a second.
6. **Quit:** click the **Quit EyeMouse** button in the top-right corner, or press `Ctrl+C` in the terminal.

After calibrating, stay in the same position. If you move closer, further away or sideways, restart the program to recalibrate.

## Tuning

Edit the constants at the top of `EyeMouse.java`, then recompile.

| Constant | Default | What it does |
|---|---|---|
| `FOLLOW` | `0.2` | Glide speed. Lower is slower (`0.1` takes about 1 s per move, `0.35` about 0.3 s). |
| `LOCK_RADIUS` | `50` | px. Bigger is steadier. Smaller allows finer adjustments. |
| `BREAK_FRAMES` | `3` | Frames your gaze must stay away before the cursor starts moving. |
| `MIN_CUTOFF` | `0.3` | Smoothing. Lower is steadier but laggier. |
| `CLICK_MS` | `400` | How long an eye must stay closed to click. |

`MEDIAN_FRAMES` in `tracker.py` is the frames of spike filtering (default 5). Higher is steadier, but adds about 33 ms of delay per frame.

## Troubleshooting

| Problem | Fix |
|---|---|
| `Could not find or load main class EyeMouse` | Run `javac EyeMouse.java Calibration.java` first, from the project folder. |
| `No data from tracker.py` | Close other apps using the camera (Teams, Zoom, FaceTime, browser tabs). Check that you passed the **venv** Python path. |
| `ModuleNotFoundError: mediapipe` / `matplotlib` | The Python you passed isn't the venv one, or the install was incomplete. Run `pip install mediapipe==0.10.21` inside the activated venv. |
| `No matching distribution found for mediapipe` | Your Python is too new. Use Python 3.9–3.12. |
| `Face lost at too many dots` | Improve the lighting (light in front of you, not behind). Face the camera, and keep it at eye level. |
| Preview window doesn't appear | `opencv-python-headless` is installed and has no window support. Run `pip uninstall opencv-python-headless`, then `pip install --force-reinstall opencv-contrib-python`. |
| Cursor doesn't move on macOS | Grant **Accessibility** permission (see macOS setup, step 5), then restart the terminal or IntelliJ. |
| Iris dots jump in the preview | Add more light, angle away glare on glasses, and sit closer. |
| `pip` times out on a slow network | `pip install --default-timeout=300 --retries 15 mediapipe==0.10.21` |

## Files

| File | Purpose |
|---|---|
| `EyeMouse.java` | Main program. Starts the helper, runs the cursor movement, fixation lock and blink click. |
| `Calibration.java` | 16-dot calibration screen and the mapping from head/eye readings to the screen. |
| `tracker.py` | Webcam + MediaPipe helper. Prints the readings per frame and shows the preview. |
