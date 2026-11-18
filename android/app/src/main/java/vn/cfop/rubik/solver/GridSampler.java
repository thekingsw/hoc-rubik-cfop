package vn.cfop.rubik.solver;

import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * Lấy màu 9 ô của một mặt từ khung hình camera (RGBA_8888).
 *
 * Lưới 3x3 nằm giữa khung hình đã xoay thẳng đứng, rộng {@link #GRID_FRACTION}
 * chiều rộng khung. Mỗi ô lấy trung vị màu của một mảnh nhỏ ở giữa ô.
 * Buffer của camera chưa xoay, nên toạ độ được quy đổi theo rotationDegrees.
 */
public final class GridSampler {

    private GridSampler() {}

    /** Cạnh lưới so với chiều rộng khung hình (đã xoay thẳng). */
    public static final float GRID_FRACTION = 0.62f;
    /** Nửa cạnh mảnh lấy mẫu so với cạnh một ô. */
    public static final float PATCH_FRACTION = 0.16f;

    /**
     * @return 27 số: R,G,B của 9 ô, thứ tự hàng trước cột sau, nhìn từ phía người cầm máy.
     */
    public static int[] sample(ByteBuffer buf, int w, int h, int rowStride,
                               int pixelStride, int rotationDegrees) {
        int rot = ((rotationDegrees % 360) + 360) % 360;
        boolean swap = rot == 90 || rot == 270;
        int uw = swap ? h : w;
        int uh = swap ? w : h;
        float cell = GRID_FRACTION * uw / 3f;
        int half = Math.max(2, Math.round(cell * PATCH_FRACTION));
        int cap = (half + 1) * (half + 1) * 4;
        int[] rs = new int[cap];
        int[] gs = new int[cap];
        int[] bs = new int[cap];
        int[] out = new int[27];
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                int cx = Math.round(uw / 2f + (c - 1) * cell);
                int cy = Math.round(uh / 2f + (r - 1) * cell);
                int n = 0;
                for (int dy = -half; dy <= half; dy += 2) {
                    for (int dx = -half; dx <= half; dx += 2) {
                        int xu = Math.min(uw - 1, Math.max(0, cx + dx));
                        int yu = Math.min(uh - 1, Math.max(0, cy + dy));
                        int x;
                        int y;
                        switch (rot) {
                            case 90:
                                x = yu;
                                y = h - 1 - xu;
                                break;
                            case 180:
                                x = w - 1 - xu;
                                y = h - 1 - yu;
                                break;
                            case 270:
                                x = w - 1 - yu;
                                y = xu;
                                break;
                            default:
                                x = xu;
                                y = yu;
                                break;
                        }
                        int off = y * rowStride + x * pixelStride;
                        rs[n] = buf.get(off) & 0xFF;
                        gs[n] = buf.get(off + 1) & 0xFF;
                        bs[n] = buf.get(off + 2) & 0xFF;
                        n++;
                    }
                }
                int k = (r * 3 + c) * 3;
                out[k] = median(rs, n);
                out[k + 1] = median(gs, n);
                out[k + 2] = median(bs, n);
            }
        }
        return out;
    }

    static int median(int[] a, int n) {
        Arrays.sort(a, 0, n);
        return a[n / 2];
    }
}
