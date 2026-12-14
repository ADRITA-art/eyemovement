import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.*;

/**
 * Fullscreen 4x4 calibration. Takes one median sample per dot (noise-free inputs, so the fit is not
 * squeezed toward the centre) and fits screen x/y as a linear function of head pose + eye position.
 */
class Calibration {
    static final double[] GRID = {0.06, 0.35, 0.65, 0.94};
    static final int NF = 8;              // values per frame before the EAR; index NF of a frame is the eye openness
    static final int[] USE = {3, 4, 0, 2}; // yaw, pitch (steady head signals) + iris along eye, iris between lids
    static final int K = USE.length;
    static final int KF = K + 3;           // + yaw^2, pitch^2, yaw*pitch: head angle -> flat screen is curved at the edges
    final double[] mean = new double[K], std = new double[K];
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

        List<double[]> rows = new ArrayList<>();   // one median row per dot: NF features + EAR + target x, target y
        List<Double> ears = new ArrayList<>();
        for (double y : GRID) for (double x : GRID) {
            fx = x; fy = y; msg = "";
            p.repaint();
            Thread.sleep(900);                  // let head and eyes settle on the dot
            List<double[]> pt = new ArrayList<>();
            long end = System.currentTimeMillis() + 1500;
            int last = EyeMouse.frame;
            while (System.currentTimeMillis() < end) {
                Thread.sleep(5);
                double[] v = EyeMouse.latest;
                if (EyeMouse.frame == last || v == null) continue;
                last = EyeMouse.frame;
                pt.add(v);
                ears.add(v[NF]);
            }
            if (pt.size() < 8) continue;        // face lost at this dot: skip it
            double openEar = median(pt.stream().mapToDouble(r -> r[NF]).toArray());
            pt.removeIf(r -> r[NF] < 0.75 * openEar);   // drop blinks
            double[] row = new double[NF + 3];
            for (int j = 0; j <= NF; j++) {
                final int c = j;
                row[j] = median(pt.stream().mapToDouble(r -> r[c]).toArray());
            }
            row[NF + 1] = x * screenW;
            row[NF + 2] = y * screenH;
            rows.add(row);
        }
        f.dispose();
        if (rows.size() < 12) throw new IllegalStateException("Face lost at too many dots (" + rows.size() + "/16 usable). Improve lighting and retry.");

        earThr = 0.6 * median(ears.stream().mapToDouble(Double::doubleValue).toArray());

        int n = rows.size();
        for (int j = 0; j < K; j++) {
            final int c = USE[j], jj = j;
            mean[j] = rows.stream().mapToDouble(r -> r[c]).average().orElse(0);
            std[j] = Math.max(1e-9, Math.sqrt(rows.stream().mapToDouble(r -> (r[c] - mean[jj]) * (r[c] - mean[jj])).sum() / n));
        }
        double[][] a = new double[n][];
        double[] bx = new double[n], by = new double[n];
        for (int i = 0; i < n; i++) {
            a[i] = features(rows.get(i));
            bx[i] = rows.get(i)[NF + 1];
            by[i] = rows.get(i)[NF + 2];
        }
        wx = ridge(a, bx);
        wy = ridge(a, by);

        double se = 0;
        for (int i = 0; i < n; i++) {
            double[] m = map(rows.get(i));
            se += Math.pow(m[0] - bx[i], 2) + Math.pow(m[1] - by[i], 2);
        }
        System.out.printf("Calibrated on %d dots, RMS error %.0f px, blink threshold %.3f%n", n, Math.sqrt(se / n), earThr);
    }

    private static double median(double[] a) {
        double[] b = a.clone();
        Arrays.sort(b);
        return b[b.length / 2];
    }

    private double[] features(double[] v) {
        double[] z = new double[KF + 1];
        for (int j = 0; j < K; j++) z[j] = (v[USE[j]] - mean[j]) / std[j];
        z[K] = z[0] * z[0];
        z[K + 1] = z[1] * z[1];
        z[K + 2] = z[0] * z[1];
        z[KF] = 1;
        return z;
    }

    /** Screen position {x, y} for one frame. */
    double[] map(double[] v) {
        double[] z = features(v);
        double x = 0, y = 0;
        for (int j = 0; j <= KF; j++) { x += z[j] * wx[j]; y += z[j] * wy[j]; }
        return new double[]{x, y};
    }

    /** Solves (AtA + lambda*I) w = At b by Gaussian elimination with partial pivoting. */
    private static double[] ridge(double[][] a, double[] b) {
        int k = KF + 1, n = a.length;
        double[][] m = new double[k][k + 1];
        for (int i = 0; i < k; i++) {
            for (int j = 0; j < k; j++) for (int r = 0; r < n; r++) m[i][j] += a[r][i] * a[r][j];
            for (int r = 0; r < n; r++) m[i][k] += a[r][i] * b[r];
            if (i < KF) m[i][i] += 0.3;         // small: keeps 8 weights from overfitting 16 dots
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
