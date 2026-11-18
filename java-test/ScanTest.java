import java.nio.ByteBuffer;
import java.util.Random;

import vn.cfop.rubik.solver.ColorAssigner;
import vn.cfop.rubik.solver.Cube;
import vn.cfop.rubik.solver.GridSampler;

/**
 * Kiểm tra phần quét camera (không cần máy thật):
 * 1. GridSampler: lấy đúng 9 ô, đúng thứ tự, với mọi góc xoay 0/90/180/270.
 * 2. ColorAssigner: khối xáo trộn ngẫu nhiên, màu bị nhiễu + lệch sáng theo từng
 *    mặt + ánh sáng ấm, vẫn ra đúng 54 ô; kể cả với bộ sticker màu khác.
 *
 * Chạy:  javac -encoding UTF-8 -d out $(find ../android -name '*.java' -path '*solver*') ScanTest.java && java -cp out ScanTest
 */
public class ScanTest {
    static int failures = 0;

    static void check(boolean cond, String msg) {
        if (cond) {
            System.out.println("  OK " + msg);
        } else {
            System.out.println("  FAIL " + msg);
            failures++;
        }
    }

    static final int[][] PALETTE_A = {
            {235, 235, 235}, {185, 25, 35}, {20, 145, 70}, {235, 205, 30}, {240, 105, 15}, {15, 70, 185}};
    // Bộ sticker khác: đỏ sẫm, cam hơi đỏ, trắng ngả kem, vàng nhạt
    static final int[][] PALETTE_B = {
            {225, 220, 205}, {160, 20, 30}, {30, 160, 90}, {250, 225, 80}, {235, 85, 25}, {30, 90, 170}};

    static int clamp(double v) {
        return (int) Math.max(0, Math.min(255, Math.round(v)));
    }

    // ---- 1. GridSampler ----
    static void testSampler() {
        System.out.println("GridSampler");
        int uw = 480, uh = 640; // khung thẳng đứng 3:4
        int[][] cellColor = new int[9][3];
        Random rng = new Random(1);
        for (int k = 0; k < 9; k++) {
            cellColor[k] = new int[]{rng.nextInt(256), rng.nextInt(256), rng.nextInt(256)};
        }
        // Ảnh thẳng đứng: nền xám, 9 ô vuông màu đúng chỗ lưới.
        int[][][] up = new int[uh][uw][];
        for (int y = 0; y < uh; y++) {
            for (int x = 0; x < uw; x++) {
                up[y][x] = new int[]{90, 90, 90};
            }
        }
        float cell = GridSampler.GRID_FRACTION * uw / 3f;
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                int cx = Math.round(uw / 2f + (c - 1) * cell);
                int cy = Math.round(uh / 2f + (r - 1) * cell);
                int hs = (int) (cell * 0.4f);
                for (int y = cy - hs; y <= cy + hs; y++) {
                    for (int x = cx - hs; x <= cx + hs; x++) {
                        up[y][x] = cellColor[r * 3 + c];
                    }
                }
            }
        }
        for (int rot : new int[]{0, 90, 180, 270}) {
            // Tạo buffer cảm biến (chưa xoay) sao cho khi xoay `rot` độ theo chiều kim đồng hồ
            // thì ra ảnh thẳng đứng `up`.
            boolean swap = rot == 90 || rot == 270;
            int w = swap ? uh : uw;
            int h = swap ? uw : uh;
            int pix = 4;
            int stride = w * pix + 8; // có đệm cuối hàng, như máy thật
            byte[] data = new byte[stride * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    // vị trí của (x,y) sau khi xoay theo chiều kim đồng hồ rot độ
                    int xu, yu;
                    switch (rot) {
                        case 90: xu = h - 1 - y; yu = x; break;
                        case 180: xu = w - 1 - x; yu = h - 1 - y; break;
                        case 270: xu = y; yu = w - 1 - x; break;
                        default: xu = x; yu = y; break;
                    }
                    int[] col = up[yu][xu];
                    int off = y * stride + x * pix;
                    data[off] = (byte) col[0];
                    data[off + 1] = (byte) col[1];
                    data[off + 2] = (byte) col[2];
                    data[off + 3] = (byte) 255;
                }
            }
            int[] got = GridSampler.sample(ByteBuffer.wrap(data), w, h, stride, pix, rot);
            boolean ok = true;
            for (int k = 0; k < 9; k++) {
                for (int ch = 0; ch < 3; ch++) {
                    if (got[k * 3 + ch] != cellColor[k][ch]) ok = false;
                }
            }
            check(ok, "xoay " + rot + "°: 9 ô đúng màu, đúng thứ tự");
        }
    }

    // ---- 2. ColorAssigner ----
    static int[] fakeScan(int[] truth, int[][] palette, Random rng, double noise) {
        // Ánh sáng ấm hoặc lạnh chung + độ sáng riêng từng mặt (bóng đổ).
        double[] gain = {1 + (rng.nextDouble() - 0.5) * 0.2, 1, 1 + (rng.nextDouble() - 0.5) * 0.2};
        int[] rgb = new int[162];
        for (int face = 0; face < 6; face++) {
            double bright = 0.8 + rng.nextDouble() * 0.3;
            for (int k = 0; k < 9; k++) {
                int i = face * 9 + k;
                int[] base = palette[truth[i]];
                for (int ch = 0; ch < 3; ch++) {
                    rgb[i * 3 + ch] = clamp(base[ch] * bright * gain[ch] + rng.nextGaussian() * noise);
                }
            }
        }
        return rgb;
    }

    static void testAssigner() {
        System.out.println("ColorAssigner");
        Random rng = new Random(7);
        String[] names = {"bộ màu A", "bộ màu B"};
        int[][][] palettes = {PALETTE_A, PALETTE_B};
        for (int p = 0; p < 2; p++) {
            int perfect = 0;
            int trials = 300;
            int worstWrong = 0;
            for (int t = 0; t < trials; t++) {
                Cube cube = new Cube();
                java.util.List<String> moves = new java.util.ArrayList<>();
                String[] faces = {"U", "D", "R", "L", "F", "B"};
                String[] suf = {"", "'", "2"};
                for (int m = 0; m < 25; m++) {
                    moves.add(faces[rng.nextInt(6)] + suf[rng.nextInt(3)]);
                }
                cube.applySeq(moves);
                int[] truth = cube.s.clone();
                int[] got = ColorAssigner.assign(fakeScan(truth, palettes[p], rng, 6));
                int wrong = 0;
                int[] counts = new int[6];
                for (int i = 0; i < 54; i++) {
                    if (got[i] != truth[i]) wrong++;
                    counts[got[i]]++;
                }
                boolean nine = true;
                for (int c = 0; c < 6; c++) if (counts[c] != 9) nine = false;
                if (!nine) failures++;
                if (wrong == 0) perfect++;
                worstWrong = Math.max(worstWrong, wrong);
            }
            System.out.println("  " + names[p] + ": " + perfect + "/" + trials + " khối đúng hoàn toàn, tệ nhất sai " + worstWrong + " ô");
            check(perfect >= trials * 0.97, names[p] + ": >= 97% khối ra đúng hoàn toàn");
        }
        // Màu xem trước theo sticker điển hình
        boolean live = true;
        for (int c = 0; c < 6; c++) {
            int[] b = PALETTE_A[c];
            if (ColorAssigner.nearestCanonical(b[0], b[1], b[2]) != c) live = false;
            if (ColorAssigner.nearestCanonical(clamp(b[0] * 0.85), clamp(b[1] * 0.85), clamp(b[2] * 0.85)) != c) live = false;
        }
        check(live, "nearestCanonical nhận đúng 6 màu (cả khi tối đi 15%)");
    }

    public static void main(String[] args) {
        testSampler();
        testAssigner();
        System.out.println(failures == 0 ? "TẤT CẢ ĐẠT" : failures + " LỖI");
        if (failures != 0) System.exit(1);
    }
}
