package io.github.quan0505.daednext;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Pure-Java ISO/IEC 18004 QR Code decoder (Versions 1-40, EC levels L/M/Q/H).
 * Supports adaptive local binarization, perspective transform, inverted QRs,
 * Reed-Solomon GF(256) error correction, and Numeric/Alphanumeric/Byte/ECI UTF-8 modes.
 * Zero external or Android dependencies so it runs directly in JVM tests and Android builds.
 */
final class QrCodeDecoder {
    private QrCodeDecoder() {}

    /** Decode from an 8-bit grayscale luminance buffer (row-major, length >= width * height). */
    static String decodeLuminance(byte[] luma, int width, int height) {
        if (luma == null || width < 21 || height < 21 || luma.length < width * height) return null;
        // Try normal polarity first, then inverted polarity (dark-mode screen QRs).
        BitMatrix normal = hybridBinarize(luma, width, height, false);
        String result = decodeBitMatrix(normal);
        if (result != null) return result;

        BitMatrix globalNormal = globalBinarize(luma, width, height, false);
        result = decodeBitMatrix(globalNormal);
        if (result != null) return result;

        BitMatrix inverted = hybridBinarize(luma, width, height, true);
        return decodeBitMatrix(inverted);
    }

    /** Decode from an ARGB_8888 pixel array (e.g. Android Bitmap.getPixels). */
    static String decodeArgb(int[] argb, int width, int height) {
        if (argb == null || width < 21 || height < 21 || argb.length < width * height) return null;
        byte[] luma = new byte[width * height];
        for (int i = 0; i < luma.length; i++) {
            int p = argb[i];
            int r = (p >> 16) & 0xFF;
            int g = (p >> 8) & 0xFF;
            int b = p & 0xFF;
            luma[i] = (byte) ((r * 306 + g * 601 + b * 117) >> 10);
        }
        String direct = decodeLuminance(luma, width, height);
        if (direct != null) return direct;

        // Multi-scale fallback for screenshots where QR occupies a small or very large area.
        if (Math.max(width, height) > 720) {
            int sw = width / 2, sh = height / 2;
            byte[] half = downsample2x(luma, width, height, sw, sh);
            String res = decodeLuminance(half, sw, sh);
            if (res != null) return res;
        }
        return null;
    }

    private static byte[] downsample2x(byte[] src, int w, int h, int dw, int dh) {
        byte[] dst = new byte[dw * dh];
        for (int y = 0; y < dh; y++) {
            int sy = y * 2;
            int r0 = sy * w;
            int r1 = Math.min(sy + 1, h - 1) * w;
            int dr = y * dw;
            for (int x = 0; x < dw; x++) {
                int sx = x * 2;
                int sx1 = Math.min(sx + 1, w - 1);
                int sum = (src[r0 + sx] & 0xFF) + (src[r0 + sx1] & 0xFF)
                        + (src[r1 + sx] & 0xFF) + (src[r1 + sx1] & 0xFF);
                dst[dr + x] = (byte) (sum >> 2);
            }
        }
        return dst;
    }

    // ==================== BitMatrix ====================

    static final class BitMatrix {
        final int width;
        final int height;
        private final boolean[] bits;

        BitMatrix(int width, int height) {
            this.width = width;
            this.height = height;
            this.bits = new boolean[width * height];
        }

        boolean get(int x, int y) {
            if (x < 0 || y < 0 || x >= width || y >= height) return false;
            return bits[y * width + x];
        }

        void set(int x, int y) {
            bits[y * width + x] = true;
        }

        void set(int x, int y, boolean v) {
            bits[y * width + x] = v;
        }

        void setRegion(int left, int top, int w, int h) {
            int right = Math.min(width, left + w);
            int bottom = Math.min(height, top + h);
            for (int y = Math.max(0, top); y < bottom; y++) {
                int row = y * width;
                for (int x = Math.max(0, left); x < right; x++) bits[row + x] = true;
            }
        }
    }

    // ==================== Binarization ====================

    private static BitMatrix globalBinarize(byte[] luma, int width, int height, boolean invert) {
        int[] hist = new int[256];
        for (int i = 0; i < width * height; i++) hist[luma[i] & 0xFF]++;
        // Otsu threshold
        long total = (long) width * height;
        long sum = 0;
        for (int i = 0; i < 256; i++) sum += (long) i * hist[i];
        long sumB = 0, wB = 0;
        double maxVar = -1;
        int threshold = 128;
        for (int t = 0; t < 256; t++) {
            wB += hist[t];
            if (wB == 0) continue;
            long wF = total - wB;
            if (wF == 0) break;
            sumB += (long) t * hist[t];
            double mB = (double) sumB / wB;
            double mF = (double) (sum - sumB) / wF;
            double diff = mB - mF;
            double var = (double) wB * wF * diff * diff;
            if (var > maxVar) {
                maxVar = var;
                threshold = t;
            }
        }
        BitMatrix matrix = new BitMatrix(width, height);
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                int v = luma[row + x] & 0xFF;
                boolean dark = invert ? (v > threshold) : (v <= threshold);
                if (dark) matrix.set(x, y);
            }
        }
        return matrix;
    }

    private static BitMatrix hybridBinarize(byte[] luma, int width, int height, boolean invert) {
        final int blockSize = 8;
        int subW = (width + blockSize - 1) >> 3;
        int subH = (height + blockSize - 1) >> 3;
        int[][] blackPoints = new int[subH][subW];

        for (int y = 0; y < subH; y++) {
            int yOffset = Math.min(y << 3, height - blockSize);
            for (int x = 0; x < subW; x++) {
                int xOffset = Math.min(x << 3, width - blockSize);
                int sum = 0, min = 255, max = 0;
                for (int yy = 0; yy < blockSize; yy++) {
                    int row = (yOffset + yy) * width + xOffset;
                    for (int xx = 0; xx < blockSize; xx++) {
                        int p = luma[row + xx] & 0xFF;
                        sum += p;
                        if (p < min) min = p;
                        if (p > max) max = p;
                    }
                }
                int average = sum >> 6;
                if (max - min <= 24) {
                    average = min / 2;
                    if (y > 0 && x > 0) {
                        int neighbor = (blackPoints[y - 1][x] + 2 * blackPoints[y][x - 1] + blackPoints[y - 1][x - 1]) / 4;
                        if (min < neighbor) average = neighbor;
                    }
                }
                blackPoints[y][x] = average;
            }
        }

        BitMatrix matrix = new BitMatrix(width, height);
        for (int y = 0; y < subH; y++) {
            int yOffset = Math.min(y << 3, height - blockSize);
            int top = Math.max(2, Math.min(y, subH - 3));
            for (int x = 0; x < subW; x++) {
                int xOffset = Math.min(x << 3, width - blockSize);
                int left = Math.max(2, Math.min(x, subW - 3));
                int sum = 0;
                for (int z = -2; z <= 2; z++) {
                    int[] row = blackPoints[top + z];
                    sum += row[left - 2] + row[left - 1] + row[left] + row[left + 1] + row[left + 2];
                }
                int threshold = sum / 25;
                for (int yy = 0; yy < blockSize; yy++) {
                    int py = yOffset + yy;
                    int r = py * width + xOffset;
                    for (int xx = 0; xx < blockSize; xx++) {
                        int v = luma[r + xx] & 0xFF;
                        boolean dark = invert ? (v > threshold) : (v <= threshold);
                        if (dark) matrix.set(xOffset + xx, py);
                    }
                }
            }
        }
        return matrix;
    }

    // ==================== Detection & Perspective Sampling ====================

    static String decodeBitMatrix(BitMatrix image) {
        // Fast path: if the image itself is already a clean exact module matrix (for tests)
        if (image.width == image.height && image.width >= 21 && (image.width - 17) % 4 == 0) {
            String direct = decodeSampledGrid(image);
            if (direct != null) return direct;
        }

        List<Finder> finders = findFinderPatterns(image);
        if (finders.size() < 3) return null;

        // Try top combinations of 3 finder patterns ranked by geometric consistency.
        List<Finder[]> triples = selectBestTriples(finders);
        for (Finder[] triple : triples) {
            Finder[] ordered = orderBestPatterns(triple[0], triple[1], triple[2]);
            String decoded = tryDecodeFromFinders(image, ordered[0], ordered[1], ordered[2]);
            if (decoded != null) return decoded;
        }
        return null;
    }

    private static final class Finder {
        float x, y, moduleSize;
        int count;
        Finder(float x, float y, float moduleSize, int count) {
            this.x = x; this.y = y; this.moduleSize = moduleSize; this.count = count;
        }
        boolean aboutEquals(float size, float cy, float cx) {
            if (Math.abs(cy - y) <= size && Math.abs(cx - x) <= size) {
                float diff = Math.abs(size - moduleSize);
                return diff <= 1.0f || diff <= moduleSize;
            }
            return false;
        }
        void combine(float cy, float cx, float size) {
            int combined = count + 1;
            x = (count * x + cx) / combined;
            y = (count * y + cy) / combined;
            moduleSize = (count * moduleSize + size) / combined;
            count = combined;
        }
    }

    private static List<Finder> findFinderPatterns(BitMatrix image) {
        List<Finder> possible = new ArrayList<>();
        int maxI = image.height;
        int maxJ = image.width;
        int iSkip = Math.max(1, (3 * maxI) / (4 * 97));
        if (maxI < 300) iSkip = 1;
        else if (iSkip > 3) iSkip = 3;

        int[] stateCount = new int[5];
        for (int i = iSkip - 1; i < maxI; i += iSkip) {
            Arrays.fill(stateCount, 0);
            int currentState = 0;
            for (int j = 0; j < maxJ; j++) {
                if (image.get(j, i)) {
                    if ((currentState & 1) == 1) currentState++;
                    stateCount[currentState]++;
                } else {
                    if ((currentState & 1) == 0) {
                        if (currentState == 4) {
                            if (foundPatternCross(stateCount)) {
                                handlePossibleCenter(image, possible, stateCount, i, j);
                                currentState = 0;
                                Arrays.fill(stateCount, 0);
                            } else {
                                shiftCounts2(stateCount);
                                currentState = 3;
                            }
                        } else {
                            stateCount[++currentState]++;
                        }
                    } else {
                        stateCount[currentState]++;
                    }
                }
            }
            if (foundPatternCross(stateCount)) {
                handlePossibleCenter(image, possible, stateCount, i, maxJ);
            }
        }
        return possible;
    }

    private static void shiftCounts2(int[] s) {
        s[0] = s[2]; s[1] = s[3]; s[2] = s[4]; s[3] = 1; s[4] = 0;
    }

    private static boolean foundPatternCross(int[] s) {
        int total = 0;
        for (int i = 0; i < 5; i++) {
            if (s[i] == 0) return false;
            total += s[i];
        }
        if (total < 7) return false;
        float moduleSize = total / 7.0f;
        float maxVar = moduleSize / 2.0f;
        return Math.abs(moduleSize - s[0]) < maxVar
                && Math.abs(moduleSize - s[1]) < maxVar
                && Math.abs(3.0f * moduleSize - s[2]) < 3.0f * maxVar
                && Math.abs(moduleSize - s[3]) < maxVar
                && Math.abs(moduleSize - s[4]) < maxVar;
    }

    private static boolean foundPatternDiagonal(int[] s) {
        int total = 0;
        for (int i = 0; i < 5; i++) {
            if (s[i] == 0) return false;
            total += s[i];
        }
        if (total < 7) return false;
        float moduleSize = total / 7.0f;
        float maxVar = moduleSize / 1.333f;
        return Math.abs(moduleSize - s[0]) < maxVar
                && Math.abs(moduleSize - s[1]) < maxVar
                && Math.abs(3.0f * moduleSize - s[2]) < 3.0f * maxVar
                && Math.abs(moduleSize - s[3]) < maxVar
                && Math.abs(moduleSize - s[4]) < maxVar;
    }

    private static float centerFromEnd(int[] s, int end) {
        return (end - s[4] - s[3]) - s[2] / 2.0f;
    }

    private static void handlePossibleCenter(BitMatrix image, List<Finder> possible, int[] stateCount, int i, int j) {
        int total = stateCount[0] + stateCount[1] + stateCount[2] + stateCount[3] + stateCount[4];
        float centerJ = centerFromEnd(stateCount, j);
        float centerI = crossCheckVertical(image, i, (int) centerJ, stateCount[2], total);
        if (Float.isNaN(centerI)) return;
        centerJ = crossCheckHorizontal(image, (int) centerJ, (int) centerI, stateCount[2], total);
        if (Float.isNaN(centerJ)) return;
        if (!crossCheckDiagonal(image, (int) centerI, (int) centerJ)) return;

        float estimatedModuleSize = total / 7.0f;
        for (Finder f : possible) {
            if (f.aboutEquals(estimatedModuleSize, centerI, centerJ)) {
                f.combine(centerI, centerJ, estimatedModuleSize);
                return;
            }
        }
        possible.add(new Finder(centerJ, centerI, estimatedModuleSize, 1));
    }

    private static float crossCheckVertical(BitMatrix image, int startI, int centerJ, int maxCount, int originalTotal) {
        int maxI = image.height;
        int[] s = new int[5];
        int i = startI;
        while (i >= 0 && image.get(centerJ, i)) { s[2]++; i--; }
        if (i < 0) return Float.NaN;
        while (i >= 0 && !image.get(centerJ, i) && s[1] <= maxCount) { s[1]++; i--; }
        if (i < 0 || s[1] > maxCount) return Float.NaN;
        while (i >= 0 && image.get(centerJ, i) && s[0] <= maxCount) { s[0]++; i--; }
        if (s[0] > maxCount) return Float.NaN;

        i = startI + 1;
        while (i < maxI && image.get(centerJ, i)) { s[2]++; i++; }
        if (i == maxI) return Float.NaN;
        while (i < maxI && !image.get(centerJ, i) && s[3] < maxCount) { s[3]++; i++; }
        if (i == maxI || s[3] >= maxCount) return Float.NaN;
        while (i < maxI && image.get(centerJ, i) && s[4] < maxCount) { s[4]++; i++; }
        if (s[4] >= maxCount) return Float.NaN;

        int total = s[0] + s[1] + s[2] + s[3] + s[4];
        if (5 * Math.abs(total - originalTotal) >= 2 * originalTotal) return Float.NaN;
        return foundPatternCross(s) ? centerFromEnd(s, i) : Float.NaN;
    }

    private static float crossCheckHorizontal(BitMatrix image, int startJ, int centerI, int maxCount, int originalTotal) {
        int maxJ = image.width;
        int[] s = new int[5];
        int j = startJ;
        while (j >= 0 && image.get(j, centerI)) { s[2]++; j--; }
        if (j < 0) return Float.NaN;
        while (j >= 0 && !image.get(j, centerI) && s[1] <= maxCount) { s[1]++; j--; }
        if (j < 0 || s[1] > maxCount) return Float.NaN;
        while (j >= 0 && image.get(j, centerI) && s[0] <= maxCount) { s[0]++; j--; }
        if (s[0] > maxCount) return Float.NaN;

        j = startJ + 1;
        while (j < maxJ && image.get(j, centerI)) { s[2]++; j++; }
        if (j == maxJ) return Float.NaN;
        while (j < maxJ && !image.get(j, centerI) && s[3] < maxCount) { s[3]++; j++; }
        if (j == maxJ || s[3] >= maxCount) return Float.NaN;
        while (j < maxJ && image.get(j, centerI) && s[4] < maxCount) { s[4]++; j++; }
        if (s[4] >= maxCount) return Float.NaN;

        int total = s[0] + s[1] + s[2] + s[3] + s[4];
        if (5 * Math.abs(total - originalTotal) >= originalTotal) return Float.NaN;
        return foundPatternCross(s) ? centerFromEnd(s, j) : Float.NaN;
    }

    private static boolean crossCheckDiagonal(BitMatrix image, int centerI, int centerJ) {
        int[] s = new int[5];
        int i = 0;
        while (centerI >= i && centerJ >= i && image.get(centerJ - i, centerI - i)) { s[2]++; i++; }
        if (s[2] == 0) return false;
        while (centerI >= i && centerJ >= i && !image.get(centerJ - i, centerI - i)) { s[1]++; i++; }
        if (s[1] == 0) return false;
        while (centerI >= i && centerJ >= i && image.get(centerJ - i, centerI - i)) { s[0]++; i++; }
        if (s[0] == 0) return false;

        int maxI = image.height, maxJ = image.width;
        i = 1;
        while (centerI + i < maxI && centerJ + i < maxJ && image.get(centerJ + i, centerI + i)) { s[2]++; i++; }
        while (centerI + i < maxI && centerJ + i < maxJ && !image.get(centerJ + i, centerI + i)) { s[3]++; i++; }
        if (s[3] == 0) return false;
        while (centerI + i < maxI && centerJ + i < maxJ && image.get(centerJ + i, centerI + i)) { s[4]++; i++; }
        if (s[4] == 0) return false;
        return foundPatternDiagonal(s);
    }

    private static List<Finder[]> selectBestTriples(List<Finder> finders) {
        // Keep up to top 12 candidates by hit count.
        List<Finder> top = new ArrayList<>(finders);
        top.sort((a, b) -> Integer.compare(b.count, a.count));
        if (top.size() > 12) top = top.subList(0, 12);

        final class Scored {
            final Finder[] t;
            final double score;
            Scored(Finder[] t, double score) { this.t = t; this.score = score; }
        }
        List<Scored> scored = new ArrayList<>();
        int n = top.size();
        for (int a = 0; a < n; a++) {
            for (int b = a + 1; b < n; b++) {
                for (int c = b + 1; c < n; c++) {
                    Finder fa = top.get(a), fb = top.get(b), fc = top.get(c);
                    float maxM = Math.max(fa.moduleSize, Math.max(fb.moduleSize, fc.moduleSize));
                    float minM = Math.min(fa.moduleSize, Math.min(fb.moduleSize, fc.moduleSize));
                    if (maxM > minM * 1.6f) continue;

                    double d0 = dist(fa, fb), d1 = dist(fb, fc), d2 = dist(fa, fc);
                    double[] ds = {d0, d1, d2};
                    Arrays.sort(ds);
                    if (ds[0] < minM * 10.0) continue;
                    // Right isosceles triangle check: legs similar and hypotenuse ~ sqrt(2)*leg
                    double legRatio = ds[1] / ds[0];
                    double hypRatio = ds[2] / (ds[0] * Math.sqrt(2.0));
                    if (legRatio > 1.35 || hypRatio < 0.72 || hypRatio > 1.35) continue;
                    double geomErr = Math.abs(legRatio - 1.0) + Math.abs(hypRatio - 1.0)
                            + Math.abs((maxM - minM) / minM) * 0.5;
                    scored.add(new Scored(new Finder[]{fa, fb, fc}, geomErr - (fa.count + fb.count + fc.count) * 0.002));
                }
            }
        }
        scored.sort(Comparator.comparingDouble(s -> s.score));
        List<Finder[]> out = new ArrayList<>();
        for (int i = 0; i < Math.min(8, scored.size()); i++) out.add(scored.get(i).t);
        return out;
    }

    private static double dist(Finder a, Finder b) {
        double dx = a.x - b.x, dy = a.y - b.y;
        return Math.hypot(dx, dy);
    }

    /** Returns [bottomLeft, topLeft, topRight]. */
    private static Finder[] orderBestPatterns(Finder p0, Finder p1, Finder p2) {
        double d01 = dist(p0, p1), d12 = dist(p1, p2), d02 = dist(p0, p2);
        Finder pointA, pointB, pointC;
        if (d12 >= d01 && d12 >= d02) { pointB = p0; pointA = p1; pointC = p2; }
        else if (d02 >= d12 && d02 >= d01) { pointB = p1; pointA = p0; pointC = p2; }
        else { pointB = p2; pointA = p0; pointC = p1; }
        // Cross product (pointC - pointB) x (pointA - pointB)
        float cross = (pointC.x - pointB.x) * (pointA.y - pointB.y) - (pointC.y - pointB.y) * (pointA.x - pointB.x);
        if (cross < 0) {
            Finder tmp = pointA; pointA = pointC; pointC = tmp;
        }
        return new Finder[]{pointA, pointB, pointC};
    }

    private static String tryDecodeFromFinders(BitMatrix image, Finder bottomLeft, Finder topLeft, Finder topRight) {
        float moduleSize = calculateModuleSize(image, topLeft, topRight, bottomLeft);
        if (moduleSize < 1.0f) return null;

        int baseDim = computeDimension(topLeft, topRight, bottomLeft, moduleSize);
        if (baseDim < 21 || baseDim > 177) return null;

        // Try computed dimension first, then ±4 in case of perspective foreshortening.
        int[] dimCandidates = {baseDim, baseDim + 4, baseDim - 4};
        for (int dim : dimCandidates) {
            if (dim < 21 || dim > 177 || (dim - 17) % 4 != 0) continue;
            int version = (dim - 17) / 4;
            float[] alignment = null;
            if (version >= 2) {
                float bottomRightX = topRight.x - topLeft.x + bottomLeft.x;
                float bottomRightY = topRight.y - topLeft.y + bottomLeft.y;
                float correction = 1.0f - 3.0f / (dim - 7);
                int estX = (int) (topLeft.x + correction * (bottomRightX - topLeft.x));
                int estY = (int) (topLeft.y + correction * (bottomRightY - topLeft.y));
                for (int r = 4; r <= 16; r <<= 1) {
                    alignment = findAlignmentInRegion(image, moduleSize, estX, estY, r);
                    if (alignment != null) break;
                }
            }
            PerspectiveTransform tx = createTransform(topLeft, topRight, bottomLeft, alignment, dim);
            BitMatrix grid = sampleGrid(image, dim, tx);
            String res = decodeSampledGrid(grid);
            if (res != null) return res;
            // Retry without alignment in case a noisy dot was mistaken for alignment
            if (alignment != null) {
                PerspectiveTransform tx2 = createTransform(topLeft, topRight, bottomLeft, null, dim);
                BitMatrix grid2 = sampleGrid(image, dim, tx2);
                res = decodeSampledGrid(grid2);
                if (res != null) return res;
            }
        }
        return null;
    }

    private static float calculateModuleSize(BitMatrix image, Finder topLeft, Finder topRight, Finder bottomLeft) {
        float s1 = sizeOfBlackWhiteBlackRunBothWays(image, (int) topLeft.x, (int) topLeft.y, (int) topRight.x, (int) topRight.y) / 7.0f;
        float s2 = sizeOfBlackWhiteBlackRunBothWays(image, (int) topLeft.x, (int) topLeft.y, (int) bottomLeft.x, (int) bottomLeft.y) / 7.0f;
        float avgFinder = (topLeft.moduleSize + topRight.moduleSize + bottomLeft.moduleSize) / 3.0f;
        float est = (s1 + s2) / 2.0f;
        if (est < 1.0f || Math.abs(est - avgFinder) > avgFinder * 0.5f) return avgFinder;
        return (est + avgFinder) / 2.0f;
    }

    private static float sizeOfBlackWhiteBlackRunBothWays(BitMatrix image, int fromX, int fromY, int toX, int toY) {
        float result = sizeOfBlackWhiteBlackRun(image, fromX, fromY, toX, toY);
        float scale = 1.0f;
        int otherToX = fromX - (toX - fromX);
        if (otherToX < 0) { scale = (float) fromX / (fromX - otherToX); otherToX = 0; }
        else if (otherToX >= image.width) { scale = (float) (image.width - 1 - fromX) / (otherToX - fromX); otherToX = image.width - 1; }
        int otherToY = (int) (fromY - (toY - fromY) * scale);
        scale = 1.0f;
        if (otherToY < 0) { scale = (float) fromY / (fromY - otherToY); otherToY = 0; }
        else if (otherToY >= image.height) { scale = (float) (image.height - 1 - fromY) / (otherToY - fromY); otherToY = image.height - 1; }
        otherToX = (int) (fromX + (otherToX - fromX) * scale);
        result += sizeOfBlackWhiteBlackRun(image, fromX, fromY, otherToX, otherToY);
        return result - 1.0f;
    }

    private static float sizeOfBlackWhiteBlackRun(BitMatrix image, int fromX, int fromY, int toX, int toY) {
        boolean steep = Math.abs(toY - fromY) > Math.abs(toX - fromX);
        if (steep) { int t = fromX; fromX = fromY; fromY = t; t = toX; toX = toY; toY = t; }
        int dx = Math.abs(toX - fromX), dy = Math.abs(toY - fromY);
        int error = -dx / 2;
        int xstep = fromX < toX ? 1 : -1, ystep = fromY < toY ? 1 : -1;
        int state = 0;
        int xLimit = toX + xstep;
        for (int x = fromX, y = fromY; x != xLimit; x += xstep) {
            int realX = steep ? y : x;
            int realY = steep ? x : y;
            if ((state == 1) == image.get(realX, realY)) {
                if (state == 2) return (float) Math.hypot(x - fromX, y - fromY);
                state++;
            }
            error += dy;
            if (error > 0) {
                if (y == toY) break;
                y += ystep;
                error -= dx;
            }
        }
        return (float) Math.hypot(toX + xstep - fromX, toY - fromY);
    }

    private static int computeDimension(Finder topLeft, Finder topRight, Finder bottomLeft, float moduleSize) {
        int tltr = Math.round((float) dist(topLeft, topRight) / moduleSize);
        int tlbl = Math.round((float) dist(topLeft, bottomLeft) / moduleSize);
        int dim = ((tltr + tlbl) / 2) + 7;
        switch (dim & 0x03) {
            case 0: dim++; break;
            case 2: dim--; break;
            case 3: dim -= 2; break;
            default: break;
        }
        return dim;
    }

    private static float[] findAlignmentInRegion(BitMatrix image, float moduleSize, int estX, int estY, float allowance) {
        int allowancePx = (int) (allowance * moduleSize);
        int left = Math.max(0, estX - allowancePx);
        int right = Math.min(image.width - 1, estX + allowancePx);
        int top = Math.max(0, estY - allowancePx);
        int bottom = Math.min(image.height - 1, estY + allowancePx);
        if (right - left < moduleSize * 3 || bottom - top < moduleSize * 3) return null;

        int midY = top + (bottom - top) / 2;
        int[] s = new int[3];
        for (int iGen = 0; iGen < bottom - top; iGen++) {
            int i = midY + ((iGen & 1) == 0 ? (iGen + 1) / 2 : -((iGen + 1) / 2));
            Arrays.fill(s, 0);
            int j = left;
            while (j < right && !image.get(j, i)) j++;
            int currentState = 0;
            while (j < right) {
                if (image.get(j, i)) {
                    if (currentState == 1) s[1]++;
                    else if (currentState == 2) {
                        if (foundAlignmentCross(s, moduleSize)) {
                            float[] found = crossCheckAlignmentVertical(image, i, (int) ((j - s[2]) - s[1] / 2.0f), s[1] * 2, s[0] + s[1] + s[2], moduleSize);
                            if (found != null) return found;
                        }
                        s[0] = s[2]; s[1] = 1; s[2] = 0; currentState = 1;
                    } else {
                        s[++currentState]++;
                    }
                } else {
                    if (currentState == 1) currentState++;
                    s[currentState]++;
                }
                j++;
            }
            if (foundAlignmentCross(s, moduleSize)) {
                float[] found = crossCheckAlignmentVertical(image, i, (int) ((right - s[2]) - s[1] / 2.0f), s[1] * 2, s[0] + s[1] + s[2], moduleSize);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static boolean foundAlignmentCross(int[] s, float moduleSize) {
        float maxVar = moduleSize / 2.0f;
        for (int i = 0; i < 3; i++) {
            if (Math.abs(moduleSize - s[i]) >= maxVar) return false;
        }
        return true;
    }

    private static float[] crossCheckAlignmentVertical(BitMatrix image, int startI, int centerJ, int maxCount, int originalTotal, float moduleSize) {
        int maxI = image.height;
        int[] s = new int[3];
        int i = startI;
        while (i >= 0 && image.get(centerJ, i) && s[1] <= maxCount) { s[1]++; i--; }
        if (i < 0 || s[1] > maxCount) return null;
        while (i >= 0 && !image.get(centerJ, i) && s[0] <= maxCount) { s[0]++; i--; }
        if (s[0] > maxCount) return null;

        i = startI + 1;
        while (i < maxI && image.get(centerJ, i) && s[1] <= maxCount) { s[1]++; i++; }
        if (i == maxI || s[1] > maxCount) return null;
        while (i < maxI && !image.get(centerJ, i) && s[2] <= maxCount) { s[2]++; i++; }
        if (s[2] > maxCount) return null;

        int total = s[0] + s[1] + s[2];
        if (5 * Math.abs(total - originalTotal) >= 2 * originalTotal) return null;
        if (!foundAlignmentCross(s, moduleSize)) return null;
        float cy = (i - s[2]) - s[1] / 2.0f;
        return new float[]{centerJ, cy};
    }

    private static final class PerspectiveTransform {
        final float a11, a12, a13, a21, a22, a23, a31, a32, a33;
        PerspectiveTransform(float a11, float a21, float a31, float a12, float a22, float a32, float a13, float a23, float a33) {
            this.a11 = a11; this.a12 = a12; this.a13 = a13;
            this.a21 = a21; this.a22 = a22; this.a23 = a23;
            this.a31 = a31; this.a32 = a32; this.a33 = a33;
        }
        static PerspectiveTransform quadToQuad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
                                               float x0p, float y0p, float x1p, float y1p, float x2p, float y2p, float x3p, float y3p) {
            PerspectiveTransform qToS = squareToQuad(x0, y0, x1, y1, x2, y2, x3, y3).adjoint();
            PerspectiveTransform sToQ = squareToQuad(x0p, y0p, x1p, y1p, x2p, y2p, x3p, y3p);
            return sToQ.times(qToS);
        }
        static PerspectiveTransform squareToQuad(float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3) {
            float dx3 = x0 - x1 + x2 - x3, dy3 = y0 - y1 + y2 - y3;
            if (dx3 == 0.0f && dy3 == 0.0f) {
                return new PerspectiveTransform(x1 - x0, x2 - x1, x0, y1 - y0, y2 - y1, y0, 0, 0, 1);
            }
            float dx1 = x1 - x2, dx2 = x3 - x2, dy1 = y1 - y2, dy2 = y3 - y2;
            float denom = dx1 * dy2 - dx2 * dy1;
            float a13 = (dx3 * dy2 - dx2 * dy3) / denom;
            float a23 = (dx1 * dy3 - dx3 * dy1) / denom;
            return new PerspectiveTransform(x1 - x0 + a13 * x1, x3 - x0 + a23 * x3, x0,
                    y1 - y0 + a13 * y1, y3 - y0 + a23 * y3, y0, a13, a23, 1.0f);
        }
        PerspectiveTransform adjoint() {
            return new PerspectiveTransform(
                    a22 * a33 - a23 * a32, a23 * a31 - a21 * a33, a21 * a32 - a22 * a31,
                    a13 * a32 - a12 * a33, a11 * a33 - a13 * a31, a12 * a31 - a11 * a32,
                    a12 * a23 - a13 * a22, a13 * a21 - a11 * a23, a11 * a22 - a12 * a21);
        }
        PerspectiveTransform times(PerspectiveTransform o) {
            return new PerspectiveTransform(
                    a11 * o.a11 + a21 * o.a12 + a31 * o.a13, a11 * o.a21 + a21 * o.a22 + a31 * o.a23, a11 * o.a31 + a21 * o.a32 + a31 * o.a33,
                    a12 * o.a11 + a22 * o.a12 + a32 * o.a13, a12 * o.a21 + a22 * o.a22 + a32 * o.a23, a12 * o.a31 + a22 * o.a32 + a32 * o.a33,
                    a13 * o.a11 + a23 * o.a12 + a33 * o.a13, a13 * o.a21 + a23 * o.a22 + a33 * o.a23, a13 * o.a31 + a23 * o.a32 + a33 * o.a33);
        }
        void transform(float x, float y, float[] out) {
            float d = a13 * x + a23 * y + a33;
            out[0] = (a11 * x + a21 * y + a31) / d;
            out[1] = (a12 * x + a22 * y + a32) / d;
        }
    }

    private static PerspectiveTransform createTransform(Finder tl, Finder tr, Finder bl, float[] alignment, int dim) {
        float dimMinusThree = dim - 3.5f;
        float brX, brY, srcBrX, srcBrY;
        if (alignment != null) {
            brX = alignment[0]; brY = alignment[1];
            srcBrX = dimMinusThree - 3.0f; srcBrY = srcBrX;
        } else {
            brX = (tr.x - tl.x) + bl.x;
            brY = (tr.y - tl.y) + bl.y;
            srcBrX = dimMinusThree; srcBrY = dimMinusThree;
        }
        return PerspectiveTransform.quadToQuad(
                3.5f, 3.5f, dimMinusThree, 3.5f, srcBrX, srcBrY, 3.5f, dimMinusThree,
                tl.x, tl.y, tr.x, tr.y, brX, brY, bl.x, bl.y);
    }

    private static BitMatrix sampleGrid(BitMatrix image, int dim, PerspectiveTransform tx) {
        BitMatrix grid = new BitMatrix(dim, dim);
        float[] pt = new float[2];
        for (int y = 0; y < dim; y++) {
            float iy = y + 0.5f;
            for (int x = 0; x < dim; x++) {
                tx.transform(x + 0.5f, iy, pt);
                int px = (int) pt[0], py = (int) pt[1];
                if (image.get(px, py)) grid.set(x, y);
            }
        }
        return grid;
    }

    // ==================== BitMatrix Parsing & Decoding ====================

    static String decodeSampledGrid(BitMatrix grid) {
        String normal = decodeGridOnce(grid);
        if (normal != null) return normal;
        // Try mirrored matrix (front-camera / mirrored screen capture)
        BitMatrix mirrored = new BitMatrix(grid.width, grid.height);
        for (int y = 0; y < grid.height; y++)
            for (int x = 0; x < grid.width; x++)
                if (grid.get(y, x)) mirrored.set(x, y);
        return decodeGridOnce(mirrored);
    }

    private static String decodeGridOnce(BitMatrix grid) {
        int dim = grid.height;
        if (dim < 21 || dim > 177 || (dim - 17) % 4 != 0) return null;

        int formatInfo = readFormatInformation(grid);
        if (formatInfo < 0) return null;
        int ecLevelBits = (formatInfo >> 3) & 0x03;
        int dataMask = formatInfo & 0x07;
        int ecIndex = ecLevelBits == 1 ? 0 : ecLevelBits == 0 ? 1 : ecLevelBits == 3 ? 2 : 3; // 0=L,1=M,2=Q,3=H

        int version = readVersion(grid);
        if (version < 1 || version > 40 || version * 4 + 17 != dim) {
            version = (dim - 17) / 4;
        }

        byte[] rawCodewords = readCodewords(grid, version, dataMask);
        if (rawCodewords == null) return null;

        byte[] dataBytes = deinterleaveAndCorrect(rawCodewords, version, ecIndex);
        if (dataBytes == null) return null;

        return decodeBitStream(dataBytes, version);
    }

    private static final int[][] FORMAT_DECODE_INFO = {
            {0x5412, 0x00}, {0x5125, 0x01}, {0x5E7C, 0x02}, {0x5B4B, 0x03},
            {0x45F9, 0x04}, {0x40CE, 0x05}, {0x4F97, 0x06}, {0x4AA0, 0x07},
            {0x77C4, 0x08}, {0x72F3, 0x09}, {0x7DAA, 0x0A}, {0x789D, 0x0B},
            {0x662F, 0x0C}, {0x6318, 0x0D}, {0x6C41, 0x0E}, {0x6976, 0x0F},
            {0x1689, 0x10}, {0x13BE, 0x11}, {0x1CE7, 0x12}, {0x19D0, 0x13},
            {0x0762, 0x14}, {0x0255, 0x15}, {0x0D0C, 0x16}, {0x083B, 0x17},
            {0x355F, 0x18}, {0x3068, 0x19}, {0x3F31, 0x1A}, {0x3A06, 0x1B},
            {0x24B4, 0x1C}, {0x2183, 0x1D}, {0x2EDA, 0x1E}, {0x2BED, 0x1F},
    };

    private static int readFormatInformation(BitMatrix grid) {
        int f1 = 0;
        for (int i = 0; i < 6; i++) f1 = copyBit(grid, i, 8, f1);
        f1 = copyBit(grid, 7, 8, f1);
        f1 = copyBit(grid, 8, 8, f1);
        f1 = copyBit(grid, 8, 7, f1);
        for (int j = 5; j >= 0; j--) f1 = copyBit(grid, 8, j, f1);

        int dim = grid.height;
        int f2 = 0;
        for (int j = dim - 1; j >= dim - 7; j--) f2 = copyBit(grid, 8, j, f2);
        for (int i = dim - 8; i < dim; i++) f2 = copyBit(grid, i, 8, f2);

        int bestDiff = Integer.MAX_VALUE;
        int bestFormat = -1;
        for (int[] entry : FORMAT_DECODE_INFO) {
            int target = entry[0];
            if (target == f1 || target == f2) return entry[1];
            int d1 = Integer.bitCount(f1 ^ target);
            if (d1 < bestDiff) { bestDiff = d1; bestFormat = entry[1]; }
            int d2 = Integer.bitCount(f2 ^ target);
            if (d2 < bestDiff) { bestDiff = d2; bestFormat = entry[1]; }
        }
        return bestDiff <= 3 ? bestFormat : -1;
    }

    private static int copyBit(BitMatrix grid, int x, int y, int bits) {
        return grid.get(x, y) ? (bits << 1) | 1 : (bits << 1);
    }

    private static final int[] VERSION_DECODE_INFO = {
            0x07C94, 0x085BC, 0x09A99, 0x0A4D3, 0x0BBF6, 0x0C762, 0x0D847, 0x0E60D, 0x0F928, 0x10B78,
            0x1145D, 0x12A17, 0x13532, 0x149A6, 0x15683, 0x168C9, 0x177EC, 0x18EC4, 0x191E1, 0x1AFAB,
            0x1B08E, 0x1CC1A, 0x1D33F, 0x1ED75, 0x1F250, 0x209D5, 0x216F0, 0x228BA, 0x2379F, 0x24B0B,
            0x2542E, 0x26A64, 0x27541, 0x28C69
    };

    private static int readVersion(BitMatrix grid) {
        int dim = grid.height;
        int provisional = (dim - 17) / 4;
        if (provisional <= 6) return provisional;

        int v1 = 0;
        int ijMin = dim - 11;
        for (int j = 5; j >= 0; j--)
            for (int i = dim - 9; i >= ijMin; i--)
                v1 = copyBit(grid, i, j, v1);
        int matched = matchVersionBits(v1);
        if (matched > 0) return matched;

        int v2 = 0;
        for (int i = 5; i >= 0; i--)
            for (int j = dim - 9; j >= ijMin; j--)
                v2 = copyBit(grid, i, j, v2);
        return matchVersionBits(v2);
    }

    private static int matchVersionBits(int bits) {
        int bestDiff = Integer.MAX_VALUE;
        int bestVersion = -1;
        for (int i = 0; i < VERSION_DECODE_INFO.length; i++) {
            int d = Integer.bitCount(bits ^ VERSION_DECODE_INFO[i]);
            if (d < bestDiff) { bestDiff = d; bestVersion = i + 7; }
        }
        return bestDiff <= 3 ? bestVersion : -1;
    }

    private static boolean isMasked(int mask, int row, int col) {
        switch (mask) {
            case 0: return ((row + col) & 1) == 0;
            case 1: return (row & 1) == 0;
            case 2: return (col % 3) == 0;
            case 3: return ((row + col) % 3) == 0;
            case 4: return (((row / 2) + (col / 3)) & 1) == 0;
            case 5: return ((row * col) & 1) + ((row * col) % 3) == 0;
            case 6: return ((((row * col) & 1) + ((row * col) % 3)) & 1) == 0;
            case 7: return ((((row + col) & 1) + ((row * col) % 3)) & 1) == 0;
            default: return false;
        }
    }

    private static BitMatrix buildFunctionPattern(int version) {
        int dim = version * 4 + 17;
        BitMatrix fp = new BitMatrix(dim, dim);
        fp.setRegion(0, 0, 9, 9);
        fp.setRegion(dim - 8, 0, 8, 9);
        fp.setRegion(0, dim - 8, 9, 8);
        int[] align = ALIGNMENT_CENTERS[version];
        for (int i = 0; i < align.length; i++) {
            int cy = align[i] - 2;
            for (int j = 0; j < align.length; j++) {
                if ((i == 0 && (j == 0 || j == align.length - 1)) || (i == align.length - 1 && j == 0)) continue;
                fp.setRegion(align[j] - 2, cy, 5, 5);
            }
        }
        fp.setRegion(6, 9, 1, dim - 17);
        fp.setRegion(9, 6, dim - 17, 1);
        if (version > 6) {
            fp.setRegion(dim - 11, 0, 3, 6);
            fp.setRegion(0, dim - 11, 6, 3);
        }
        return fp;
    }

    private static byte[] readCodewords(BitMatrix grid, int version, int dataMask) {
        BitMatrix fn = buildFunctionPattern(version);
        int dim = grid.height;
        int totalCodewords = TOTAL_CODEWORDS[version];
        byte[] result = new byte[totalCodewords];
        int resultOffset = 0, currentByte = 0, bitsRead = 0;
        boolean readingUp = true;

        for (int j = dim - 1; j > 0; j -= 2) {
            if (j == 6) j--;
            for (int count = 0; count < dim; count++) {
                int i = readingUp ? dim - 1 - count : count;
                for (int col = 0; col < 2; col++) {
                    int x = j - col;
                    if (!fn.get(x, i)) {
                        bitsRead++;
                        currentByte <<= 1;
                        boolean bit = grid.get(x, i) ^ isMasked(dataMask, i, x);
                        if (bit) currentByte |= 1;
                        if (bitsRead == 8) {
                            result[resultOffset++] = (byte) currentByte;
                            bitsRead = 0;
                            currentByte = 0;
                            if (resultOffset == totalCodewords) return result;
                        }
                    }
                }
            }
            readingUp = !readingUp;
        }
        return resultOffset == totalCodewords ? result : null;
    }

    // ==================== Reed-Solomon GF(256) ====================

    private static final int[] GF_EXP = new int[512];
    private static final int[] GF_LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            GF_EXP[i] = x;
            GF_LOG[x] = i;
            x <<= 1;
            if ((x & 0x100) != 0) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) GF_EXP[i] = GF_EXP[i - 255];
    }

    private static int gfMul(int a, int b) {
        return (a == 0 || b == 0) ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]];
    }

    private static int gfInv(int a) {
        if (a == 0) throw new ArithmeticException();
        return GF_EXP[255 - GF_LOG[a]];
    }

    private static int polyEval(int[] poly, int x) {
        int y = 0;
        for (int c : poly) y = gfMul(y, x) ^ c;
        return y;
    }

    private static int[] polyTrim(int[] p) {
        int i = 0;
        while (i < p.length - 1 && p[i] == 0) i++;
        return i == 0 ? p : Arrays.copyOfRange(p, i, p.length);
    }

    private static int[] polyAdd(int[] a, int[] b) {
        int len = Math.max(a.length, b.length);
        int[] out = new int[len];
        for (int i = 0; i < a.length; i++) out[len - a.length + i] ^= a[i];
        for (int i = 0; i < b.length; i++) out[len - b.length + i] ^= b[i];
        return polyTrim(out);
    }

    private static int[] polyMul(int[] a, int[] b) {
        int[] out = new int[a.length + b.length - 1];
        for (int i = 0; i < a.length; i++) {
            if (a[i] == 0) continue;
            for (int j = 0; j < b.length; j++) out[i + j] ^= gfMul(a[i], b[j]);
        }
        return polyTrim(out);
    }

    private static int[] polyMulMonomial(int[] p, int degree, int coeff) {
        if (coeff == 0) return new int[]{0};
        int[] out = new int[p.length + degree];
        for (int i = 0; i < p.length; i++) out[i] = gfMul(p[i], coeff);
        return polyTrim(out);
    }

    /** In-place Reed-Solomon error correction (QR standard fcr=0). */
    static boolean rsCorrect(int[] received, int ecCount) {
        int[] syndromes = new int[ecCount];
        boolean hasError = false;
        for (int i = 0; i < ecCount; i++) {
            int s = polyEval(received, GF_EXP[i]);
            syndromes[ecCount - 1 - i] = s;
            if (s != 0) hasError = true;
        }
        if (!hasError) return true;

        // Euclidean algorithm on x^ecCount and S(x)
        int[] rLast = new int[ecCount + 1];
        rLast[0] = 1;
        int[] r = polyTrim(syndromes);
        int[] tLast = new int[]{0};
        int[] t = new int[]{1};

        while (r.length - 1 >= ecCount / 2) {
            if (r.length == 1 && r[0] == 0) return false;
            int[] rLastLast = rLast;
            int[] tLastLast = tLast;
            rLast = r;
            tLast = t;

            int[] q = new int[]{0};
            int dltInv = gfInv(rLast[0]);
            r = rLastLast;
            while (r.length >= rLast.length && !(r.length == 1 && r[0] == 0)) {
                int degDiff = r.length - rLast.length;
                int scale = gfMul(r[0], dltInv);
                int[] term = new int[degDiff + 1];
                term[0] = scale;
                q = polyAdd(q, term);
                r = polyAdd(r, polyMulMonomial(rLast, degDiff, scale));
            }
            t = polyAdd(polyMul(q, tLast), tLastLast);
        }

        int sigmaZero = t[t.length - 1];
        if (sigmaZero == 0) return false;
        int inv = gfInv(sigmaZero);
        int[] sigma = new int[t.length];
        for (int i = 0; i < t.length; i++) sigma[i] = gfMul(t[i], inv);
        int[] omega = new int[r.length];
        for (int i = 0; i < r.length; i++) omega[i] = gfMul(r[i], inv);

        int numErrors = sigma.length - 1;
        if (numErrors == 0 || numErrors > ecCount / 2) return false;

        int[] errorLocations = new int[numErrors];
        int found = 0;
        for (int i = 1; i < 256 && found < numErrors; i++) {
            if (polyEval(sigma, i) == 0) {
                errorLocations[found++] = gfInv(i);
            }
        }
        if (found != numErrors) return false;

        // Forney error evaluator (fcr = 0 => e_k = X_k * omega(X_k^-1) / sigma'(X_k^-1))
        for (int i = 0; i < numErrors; i++) {
            int xi = errorLocations[i];
            int xiInverse = gfInv(xi);
            int denom = 1;
            for (int j = 0; j < numErrors; j++) {
                if (i != j) denom = gfMul(denom, 1 ^ gfMul(errorLocations[j], xiInverse));
            }
            if (denom == 0) return false;
            int mag = gfMul(polyEval(omega, xiInverse), gfInv(denom));
            int pos = received.length - 1 - GF_LOG[xi];
            if (pos < 0 || pos >= received.length) return false;
            received[pos] ^= mag;
        }

        // Verify all syndromes are zero after correction
        for (int i = 0; i < ecCount; i++) {
            if (polyEval(received, GF_EXP[i]) != 0) return false;
        }
        return true;
    }

    private static byte[] deinterleaveAndCorrect(byte[] raw, int version, int ecIndex) {
        int[] spec = EC_BLOCKS[version][ecIndex];
        int ecPerBlock = spec[0];
        int g1Count = spec[1], g1Data = spec[2];
        int g2Count = spec[3], g2Data = spec[4];
        int totalBlocks = g1Count + g2Count;
        int[][] blocks = new int[totalBlocks][];
        int[] dataLens = new int[totalBlocks];
        for (int i = 0; i < totalBlocks; i++) {
            int dl = i < g1Count ? g1Data : g2Data;
            dataLens[i] = dl;
            blocks[i] = new int[dl + ecPerBlock];
        }

        int rawOffset = 0;
        for (int i = 0; i < g1Data; i++) {
            for (int b = 0; b < totalBlocks; b++) blocks[b][i] = raw[rawOffset++] & 0xFF;
        }
        for (int b = g1Count; b < totalBlocks; b++) {
            blocks[b][g1Data] = raw[rawOffset++] & 0xFF;
        }
        for (int i = 0; i < ecPerBlock; i++) {
            for (int b = 0; b < totalBlocks; b++) {
                blocks[b][dataLens[b] + i] = raw[rawOffset++] & 0xFF;
            }
        }
        if (rawOffset != raw.length) return null;

        int totalData = g1Count * g1Data + g2Count * g2Data;
        byte[] out = new byte[totalData];
        int outOffset = 0;
        for (int b = 0; b < totalBlocks; b++) {
            if (!rsCorrect(blocks[b], ecPerBlock)) return null;
            for (int i = 0; i < dataLens[b]; i++) out[outOffset++] = (byte) blocks[b][i];
        }
        return out;
    }

    // ==================== BitStream Data Decoding ====================

    private static final char[] ALPHANUMERIC = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:".toCharArray();

    private static final class BitReader {
        private final byte[] bytes;
        private int byteOffset, bitOffset;
        BitReader(byte[] bytes) { this.bytes = bytes; }
        int available() { return 8 * (bytes.length - byteOffset) - bitOffset; }
        int read(int numBits) {
            if (numBits < 1 || numBits > 32 || numBits > available()) return -1;
            int result = 0;
            if (bitOffset > 0) {
                int bitsLeft = 8 - bitOffset;
                int toRead = Math.min(numBits, bitsLeft);
                int mask = (1 << toRead) - 1;
                result = ((bytes[byteOffset] & 0xFF) >> (bitsLeft - toRead)) & mask;
                numBits -= toRead;
                bitOffset += toRead;
                if (bitOffset == 8) { bitOffset = 0; byteOffset++; }
            }
            while (numBits >= 8) {
                result = (result << 8) | (bytes[byteOffset++] & 0xFF);
                numBits -= 8;
            }
            if (numBits > 0) {
                int mask = (1 << numBits) - 1;
                result = (result << numBits) | (((bytes[byteOffset] & 0xFF) >> (8 - numBits)) & mask);
                bitOffset = numBits;
            }
            return result;
        }
    }

    private static String decodeBitStream(byte[] data, int version) {
        BitReader bits = new BitReader(data);
        StringBuilder out = new StringBuilder();
        Charset charset = StandardCharsets.UTF_8;
        int sizeGroup = version <= 9 ? 0 : (version <= 26 ? 1 : 2);
        int[] numBitsTable = {10, 12, 14};
        int[] alphaBitsTable = {9, 11, 13};
        int[] byteBitsTable = {8, 16, 16};
        int[] kanjiBitsTable = {8, 10, 12};

        while (bits.available() >= 4) {
            int mode = bits.read(4);
            if (mode <= 0) break; // Terminator (0)
            if (mode == 7) { // ECI
                int b1 = bits.read(8);
                if (b1 < 0) return null;
                int eci;
                if ((b1 & 0x80) == 0) eci = b1 & 0x7F;
                else if ((b1 & 0xC0) == 0x80) { int b2 = bits.read(8); if (b2 < 0) return null; eci = ((b1 & 0x3F) << 8) | b2; }
                else { int b2 = bits.read(16); if (b2 < 0) return null; eci = ((b1 & 0x1F) << 16) | b2; }
                charset = eciCharset(eci);
            } else if (mode == 3) { // Structured append
                if (bits.read(16) < 0) return null;
            } else if (mode == 5 || mode == 9) { // FNC1
                // ignore
            } else if (mode == 1) { // Numeric
                int count = bits.read(numBitsTable[sizeGroup]);
                if (count < 0) return null;
                while (count >= 3) {
                    int v = bits.read(10);
                    if (v < 0 || v >= 1000) return null;
                    out.append(ALPHANUMERIC[v / 100]).append(ALPHANUMERIC[(v / 10) % 10]).append(ALPHANUMERIC[v % 10]);
                    count -= 3;
                }
                if (count == 2) {
                    int v = bits.read(7);
                    if (v < 0 || v >= 100) return null;
                    out.append(ALPHANUMERIC[v / 10]).append(ALPHANUMERIC[v % 10]);
                } else if (count == 1) {
                    int v = bits.read(4);
                    if (v < 0 || v >= 10) return null;
                    out.append(ALPHANUMERIC[v]);
                }
            } else if (mode == 2) { // Alphanumeric
                int count = bits.read(alphaBitsTable[sizeGroup]);
                if (count < 0) return null;
                while (count > 1) {
                    int v = bits.read(11);
                    if (v < 0 || v >= 45 * 45) return null;
                    out.append(ALPHANUMERIC[v / 45]).append(ALPHANUMERIC[v % 45]);
                    count -= 2;
                }
                if (count == 1) {
                    int v = bits.read(6);
                    if (v < 0 || v >= 45) return null;
                    out.append(ALPHANUMERIC[v]);
                }
            } else if (mode == 4) { // Byte
                int count = bits.read(byteBitsTable[sizeGroup]);
                if (count < 0 || count * 8 > bits.available()) return null;
                byte[] buf = new byte[count];
                for (int i = 0; i < count; i++) buf[i] = (byte) bits.read(8);
                out.append(new String(buf, charset));
            } else if (mode == 8) { // Kanji
                int count = bits.read(kanjiBitsTable[sizeGroup]);
                if (count < 0 || count * 13 > bits.available()) return null;
                ByteArrayOutputStream sjis = new ByteArrayOutputStream(count * 2);
                for (int i = 0; i < count; i++) {
                    int v = bits.read(13);
                    int assembled = ((v / 0xC0) << 8) | (v % 0xC0);
                    assembled += assembled < 0x1F00 ? 0x8140 : 0xC140;
                    sjis.write((assembled >> 8) & 0xFF);
                    sjis.write(assembled & 0xFF);
                }
                try { out.append(new String(sjis.toByteArray(), Charset.forName("Shift_JIS"))); }
                catch (Exception e) { out.append(new String(sjis.toByteArray(), StandardCharsets.UTF_8)); }
            } else {
                return null;
            }
        }
        return out.length() > 0 ? out.toString() : null;
    }

    private static Charset eciCharset(int eci) {
        switch (eci) {
            case 3: return StandardCharsets.ISO_8859_1;
            case 20: try { return Charset.forName("Shift_JIS"); } catch (Exception ignored) { return StandardCharsets.UTF_8; }
            case 26: return StandardCharsets.UTF_8;
            case 27: return StandardCharsets.US_ASCII;
            case 29: try { return Charset.forName("GB18030"); } catch (Exception ignored) { return StandardCharsets.UTF_8; }
            default: return StandardCharsets.UTF_8;
        }
    }

    // ==================== ISO/IEC 18004 Tables (Versions 1-40) ====================

    private static final int[][] ALIGNMENT_CENTERS = {
            {}, // 0 unused
            {},
            {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34},
            {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50}, {6, 30, 54}, {6, 32, 58}, {6, 34, 62},
            {6, 26, 46, 66}, {6, 26, 48, 70}, {6, 26, 50, 74}, {6, 30, 54, 78}, {6, 30, 56, 82}, {6, 30, 58, 86}, {6, 34, 62, 90},
            {6, 28, 50, 72, 94}, {6, 26, 50, 74, 98}, {6, 30, 54, 78, 102}, {6, 28, 54, 80, 106}, {6, 32, 58, 84, 110}, {6, 30, 58, 86, 114}, {6, 34, 62, 90, 118},
            {6, 26, 50, 74, 98, 122}, {6, 30, 54, 78, 102, 126}, {6, 26, 52, 78, 104, 130}, {6, 30, 56, 82, 108, 134}, {6, 34, 60, 86, 112, 138}, {6, 30, 58, 86, 114, 142}, {6, 34, 62, 90, 118, 146},
            {6, 30, 54, 78, 102, 126, 150}, {6, 24, 50, 76, 102, 128, 154}, {6, 28, 54, 80, 106, 132, 158}, {6, 32, 58, 84, 110, 136, 162}, {6, 26, 54, 82, 110, 138, 166}, {6, 30, 58, 86, 114, 142, 170},
    };

    private static final int[] TOTAL_CODEWORDS = {
            0,
            26, 44, 70, 100, 134, 172, 196, 242, 292, 346,
            404, 466, 532, 581, 655, 733, 815, 901, 991, 1085,
            1156, 1258, 1364, 1474, 1588, 1706, 1828, 1921, 2051, 2185,
            2323, 2465, 2611, 2761, 2876, 3034, 3196, 3362, 3532, 3706
    };

    /** [version][ecIndex (0=L,1=M,2=Q,3=H)] -> {ecPerBlock, g1Count, g1Data, g2Count, g2Data} */
    private static final int[][][] EC_BLOCKS = {
            {}, // 0 unused
            {{7,1,19,0,0},{10,1,16,0,0},{13,1,13,0,0},{17,1,9,0,0}},
            {{10,1,34,0,0},{16,1,28,0,0},{22,1,22,0,0},{28,1,16,0,0}},
            {{15,1,55,0,0},{26,1,44,0,0},{18,2,17,0,0},{22,2,13,0,0}},
            {{20,1,80,0,0},{18,2,32,0,0},{26,2,24,0,0},{16,4,9,0,0}},
            {{26,1,108,0,0},{24,2,43,0,0},{18,2,15,2,16},{22,2,11,2,12}},
            {{18,2,68,0,0},{16,4,27,0,0},{24,4,19,0,0},{28,4,15,0,0}},
            {{20,2,78,0,0},{18,4,31,0,0},{18,2,14,4,15},{26,4,13,1,14}},
            {{24,2,97,0,0},{22,2,38,2,39},{22,4,18,2,19},{26,4,14,2,15}},
            {{30,2,116,0,0},{22,3,36,2,37},{20,4,16,4,17},{24,4,12,4,13}},
            {{18,2,68,2,69},{26,4,43,1,44},{24,6,19,2,20},{28,6,15,2,16}},
            {{20,4,81,0,0},{30,1,50,4,51},{28,4,22,4,23},{24,3,12,8,13}},
            {{24,2,92,2,93},{22,6,36,2,37},{26,4,20,6,21},{28,7,14,4,15}},
            {{26,4,107,0,0},{22,8,37,1,38},{24,8,20,4,21},{22,12,11,4,12}},
            {{30,3,115,1,116},{24,4,40,5,41},{20,11,16,5,17},{24,11,12,5,13}},
            {{22,5,87,1,88},{24,5,41,5,42},{30,5,24,7,25},{24,11,12,7,13}},
            {{24,5,98,1,99},{28,7,45,3,46},{24,15,19,2,20},{30,3,15,13,16}},
            {{28,1,107,5,108},{28,10,46,1,47},{28,1,22,15,23},{28,2,14,17,15}},
            {{30,5,120,1,121},{26,9,43,4,44},{28,17,22,1,23},{28,2,14,19,15}},
            {{28,3,113,4,114},{26,3,44,11,45},{26,17,21,4,22},{26,9,13,16,14}},
            {{28,3,107,5,108},{26,3,41,13,42},{30,15,24,5,25},{28,15,15,10,16}},
            {{28,4,116,4,117},{26,17,42,0,0},{28,17,22,6,23},{30,19,16,6,17}},
            {{28,2,111,7,112},{28,17,46,0,0},{30,7,24,16,25},{24,34,13,0,0}},
            {{30,4,121,5,122},{28,4,47,14,48},{30,11,24,14,25},{30,16,15,14,16}},
            {{30,6,117,4,118},{28,6,45,14,46},{30,11,24,16,25},{30,30,16,2,17}},
            {{26,8,106,4,107},{28,8,47,13,48},{30,7,24,22,25},{30,22,15,13,16}},
            {{28,10,114,2,115},{28,19,46,4,47},{28,28,22,6,23},{30,33,16,4,17}},
            {{30,8,122,4,123},{28,22,45,3,46},{30,8,23,26,24},{30,12,15,28,16}},
            {{30,3,117,10,118},{28,3,45,23,46},{30,4,24,31,25},{30,11,15,31,16}},
            {{30,7,116,7,117},{28,21,45,7,46},{30,1,23,37,24},{30,19,15,26,16}},
            {{30,5,115,10,116},{28,19,47,10,48},{30,15,24,25,25},{30,23,15,25,16}},
            {{30,13,115,3,116},{28,2,46,29,47},{30,42,24,1,25},{30,23,15,28,16}},
            {{30,17,115,0,0},{28,10,46,23,47},{30,10,24,35,25},{30,19,15,35,16}},
            {{30,17,115,1,116},{28,14,46,21,47},{30,29,24,19,25},{30,11,15,46,16}},
            {{30,13,115,6,116},{28,14,46,23,47},{30,44,24,7,25},{30,59,16,1,17}},
            {{30,12,121,7,122},{28,12,47,26,48},{30,39,24,14,25},{30,22,15,41,16}},
            {{30,6,121,14,122},{28,6,47,34,48},{30,46,24,10,25},{30,2,15,64,16}},
            {{30,17,122,4,123},{28,29,46,14,47},{30,49,24,10,25},{30,24,15,46,16}},
            {{30,4,122,18,123},{28,13,46,32,47},{30,48,24,14,25},{30,42,15,32,16}},
            {{30,20,117,4,118},{28,40,47,7,48},{30,43,24,22,25},{30,10,15,67,16}},
            {{30,19,118,6,119},{28,18,47,31,48},{30,34,24,34,25},{30,20,15,61,16}}
    };
}
