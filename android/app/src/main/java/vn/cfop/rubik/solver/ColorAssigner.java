package vn.cfop.rubik.solver;

import java.util.Arrays;

/**
 * Chuyển 54 màu RGB đọc từ camera thành 54 mã màu của khối (0..5).
 *
 * Thứ tự 54 ô giống {@link Cube}: U R F D L B, mỗi mặt 9 ô.
 * Mã màu: 0 trắng, 1 đỏ, 2 xanh lá, 3 vàng, 4 cam, 5 xanh dương.
 *
 * Cách làm: màu thật của 6 ô giữa (đã biết là màu nào) làm mẫu tham chiếu —
 * như vậy bù được ánh sáng và loại sticker của từng khối. Rồi gán 48 ô còn lại
 * vào 6 màu sao cho mỗi màu có đúng 8 ô (thuật toán Hungarian), nên không bao
 * giờ ra kết quả "sai số lượng màu".
 */
public final class ColorAssigner {

    private ColorAssigner() {}

    /** Màu sticker điển hình (sRGB), chỉ dùng để xem trước khi quét. */
    private static final int[][] CANON = {
            {235, 235, 235}, // 0 trắng
            {185, 25, 35},   // 1 đỏ
            {20, 145, 70},   // 2 xanh lá
            {235, 205, 30},  // 3 vàng
            {240, 105, 15},  // 4 cam
            {15, 70, 185},   // 5 xanh dương
    };
    private static final double[][] CANON_LAB = new double[6][];

    static {
        for (int c = 0; c < 6; c++) {
            CANON_LAB[c] = feature(CANON[c][0], CANON[c][1], CANON[c][2]);
        }
    }

    /** sRGB (0..255) -> CIE Lab (D65). */
    static double[] toLab(int r, int g, int b) {
        double rl = lin(r / 255.0), gl = lin(g / 255.0), bl = lin(b / 255.0);
        double x = (0.4124564 * rl + 0.3575761 * gl + 0.1804375 * bl) / 0.95047;
        double y = (0.2126729 * rl + 0.7151522 * gl + 0.0721750 * bl);
        double z = (0.0193339 * rl + 0.1191920 * gl + 0.9503041 * bl) / 1.08883;
        double fx = f(x), fy = f(y), fz = f(z);
        return new double[]{116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)};
    }

    private static double lin(double c) {
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }

    private static double f(double t) {
        return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16.0 / 116;
    }

    /**
     * Đặc trưng màu bất biến theo độ sáng: sắc độ rg (mỗi mặt bị bóng đổ khác nhau
     * nhưng tỉ lệ R:G:B gần như giữ nguyên) + độ sáng Lab (trọng số nhỏ, chỉ để
     * tách trắng khỏi vàng nhạt).
     */
    static double[] feature(int r, int g, int b) {
        double sum = Math.max(1, r + g + b);
        double[] lab = toLab(r, g, b);
        return new double[]{r / sum, g / sum, lab[0]};
    }

    private static double dist(double[] p, double[] q) {
        double dr = 300 * (p[0] - q[0]);
        double dg = 300 * (p[1] - q[1]);
        double dl = 0.35 * (p[2] - q[2]);
        return Math.sqrt(dr * dr + dg * dg + dl * dl);
    }

    /** Đoán nhanh một màu theo màu sticker điển hình (xem trước lúc quét). */
    public static int nearestCanonical(int r, int g, int b) {
        double[] lab = feature(r, g, b);
        int best = 0;
        double bestD = Double.MAX_VALUE;
        for (int c = 0; c < 6; c++) {
            double d = dist(lab, CANON_LAB[c]);
            if (d < bestD) {
                bestD = d;
                best = c;
            }
        }
        return best;
    }

    /**
     * @param rgb 54*3 giá trị: R,G,B của từng ô theo thứ tự U R F D L B.
     * @return 54 mã màu (0..5), mỗi màu đúng 9 ô, ô giữa đúng màu cố định.
     */
    public static int[] assign(int[] rgb) {
        if (rgb.length != 162) {
            throw new IllegalArgumentException("cần 54*3 giá trị");
        }
        double[][] lab = new double[54][];
        for (int i = 0; i < 54; i++) {
            lab[i] = feature(rgb[i * 3], rgb[i * 3 + 1], rgb[i * 3 + 2]);
        }
        // Mẫu tham chiếu của mỗi màu = ô giữa của mặt có màu đó.
        double[][] ref = new double[6][];
        for (int face = 0; face < 6; face++) {
            ref[Cube.SCHEME[face]] = lab[face * 9 + 4];
        }
        int[] stickers = new int[48];
        int n = 0;
        for (int i = 0; i < 54; i++) {
            if (i % 9 != 4) {
                stickers[n++] = i;
            }
        }
        // 48 ô x 48 chỗ (mỗi màu 8 chỗ).
        double[][] cost = new double[48][48];
        for (int a = 0; a < 48; a++) {
            for (int slot = 0; slot < 48; slot++) {
                cost[a][slot] = dist(lab[stickers[a]], ref[slot / 8]);
            }
        }
        int[] match = hungarian(cost);
        int[] out = new int[54];
        for (int face = 0; face < 6; face++) {
            out[face * 9 + 4] = Cube.SCHEME[face];
        }
        for (int a = 0; a < 48; a++) {
            out[stickers[a]] = match[a] / 8;
        }
        return out;
    }

    /** Bài toán gán tối thiểu chi phí (Hungarian, O(n^3)). Trả về cột của mỗi hàng. */
    static int[] hungarian(double[][] a) {
        int n = a.length;
        double[] u = new double[n + 1];
        double[] v = new double[n + 1];
        int[] p = new int[n + 1];
        int[] way = new int[n + 1];
        for (int i = 1; i <= n; i++) {
            p[0] = i;
            int j0 = 0;
            double[] minv = new double[n + 1];
            Arrays.fill(minv, Double.MAX_VALUE);
            boolean[] used = new boolean[n + 1];
            do {
                used[j0] = true;
                int i0 = p[j0];
                int j1 = 0;
                double delta = Double.MAX_VALUE;
                for (int j = 1; j <= n; j++) {
                    if (!used[j]) {
                        double cur = a[i0 - 1][j - 1] - u[i0] - v[j];
                        if (cur < minv[j]) {
                            minv[j] = cur;
                            way[j] = j0;
                        }
                        if (minv[j] < delta) {
                            delta = minv[j];
                            j1 = j;
                        }
                    }
                }
                for (int j = 0; j <= n; j++) {
                    if (used[j]) {
                        u[p[j]] += delta;
                        v[j] -= delta;
                    } else {
                        minv[j] -= delta;
                    }
                }
                j0 = j1;
            } while (p[j0] != 0);
            do {
                int j1 = way[j0];
                p[j0] = p[j1];
                j0 = j1;
            } while (j0 != 0);
        }
        int[] ans = new int[n];
        for (int j = 1; j <= n; j++) {
            ans[p[j] - 1] = j - 1;
        }
        return ans;
    }
}
