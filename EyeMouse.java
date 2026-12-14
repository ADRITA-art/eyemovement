import java.awt.*;
import java.awt.event.InputEvent;
import java.io.*;
import java.util.Arrays;
import javax.swing.*;

/**
 * Eye-controlled cursor. Run: javac EyeMouse.java Calibration.java && java EyeMouse [pythonExe] [cameraIndex]
 * Needs tracker.py's dependencies (see its header). Hold an eye closed ~0.4 s to click.
 */
public class EyeMouse {
    static final long CLICK_MS = 400;     // shortcut: fixed hold time, make it configurable if blinks misfire
    static final double MIN_CUTOFF = 0.3; // Hz: lower = steadier cursor when you look still (but laggier)
    static final double BETA = 0.0015;    // higher = cursor catches up faster during big eye movements
    // Fixation lock: the cursor stays perfectly still until the gaze leaves LOCK_RADIUS for BREAK_FRAMES frames in
    // a row, then follows until it moves less than SETTLE_PX per frame for SETTLE_FRAMES frames, then locks again.
    static final double LOCK_RADIUS = 50; // px: bigger = steadier, but small adjustments need a bigger head/eye move
    static final int BREAK_FRAMES = 3;    // frames outside the radius before moving (ignores single spikes)
    static final double SETTLE_PX = 8;  // px/frame: movement below this counts as "stopped"
    static final int SETTLE_FRAMES = 4;   // frames of stillness before locking again
    static final double FOLLOW = 0.2;     // 0..1: share of the remaining distance the cursor covers per frame (lower = slower glide)
    static final int EAR = Calibration.NF; // index of the eye-openness value in a frame

    static volatile double[] latest;      // NF features + ear; null when no face
    static volatile int frame;            // increments on every line from the helper

    public static void main(String[] args) throws Exception {
        Process py = new ProcessBuilder(args.length > 0 ? args[0] : "python", "tracker.py", args.length > 1 ? args[1] : "0")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        Runtime.getRuntime().addShutdownHook(new Thread(py::destroy));
        Thread reader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(py.getInputStream()))) {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] s = l.trim().split(" ");
                    double[] v = null;
                    try { if (s.length == EAR + 1) v = Arrays.stream(s).mapToDouble(Double::parseDouble).toArray(); }
                    catch (NumberFormatException ignored) { }
                    latest = v;
                    frame++;
                }
            } catch (IOException ignored) { }
            System.err.println("Tracker helper stopped (is the camera free and mediapipe installed?).");
            System.exit(1);
        });
        reader.setDaemon(true);
        reader.start();

        System.out.println("Starting camera and MediaPipe...");
        for (int i = 0; i < 400 && frame == 0; i++) Thread.sleep(100);   // model load + camera open can take a while
        if (frame == 0) { System.err.println("No data from tracker.py after 40 s (is another app using the camera?)."); System.exit(1); }

        Calibration cal = new Calibration();
        quitWindow(cal.screenW);

        Robot robot = new Robot();
        Point start = MouseInfo.getPointerInfo().getLocation();
        double curX = start.x, curY = start.y, prevX = start.x, prevY = start.y;
        boolean moving = false;
        int far = 0, still = 0;
        OneEuro fx = new OneEuro(), fy = new OneEuro();
        long closedAt = 0, prev = System.nanoTime();
        boolean clicked = false;
        int seen = frame;
        while (true) {
            Thread.sleep(5);
            double[] f = latest;
            if (frame == seen) continue;
            seen = frame;
            if (f == null) { closedAt = 0; continue; }

            if (f[EAR] < cal.earThr) {                     // eye closed: hold the cursor, click once after CLICK_MS
                long now = System.currentTimeMillis();
                if (closedAt == 0) closedAt = now;
                else if (!clicked && now - closedAt >= CLICK_MS) {
                    robot.mousePress(InputEvent.BUTTON1_DOWN_MASK);
                    robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK);
                    clicked = true;
                }
                continue;
            }
            if (f[EAR] < cal.earThr * 1.25) continue;      // lids half shut: iris reading is unreliable
            closedAt = 0;
            clicked = false;

            long t = System.nanoTime();
            double dt = Math.min(0.2, Math.max(0.005, (t - prev) / 1e9));
            prev = t;
            double[] p = cal.map(f);
            double x = fx.filter(Math.min(Math.max(p[0], 0), cal.screenW - 1), dt);
            double y = fy.filter(Math.min(Math.max(p[1], 0), cal.screenH - 1), dt);
            if (!moving) {
                far = Math.hypot(x - curX, y - curY) > LOCK_RADIUS ? far + 1 : 0;
                moving = far >= BREAK_FRAMES;
            }
            if (moving) {
                curX += FOLLOW * (x - curX);
                curY += FOLLOW * (y - curY);
                robot.mouseMove((int) curX, (int) curY);
                // lock only once the gaze is still AND the gliding cursor has caught up with it
                boolean settled = Math.hypot(x - prevX, y - prevY) < SETTLE_PX && Math.hypot(x - curX, y - curY) < 2 * SETTLE_PX;
                still = settled ? still + 1 : 0;
                if (still >= SETTLE_FRAMES) { moving = false; still = 0; far = 0; }
            }
            prevX = x;
            prevY = y;
        }
    }

    /** One Euro filter: heavy smoothing while the signal is slow, light smoothing while it moves fast. */
    static class OneEuro {
        double x, dx;
        boolean init;

        double filter(double v, double dt) {
            if (!init) { init = true; x = v; return v; }
            dx += alpha(dt, 1.0) * ((v - x) / dt - dx);
            x += alpha(dt, MIN_CUTOFF + BETA * Math.abs(dx)) * (v - x);
            return x;
        }

        static double alpha(double dt, double cutoff) {
            return 1 / (1 + 1 / (2 * Math.PI * cutoff) / dt);
        }
    }

    /** Small always-on-top exit button (you can also eye-click it, or press Ctrl+C in the terminal). */
    static void quitWindow(int screenW) {
        JFrame q = new JFrame("EyeMouse");
        q.setAlwaysOnTop(true);
        q.setFocusableWindowState(false);
        q.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        JButton b = new JButton("Quit EyeMouse");
        b.addActionListener(e -> System.exit(0));
        q.add(b);
        q.pack();
        q.setLocation(screenW - q.getWidth(), 0);
        q.setVisible(true);
    }
}
