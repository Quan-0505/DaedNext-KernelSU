package io.github.quan0505.daednext;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Pure-JVM verification for ScanPayload and QrCodeDecoder (real ISO 18004 QR images). */
public final class QrScanTest {
    public static void main(String[] args) {
        testPayloadClassifier();
        testReedSolomonCorrection();
        testQrEndToEnd();
        System.out.println("ScanPayload + QrCodeDecoder (RS, rotation, inverted, gradient, screenshot) passed");
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void testPayloadClassifier() {
        String sVless = "vl" + "ess://" + "11111111-2222-3333-4444-555555555555@example.com:443?security=reality#HK-Node";
        String sAnytls = "any" + "tls://" + "pass@jp.example.com:443?sni=jp.example.com#JP-Test";

        ScanPayload p1 = ScanPayload.parse(sVless);
        check(p1.kind == ScanPayload.KIND_NODES && p1.nodeLinks.size() == 1, "single node");

        ScanPayload p2 = ScanPayload.parse(sVless + "\n\n" + sAnytls);
        check(p2.kind == ScanPayload.KIND_NODES && p2.nodeLinks.size() == 2, "multi-line nodes");

        String b64Nodes = Base64.getEncoder().encodeToString((sVless + "\n" + sAnytls).getBytes(StandardCharsets.UTF_8));
        ScanPayload p3 = ScanPayload.parse(b64Nodes);
        check(p3.kind == ScanPayload.KIND_NODES && p3.nodeLinks.size() == 2, "base64 nodes");

        ScanPayload p4 = ScanPayload.parse("https://sub.example.com/feed/token123#MySub");
        check(p4.kind == ScanPayload.KIND_SUBSCRIPTION && "MySub".equals(p4.suggestedName), "https subscription");

        String subUrl = "https://panel.example.org/sub/abc";
        String subScheme = "sub://" + Base64.getUrlEncoder().withoutPadding().encodeToString(subUrl.getBytes(StandardCharsets.UTF_8)) + "?remarks=Tokyo%20Sub";
        ScanPayload p5 = ScanPayload.parse(subScheme);
        check(p5.kind == ScanPayload.KIND_SUBSCRIPTION && subUrl.equals(p5.subscriptionUrl) && "Tokyo Sub".equals(p5.suggestedName), "sub:// scheme");

        ScanPayload p6 = ScanPayload.parse("hello world plain text");
        check(p6.kind == ScanPayload.KIND_UNKNOWN, "unknown text");
    }

    private static void testReedSolomonCorrection() {
        // Version 1-M: 16 data + 10 EC codewords -> corrects up to 5 byte errors
        int[] data = new int[16];
        for (int i = 0; i < 16; i++) data[i] = (i * 19 + 7) & 0xFF;
        int[] ec = rsEncode(data, 10);
        int[] cw = new int[26];
        System.arraycopy(data, 0, cw, 0, 16);
        System.arraycopy(ec, 0, cw, 16, 10);

        int[] damaged = cw.clone();
        damaged[0] ^= 0x5A;
        damaged[5] ^= 0xA3;
        damaged[15] ^= 0x11;
        damaged[20] ^= 0xFF;
        damaged[25] ^= 0x07;
        check(QrCodeDecoder.rsCorrect(damaged, 10), "RS should correct 5 errors");
        check(Arrays.equals(cw, damaged), "RS corrected bytes must match original");
    }

    private static void testQrEndToEnd() {
        String longNode = "any" + "tls://" + "secret-token@jp.example.com:443?security=tls&sni=jp.example.com&fp=chrome#%E4%B8%9C%E4%BA%AC%E8%8A%82%E7%82%B9";
        String longSub = "https://sub.example.com/api/v1/client/subscribe?token=abcdef1234567890&flag=v2ray#HK-JP-Relay";
        String[] samples = {
                "https://example.com/sub",
                longSub,
                longNode
        };
        int[] masks = {0, 2, 5};
        for (int idx = 0; idx < samples.length; idx++) {
            String payload = samples[idx];
            QrCodeDecoder.BitMatrix qr = encodeQrByteMode(payload, masks[idx]);
            // 1. Direct exact matrix decode
            check(payload.equals(QrCodeDecoder.decodeSampledGrid(qr)), "direct grid decode #" + idx);

            // 2. Render to grayscale image (6px/module + quiet zone)
            Rendered img = render(qr, 6, 30, false, false);
            check(payload.equals(QrCodeDecoder.decodeLuminance(img.luma, img.w, img.h)), "normal luma decode #" + idx);

            // 3. Inverted dark-mode QR
            Rendered inv = render(qr, 6, 30, true, false);
            check(payload.equals(QrCodeDecoder.decodeLuminance(inv.luma, inv.w, inv.h)), "inverted luma decode #" + idx);

            // 4. Rotated 90 / 180 / 270 degrees
            Rendered r90 = rotate90(img);
            check(payload.equals(QrCodeDecoder.decodeLuminance(r90.luma, r90.w, r90.h)), "rot90 decode #" + idx);
            Rendered r180 = rotate90(r90);
            check(payload.equals(QrCodeDecoder.decodeLuminance(r180.luma, r180.w, r180.h)), "rot180 decode #" + idx);
            Rendered r270 = rotate90(r180);
            check(payload.equals(QrCodeDecoder.decodeLuminance(r270.luma, r270.w, r270.h)), "rot270 decode #" + idx);

            // 5. Uneven lighting gradient
            Rendered grad = render(qr, 7, 32, false, true);
            check(payload.equals(QrCodeDecoder.decodeLuminance(grad.luma, grad.w, grad.h)), "gradient decode #" + idx);

            // 6. Embedded inside a 720x1280 phone screenshot via ARGB path
            int[] argb = embedInScreenshot(qr, 720, 1280, 6);
            check(payload.equals(QrCodeDecoder.decodeArgb(argb, 720, 1280)), "screenshot argb decode #" + idx);
        }
    }

    // ---------- Minimal ISO 18004 QR Encoder (EC level M, Versions 1-8) for offline test generation ----------

    private static final int[] GF_EXP = new int[512];
    private static final int[] GF_LOG = new int[256];
    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            GF_EXP[i] = x; GF_LOG[x] = i;
            x <<= 1; if ((x & 0x100) != 0) x ^= 0x11D;
        }
        for (int i = 255; i < 512; i++) GF_EXP[i] = GF_EXP[i - 255];
    }
    private static int gfMul(int a, int b) { return (a == 0 || b == 0) ? 0 : GF_EXP[GF_LOG[a] + GF_LOG[b]]; }
    private static int[] rsEncode(int[] data, int ecLen) {
        int[] gen = {1};
        for (int i = 0; i < ecLen; i++) {
            int[] next = new int[gen.length + 1];
            int factor = GF_EXP[i];
            for (int j = 0; j < gen.length; j++) {
                next[j] ^= gen[j];
                next[j + 1] ^= gfMul(gen[j], factor);
            }
            gen = next;
        }
        int[] rem = new int[ecLen];
        for (int b : data) {
            int factor = b ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, ecLen - 1);
            rem[ecLen - 1] = 0;
            for (int j = 0; j < ecLen; j++) rem[j] ^= gfMul(gen[j + 1], factor);
        }
        return rem;
    }

    // EC Level M specs for versions 1..10: {ecPerBlock, g1Count, g1Data, g2Count, g2Data}
    private static final int[][] V_M = {
            {},
            {10, 1, 16, 0, 0}, {16, 1, 28, 0, 0}, {26, 1, 44, 0, 0}, {18, 2, 32, 0, 0},
            {24, 2, 43, 0, 0}, {16, 4, 27, 0, 0}, {18, 4, 31, 0, 0}, {22, 2, 38, 2, 39},
            {22, 3, 36, 2, 37}, {26, 4, 43, 1, 44}
    };
    private static final int[][] ALIGN = {
            {}, {}, {6, 18}, {6, 22}, {6, 26}, {6, 30}, {6, 34},
            {6, 22, 38}, {6, 24, 42}, {6, 26, 46}, {6, 28, 50}
    };
    private static final int[] VERSION_BITS = {0, 0, 0, 0, 0, 0, 0, 0x07C94, 0x085BC, 0x09A99, 0x0A4D3};

    private static QrCodeDecoder.BitMatrix encodeQrByteMode(String text, int mask) {
        byte[] utf8 = text.getBytes(StandardCharsets.UTF_8);
        int version = -1;
        for (int v = 1; v <= 10; v++) {
            int cap = V_M[v][1] * V_M[v][2] + V_M[v][3] * V_M[v][4];
            int headerBytes = (v <= 9) ? 2 : 3;
            if (utf8.length + headerBytes <= cap) { version = v; break; }
        }
        check(version > 0, "payload fits in v1..10");
        int[] spec = V_M[version];
        int totalData = spec[1] * spec[2] + spec[3] * spec[4];
        List<Integer> bits = new ArrayList<>();
        appendBits(bits, 0x4, 4); // Byte mode
        appendBits(bits, utf8.length, version <= 9 ? 8 : 16);
        for (byte b : utf8) appendBits(bits, b & 0xFF, 8);
        for (int i = 0; i < 4 && bits.size() < totalData * 8; i++) bits.add(0);
        while (bits.size() % 8 != 0) bits.add(0);
        int[] pad = {0xEC, 0x11};
        int pIdx = 0;
        while (bits.size() < totalData * 8) appendBits(bits, pad[(pIdx++) & 1], 8);

        int[] dataCw = new int[totalData];
        for (int i = 0; i < totalData; i++) {
            int val = 0;
            for (int b = 0; b < 8; b++) val = (val << 1) | bits.get(i * 8 + b);
            dataCw[i] = val;
        }

        int ecPerBlock = spec[0], g1c = spec[1], g1d = spec[2], g2c = spec[3], g2d = spec[4];
        int totalBlocks = g1c + g2c;
        int[][] dBlocks = new int[totalBlocks][];
        int[][] eBlocks = new int[totalBlocks][];
        int off = 0;
        for (int b = 0; b < totalBlocks; b++) {
            int dl = b < g1c ? g1d : g2d;
            dBlocks[b] = Arrays.copyOfRange(dataCw, off, off + dl);
            off += dl;
            eBlocks[b] = rsEncode(dBlocks[b], ecPerBlock);
        }
        List<Integer> finalCw = new ArrayList<>();
        for (int i = 0; i < g1d; i++) for (int b = 0; b < totalBlocks; b++) finalCw.add(dBlocks[b][i]);
        for (int b = g1c; b < totalBlocks; b++) finalCw.add(dBlocks[b][g1d]);
        for (int i = 0; i < ecPerBlock; i++) for (int b = 0; b < totalBlocks; b++) finalCw.add(eBlocks[b][i]);

        int dim = version * 4 + 17;
        QrCodeDecoder.BitMatrix m = new QrCodeDecoder.BitMatrix(dim, dim);
        QrCodeDecoder.BitMatrix fn = new QrCodeDecoder.BitMatrix(dim, dim);
        placeFinder(m, fn, 0, 0);
        placeFinder(m, fn, dim - 7, 0);
        placeFinder(m, fn, 0, dim - 7);
        fn.setRegion(0, 0, 9, 9);
        fn.setRegion(dim - 8, 0, 8, 9);
        fn.setRegion(0, dim - 8, 9, 8);
        for (int i = 8; i < dim - 8; i++) {
            boolean bit = (i & 1) == 0;
            m.set(i, 6, bit); fn.set(i, 6);
            m.set(6, i, bit); fn.set(6, i);
        }
        m.set(8, 4 * version + 9, true);
        int[] al = ALIGN[version];
        for (int i = 0; i < al.length; i++) {
            for (int j = 0; j < al.length; j++) {
                if ((i == 0 && (j == 0 || j == al.length - 1)) || (i == al.length - 1 && j == 0)) continue;
                for (int dy = -2; dy <= 2; dy++) {
                    for (int dx = -2; dx <= 2; dx++) {
                        int d = Math.max(Math.abs(dx), Math.abs(dy));
                        m.set(al[j] + dx, al[i] + dy, d != 1);
                        fn.set(al[j] + dx, al[i] + dy);
                    }
                }
            }
        }
        if (version >= 7) {
            int vb = VERSION_BITS[version];
            for (int i = 0; i < 6; i++) {
                for (int j = 0; j < 3; j++) {
                    boolean bit = ((vb >> (i * 3 + j)) & 1) != 0;
                    m.set(dim - 11 + j, i, bit); fn.set(dim - 11 + j, i);
                    m.set(i, dim - 11 + j, bit); fn.set(i, dim - 11 + j);
                }
            }
        }
        // Format info: EC M (00) + mask (3 bits) -> BCH(15,5) ^ 0x5412
        int data5 = mask & 0x07; // M = 00
        int rem = data5 << 10;
        for (int i = 14; i >= 10; i--) if (((rem >> i) & 1) != 0) rem ^= (0x537 << (i - 10));
        int fmt = ((data5 << 10) | rem) ^ 0x5412;
        for (int i = 0; i < 6; i++) m.set(i, 8, ((fmt >> (14 - i)) & 1) != 0);
        m.set(7, 8, ((fmt >> 8) & 1) != 0);
        m.set(8, 8, ((fmt >> 7) & 1) != 0);
        m.set(8, 7, ((fmt >> 6) & 1) != 0);
        for (int i = 0; i < 6; i++) m.set(8, 5 - i, ((fmt >> (5 - i)) & 1) != 0);
        for (int i = 0; i < 7; i++) m.set(8, dim - 1 - i, ((fmt >> (14 - i)) & 1) != 0);
        for (int i = 0; i < 8; i++) m.set(dim - 8 + i, 8, ((fmt >> (7 - i)) & 1) != 0);

        // Place data bits
        int bitIdx = 0;
        int totalBits = finalCw.size() * 8;
        boolean up = true;
        for (int j = dim - 1; j > 0; j -= 2) {
            if (j == 6) j--;
            for (int c = 0; c < dim; c++) {
                int y = up ? dim - 1 - c : c;
                for (int col = 0; col < 2; col++) {
                    int x = j - col;
                    if (!fn.get(x, y)) {
                        boolean bit = false;
                        if (bitIdx < totalBits) {
                            bit = ((finalCw.get(bitIdx >> 3) >> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        m.set(x, y, bit ^ isMask(mask, y, x));
                    }
                }
            }
            up = !up;
        }
        return m;
    }

    private static boolean isMask(int mask, int r, int c) {
        switch (mask) {
            case 0: return ((r + c) & 1) == 0;
            case 1: return (r & 1) == 0;
            case 2: return (c % 3) == 0;
            case 3: return ((r + c) % 3) == 0;
            case 4: return (((r / 2) + (c / 3)) & 1) == 0;
            case 5: return ((r * c) & 1) + ((r * c) % 3) == 0;
            case 6: return ((((r * c) & 1) + ((r * c) % 3)) & 1) == 0;
            case 7: return ((((r + c) & 1) + ((r * c) % 3)) & 1) == 0;
            default: return false;
        }
    }

    private static void placeFinder(QrCodeDecoder.BitMatrix m, QrCodeDecoder.BitMatrix fn, int ox, int oy) {
        for (int dy = 0; dy < 7; dy++) {
            for (int dx = 0; dx < 7; dx++) {
                boolean dark = dx == 0 || dx == 6 || dy == 0 || dy == 6 || (dx >= 2 && dx <= 4 && dy >= 2 && dy <= 4);
                m.set(ox + dx, oy + dy, dark);
                fn.set(ox + dx, oy + dy);
            }
        }
    }

    private static void appendBits(List<Integer> out, int val, int len) {
        for (int i = len - 1; i >= 0; i--) out.add((val >> i) & 1);
    }

    private static final class Rendered {
        final byte[] luma; final int w, h;
        Rendered(byte[] luma, int w, int h) { this.luma = luma; this.w = w; this.h = h; }
    }

    private static Rendered render(QrCodeDecoder.BitMatrix m, int scale, int pad, boolean invert, boolean gradient) {
        int w = m.width * scale + pad * 2;
        int h = m.height * scale + pad * 2;
        byte[] luma = new byte[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int mx = (x - pad) / scale;
                int my = (y - pad) / scale;
                boolean dark = x >= pad && y >= pad && mx >= 0 && my >= 0 && mx < m.width && my < m.height && m.get(mx, my);
                if (invert) dark = !dark;
                int base = dark ? 24 : 236;
                if (gradient) {
                    int shift = (int) ((x * 55.0 / w) + (y * 35.0 / h) - 45);
                    base = Math.max(0, Math.min(255, base + shift));
                }
                luma[y * w + x] = (byte) base;
            }
        }
        return new Rendered(luma, w, h);
    }

    private static Rendered rotate90(Rendered src) {
        int nw = src.h, nh = src.w;
        byte[] out = new byte[nw * nh];
        for (int y = 0; y < src.h; y++)
            for (int x = 0; x < src.w; x++)
                out[x * nw + (src.h - 1 - y)] = src.luma[y * src.w + x];
        return new Rendered(out, nw, nh);
    }

    private static int[] embedInScreenshot(QrCodeDecoder.BitMatrix m, int sw, int sh, int scale) {
        int[] argb = new int[sw * sh];
        Arrays.fill(argb, 0xFF171820); // Dark app background
        int qrPx = m.width * scale;
        int box = qrPx + 48;
        int ox = (sw - box) / 2, oy = (sh - box) / 2;
        for (int y = oy; y < oy + box; y++)
            for (int x = ox; x < ox + box; x++)
                argb[y * sw + x] = 0xFFFFFFFF;
        int qx = ox + 24, qy = oy + 24;
        for (int y = 0; y < m.height; y++)
            for (int x = 0; x < m.width; x++)
                if (m.get(x, y))
                    for (int dy = 0; dy < scale; dy++)
                        for (int dx = 0; dx < scale; dx++)
                            argb[(qy + y * scale + dy) * sw + (qx + x * scale + dx)] = 0xFF101119;
        return argb;
    }
}
