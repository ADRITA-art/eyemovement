import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;

/** Fullscreen 4x4 calibration. Fits screen x/y as a ridge-regularised linear function of the gaze + head features. */
class Calibration {
    static final double[] GRID = {0.06, 0.35, 0.65, 0.94};
    static final int NF = 8;              // gaze/head features per frame; index NF of a frame is the eye openness (EAR)
    static final double SPREAD = 1.15;    // >1 overshoots a little so the screen edges and corners are reachable
    final double[] mean = new double[NF], std = new double[NF];
    double[] wx, wy;
    double earThr;                        // below this the eye counts as closed
    int screenW, screenH;
    private volatile double fx = -1, fy = -1;
    private volatile String msg = "";

    Calibration() throws Exception {
        JFrame f = new JFrame();
        f.setUndecorated(true);
        f.setAlwaysOnTop(true);
        f.setExtendedState(JFrame.MAXIMIZED_BOTH);
        JPanel p = new JPanel() {
            @Override protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                g.setColor(Color.WHITE);
                g.setFont(g.getFont().deriveFont(22f));
                g.drawString(msg, 40, 50);
                if (fx >= 0) {
                    int x = (int) (fx * getWidth()), y = (int) (fy * getHeight());
                    g.setColor(Color.RED);
                    g.fillOval(x - 14, y - 14, 28, 28);
                    g.setColor(Color.WHITE);
                    g.fillOval(x - 3, y - 3, 6, 6);   // small centre so the eye has one exact spot to fixate
                }
            }
        };
        p.setBackground(Color.BLACK);
        f.setContentPane(p);
        f.setVisible(true);
        Thread.sleep(500);
        screenW = p.getWidth();
        screenH = p.getHeight();

        msg = "Calibration: turn your head to point your nose at each red dot, and look at its centre.";
        p.repaint();
        Thread.sleep(3500);

        List<double[]> s = new ArrayList<>();   // NF features + EAR + target x, target y
        for (double y : GRID) for (double x : GRID) {
            fx = x; fy = y; msg = "";
            p.repaint();
            Thread.sleep(900);                  // let the eyes settle on the dot
            List<double[]> pt = new ArrayList<>();
            long end = System.currentTimeMillis() + 1200;
            int last = EyeMouse.frame;
            while (System.currentTimeMillis() < end) {
                Thread.sleep(5);
                double[] v = EyeMouse.latest;
                if (EyeMouse.frame == last || v == null) continue;
                last = EyeMouse.frame;
                double[] r = Arrays.copyOf(v, NF + 3);
                r[NF + 1] = x * screenW;
                r[NF + 2] = y * screenH;
                pt.add(r);
            }
            s.addAll(inliers(pt));
        }
        f.dispose();
        if (s.size() < 150) throw new IllegalStateException("Face not detected well enough during calibration (" + s.size() + " samples).");

        double[] ears = s.stream().mapToDouble(r -> r[NF]).toArray();
        double medEar = median(ears);
        earThr = 0.6 * medEar;
        s.removeIf(r -> r[NF] < 0.75 * medEar);  // drop blinks that happened during calibration

        int n = s.size();
        for (int j = 0; j < NF; j++) {
            final int c = j;
            mean[j] = s.stream().mapToDouble(r -> r[c]).average().orElse(0);
            std[j] = Math.max(1e-9, Math.sqrt(s.stream().mapToDouble(r -> (r[c] - mean[c]) * (r[c] - mean[c])).sum() / n));
        }
        double[][] a = new double[n][];
        double[] bx = new double[n], by = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = features(s.get(i));
            bx[i] = s.get(i)[NF + 1];
            by[i] = s.get(i)[NF + 2];
        }
        wx = ridge(a, bx);
        wy = ridge(a, by);
        stretch(wx, a, bx);
        stretch(wy, a, by);

        double se = 0;
        for (int i = 0; i < n; i++) {
            double[] m = map(s.get(i));
            se += Math.pow(m[0] - bx[i], 2) + Math.pow(m[1] - by[i], 2);
        }
        System.out.printf("Calibrated on %d samples, RMS error %.0f px (on the calibration points; real error is higher), blink threshold %.3f%n",
                n, Math.sqrt(se / n), earThr);
    }

    /**
     * Ridge + noisy inputs squeeze predictions toward the screen centre, so the cursor can't reach the edges.
     * Scale the non-bias weights so the predicted spread matches the dot spread (times SPREAD).
     */
    private static void stretch(double[] w, double[][] a, double[] target) {
        int n = a.length;
        double[] pred = new double[n];
        for (int i = 0; i < n; i++) for (int j = 0; j <= NF; j++) pred[i] += a[i][j] * w[j];
        double g = SPREAD * sd(target) / Math.max(1e-9, sd(pred));
        for (int j = 0; j < NF; j++) w[j] *= g;  // features are z-scored, so the bias w[NF] stays the centre
    }

    private static double sd(double[] v) {
        double m = Arrays.stream(v).average().orElse(0);
        return Math.sqrt(Arrays.stream(v).map(x -> (x - m) * (x - m)).sum() / v.length);
    }

    /** Drops samples whose eye features are far from the point's median (saccades, half-blinks). */
    private static List<double[]> inliers(List<double[]> pt) {
        List<double[]> keep = new ArrayList<>(pt);
        if (pt.size() < 8) return keep;
        for (int j = 0; j < 3; j++) {           // tx, ty, lid
            final int c = j;
            double[] col = pt.stream().mapToDouble(r -> r[c]).toArray();
            final double med = median(col);
            final double mad = Math.max(1e-6, 1.4826 * median(Arrays.stream(col).map(v -> Math.abs(v - med)).toArray()));
            keep.removeIf(r -> Math.abs(r[c] - med) > 3 * mad);
        }
        return keep;
    }

    private static double median(double[] a) {
        double[] b = a.clone();
        Arrays.sort(b);
        return b[b.length / 2];
    }

    private double[] features(double[] v) {
        double[] z = new double[NF + 1];
        for (int j = 0; j < NF; j++) z[j] = (v[j] - mean[j]) / std[j];
        z[NF] = 1;
        return z;
    }

    /** Screen position {x, y} for one frame's feature vector. */
    double[] map(double[] v) {
        double[] z = features(v);
        double x = 0, y = 0;
        for (int j = 0; j <= NF; j++) { x += z[j] * wx[j]; y += z[j] * wy[j]; }
        return new double[]{x, y};
    }

    /** Solves (AtA + lambda*I) w = At b by Gaussian elimination with partial pivoting. */
    private static double[] ridge(double[][] a, double[] b) {
        int k = NF + 1, n = a.length;
        double[][] m = new double[k][k + 1];
        for (int i = 0; i < k; i++) {
            for (int j = 0; j < k; j++) for (int r = 0; r < n; r++) m[i][j] += a[r][i] * a[r][j];
            for (int r = 0; r < n; r++) m[i][k] += a[r][i] * b[r];
            m[i][i] += 0.05 * n;               // shrinks weights so a head wobble cannot blow the mapping up
        }
        for (int c = 0; c < k; c++) {
            int piv = c;
            for (int r = c + 1; r < k; r++) if (Math.abs(m[r][c]) > Math.abs(m[piv][c])) piv = r;
            double[] t = m[c]; m[c] = m[piv]; m[piv] = t;
            for (int r = 0; r < k; r++) {
                if (r == c) continue;
                double q = m[r][c] / m[c][c];
                for (int j = c; j <= k; j++) m[r][j] -= q * m[c][j];
            }
        }
        double[] w = new double[k];
        for (int i = 0; i < k; i++) w[i] = m[i][k] / m[i][i];
        return w;
    }
}
