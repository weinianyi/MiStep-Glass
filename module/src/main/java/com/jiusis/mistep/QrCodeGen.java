package com.jiusis.mistep;

import java.nio.charset.StandardCharsets;

/**
 * 零依赖 QR 码生成器（按 ISO/IEC 18004 标准算法自实现）。
 *
 * <p>只做一件事：把文本按 UTF-8 字节模式、纠错等级 M 编码成模块矩阵。
 * 版本在 1~10 之间自动选最小能装下的；装不下（UTF-8 字节数超过
 * 版本 10-M 的容量 213 字节）返回 {@code null}。
 *
 * <p>返回的矩阵不含 quiet zone（四周留白），{@code true} = 黑模块，
 * {@code false} = 白模块，下标为 {@code [行][列]}（即 {@code [y][x]}），
 * 边长为 {@code 17 + 4 * 版本}（21~57）。绘制时请自行在四周留至少
 * 4 个模块宽的白边，否则扫码器可能识别不了。
 *
 * <p>限制：不写 ECI 段，UTF-8 字节直接进字节模式，主流扫码器
 * （微信、系统相机等）都能按 UTF-8 识别中文；极少数只认
 * ISO-8859-1 的老扫码器可能把中文读成乱码。只支持字节模式，
 * 纯数字/字母文本不会走更省空间的数字/字母模式，容量按字节算。
 */
final class QrCodeGen {

    private QrCodeGen() {
    }

    // 以下三张表按版本 1~10、纠错等级 M（下标 = 版本 - 1）。
    // 每块纠错码字数。
    private static final int[] EC_PER_BLOCK = {10, 16, 26, 18, 24, 16, 18, 22, 22, 26};
    // 数据分块：第 1 组块数 / 每块数据码字数，第 2 组块数 / 每块数据码字数
    // （第 2 组每块比第 1 组多 1 个数据码字；无第 2 组时块数为 0）。
    private static final int[] GROUP1_COUNT = {1, 1, 1, 2, 2, 4, 4, 2, 3, 4};
    private static final int[] GROUP1_DATA_LEN = {16, 28, 44, 32, 43, 27, 31, 38, 36, 43};
    private static final int[] GROUP2_COUNT = {0, 0, 0, 0, 0, 0, 0, 2, 2, 1};
    private static final int[] GROUP2_DATA_LEN = {0, 0, 0, 0, 0, 0, 0, 39, 37, 44};
    // 对齐图案中心坐标。
    private static final int[][] ALIGNMENT_CENTERS = {
            {},
            {6, 18},
            {6, 22},
            {6, 26},
            {6, 30},
            {6, 34},
            {6, 22, 38},
            {6, 24, 42},
            {6, 26, 46},
            {6, 28, 50},
    };
    // 数据位之后补的余数位个数。
    private static final int[] REMAINDER_BITS = {0, 7, 7, 7, 7, 7, 0, 0, 0, 0};

    /**
     * 编码文本为 QR 模块矩阵（无 quiet zone，true = 黑）。
     *
     * @param text 要编码的文本；空串可编码（版本 1）
     * @return 模块矩阵 {@code [y][x]}；text 为 null 或太长装不下时返回 null
     */
    static boolean[][] encode(String text) {
        if (text == null) {
            return null;
        }
        byte[] data = text.getBytes(StandardCharsets.UTF_8);

        int version = -1;
        int dataCapacityBits = 0;
        for (int v = 1; v <= 10; v++) {
            int capacityBits = dataCodewordCount(v) * 8;
            int headerBits = 4 + (v < 10 ? 8 : 16); // 模式指示符 + 字节数计数
            if (headerBits + data.length * 8 <= capacityBits) {
                version = v;
                dataCapacityBits = capacityBits;
                break;
            }
        }
        if (version < 0) {
            return null;
        }

        int[] dataCodewords = buildDataCodewords(data, version, dataCapacityBits);
        boolean[] finalBits = addErrorCorrectionAndInterleave(dataCodewords, version);
        return buildMatrix(finalBits, version);
    }

    private static int dataCodewordCount(int version) {
        int i = version - 1;
        return GROUP1_COUNT[i] * GROUP1_DATA_LEN[i]
                + GROUP2_COUNT[i] * GROUP2_DATA_LEN[i];
    }

    /** 拼数据位流：模式 + 计数 + 数据 + 终止符 + 对齐 + 填充字节，转成码字。 */
    private static int[] buildDataCodewords(byte[] data, int version, int capacityBits) {
        boolean[] bits = new boolean[capacityBits];
        int pos = 0;
        pos = appendBits(bits, pos, 0b0100, 4); // 字节模式
        pos = appendBits(bits, pos, data.length, version < 10 ? 8 : 16);
        for (byte b : data) {
            pos = appendBits(bits, pos, b & 0xFF, 8);
        }
        // 终止符最多 4 个 0（bits 默认 false，跳过即可），再补 0 对齐到整字节。
        pos += Math.min(4, capacityBits - pos);
        pos += (8 - pos % 8) % 8;
        // 交替填 0xEC / 0x11 直到填满。
        for (int pad = 0xEC; pos < capacityBits; pad ^= 0xEC ^ 0x11) {
            pos = appendBits(bits, pos, pad, 8);
        }

        int[] codewords = new int[capacityBits / 8];
        for (int i = 0; i < codewords.length; i++) {
            int value = 0;
            for (int j = 0; j < 8; j++) {
                value = (value << 1) | (bits[i * 8 + j] ? 1 : 0);
            }
            codewords[i] = value;
        }
        return codewords;
    }

    private static int appendBits(boolean[] bits, int pos, int value, int length) {
        for (int i = length - 1; i >= 0; i--) {
            bits[pos++] = ((value >>> i) & 1) != 0;
        }
        return pos;
    }

    /** 分块算纠错码，数据码字与纠错码字分别交织，最后补余数位。 */
    private static boolean[] addErrorCorrectionAndInterleave(int[] dataCodewords, int version) {
        int idx = version - 1;
        int ecLen = EC_PER_BLOCK[idx];
        int blockCount = GROUP1_COUNT[idx] + GROUP2_COUNT[idx];
        int[][] dataBlocks = new int[blockCount][];
        int[][] ecBlocks = new int[blockCount][];
        int offset = 0;
        for (int i = 0; i < blockCount; i++) {
            int len = i < GROUP1_COUNT[idx] ? GROUP1_DATA_LEN[idx] : GROUP2_DATA_LEN[idx];
            dataBlocks[i] = new int[len];
            System.arraycopy(dataCodewords, offset, dataBlocks[i], 0, len);
            offset += len;
            ecBlocks[i] = reedSolomonRemainder(dataBlocks[i], ecLen);
        }

        int totalCodewords = dataCodewords.length + ecLen * blockCount;
        boolean[] bits = new boolean[totalCodewords * 8 + REMAINDER_BITS[idx]];
        int pos = 0;
        int maxDataLen = Math.max(GROUP1_DATA_LEN[idx], GROUP2_DATA_LEN[idx]);
        for (int i = 0; i < maxDataLen; i++) {
            for (int[] block : dataBlocks) {
                if (i < block.length) {
                    pos = appendBits(bits, pos, block[i], 8);
                }
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int[] block : ecBlocks) {
                pos = appendBits(bits, pos, block[i], 8);
            }
        }
        // 余数位为 0，bits 默认 false，无需再写。
        return bits;
    }

    // ---- GF(256) 运算（本原多项式 x^8+x^4+x^3+x^2+1，即 0x11D） ----

    private static int gfMultiply(int x, int y) {
        int result = 0;
        for (int i = 7; i >= 0; i--) {
            result = (result << 1) ^ (((result >>> 7) & 1) != 0 ? 0x11D : 0);
            if (((y >>> i) & 1) != 0) {
                result ^= x;
            }
        }
        return result;
    }

    /** Reed-Solomon 纠错码：数据多项式除以生成多项式的余式。 */
    private static int[] reedSolomonRemainder(int[] data, int ecLen) {
        // 生成多项式 ∏(x - α^i)，i = 0..ecLen-1，α = 2；
        // 系数按次数从高到低存，首项系数恒为 1。
        int[] generator = {1};
        int root = 1;
        for (int i = 0; i < ecLen; i++) {
            int[] next = new int[generator.length + 1];
            for (int j = 0; j < generator.length; j++) {
                next[j] ^= generator[j];                          // 乘 x
                next[j + 1] ^= gfMultiply(generator[j], root);    // 乘 α^i
            }
            generator = next;
            root = gfMultiply(root, 2);
        }
        // 多项式长除法取余。
        int[] remainder = new int[ecLen];
        for (int b : data) {
            int factor = b ^ remainder[0];
            System.arraycopy(remainder, 1, remainder, 0, ecLen - 1);
            remainder[ecLen - 1] = 0;
            for (int j = 0; j < ecLen; j++) {
                remainder[j] ^= gfMultiply(generator[j + 1], factor);
            }
        }
        return remainder;
    }

    // ---- 矩阵绘制 ----

    private static boolean[][] buildMatrix(boolean[] dataBits, int version) {
        int size = 17 + 4 * version;
        boolean[][] modules = new boolean[size][size];
        boolean[][] function = new boolean[size][size];
        drawFunctionPatterns(modules, function, version);
        placeDataBits(modules, function, dataBits);

        // 8 种掩码逐个试，按标准罚分规则选总分最低的。
        boolean[][] best = null;
        int bestPenalty = Integer.MAX_VALUE;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] candidate = copyOf(modules);
            applyMask(candidate, function, mask);
            drawFormatBits(candidate, function, mask);
            int penalty = penaltyScore(candidate);
            if (penalty < bestPenalty) {
                bestPenalty = penalty;
                best = candidate;
            }
        }
        return best;
    }

    private static void drawFunctionPatterns(boolean[][] modules, boolean[][] function,
                                             int version) {
        int size = modules.length;
        // 时序图案（第 6 行 / 第 6 列黑白交替）。
        for (int i = 0; i < size; i++) {
            setFunction(modules, function, 6, i, i % 2 == 0);
            setFunction(modules, function, i, 6, i % 2 == 0);
        }
        // 三个定位图案（含一圈白色分隔带）。
        drawFinder(modules, function, 3, 3);
        drawFinder(modules, function, size - 4, 3);
        drawFinder(modules, function, 3, size - 4);
        // 对齐图案（与定位图案重叠的三个角跳过）。
        int[] centers = ALIGNMENT_CENTERS[version - 1];
        for (int cy : centers) {
            for (int cx : centers) {
                boolean corner = (cx == centers[0] && cy == centers[0])
                        || (cx == centers[0] && cy == centers[centers.length - 1])
                        || (cx == centers[centers.length - 1] && cy == centers[0]);
                if (!corner) {
                    drawAlignment(modules, function, cx, cy);
                }
            }
        }
        // 先用掩码 0 占位格式信息区（标记为功能模块），选定掩码后再重写。
        drawFormatBits(modules, function, 0);
        if (version >= 7) {
            drawVersionBits(modules, function, version);
        }
    }

    private static void drawFinder(boolean[][] modules, boolean[][] function, int cx, int cy) {
        for (int dy = -4; dy <= 4; dy++) {
            for (int dx = -4; dx <= 4; dx++) {
                int x = cx + dx;
                int y = cy + dy;
                if (x < 0 || x >= modules.length || y < 0 || y >= modules.length) {
                    continue;
                }
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                // dist 3 = 外框黑，2 = 白圈，0~1 = 中心黑块，4 = 分隔带白。
                setFunction(modules, function, x, y, dist != 2 && dist != 4);
            }
        }
    }

    private static void drawAlignment(boolean[][] modules, boolean[][] function, int cx, int cy) {
        for (int dy = -2; dy <= 2; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                int dist = Math.max(Math.abs(dx), Math.abs(dy));
                setFunction(modules, function, cx + dx, cy + dy, dist != 1);
            }
        }
    }

    /** 格式信息：纠错等级 M（指示位 00）+ 掩码号，BCH 纠错后异或固定掩码。 */
    private static void drawFormatBits(boolean[][] modules, boolean[][] function, int mask) {
        int size = modules.length;
        int data = mask; // 高 2 位是等级指示位，M = 00
        int rem = data;
        for (int i = 0; i < 10; i++) {
            rem = (rem << 1) ^ (((rem >>> 9) & 1) != 0 ? 0x537 : 0);
        }
        int bits = ((data << 10) | rem) ^ 0x5412;
        // 第一份，绕左上定位图案。
        for (int i = 0; i <= 5; i++) {
            setFunction(modules, function, 8, i, getBit(bits, i));
        }
        setFunction(modules, function, 8, 7, getBit(bits, 6));
        setFunction(modules, function, 8, 8, getBit(bits, 7));
        setFunction(modules, function, 7, 8, getBit(bits, 8));
        for (int i = 9; i < 15; i++) {
            setFunction(modules, function, 14 - i, 8, getBit(bits, i));
        }
        // 第二份，分散在右上与左下。
        for (int i = 0; i < 8; i++) {
            setFunction(modules, function, size - 1 - i, 8, getBit(bits, i));
        }
        for (int i = 8; i < 15; i++) {
            setFunction(modules, function, 8, size - 15 + i, getBit(bits, i));
        }
        setFunction(modules, function, 8, size - 8, true); // 固定黑模块
    }

    /** 版本信息（版本 ≥7 才有）：6 位版本号 + 12 位 BCH 纠错，写两份。 */
    private static void drawVersionBits(boolean[][] modules, boolean[][] function, int version) {
        int size = modules.length;
        int rem = version;
        for (int i = 0; i < 12; i++) {
            rem = (rem << 1) ^ (((rem >>> 11) & 1) != 0 ? 0x1F25 : 0);
        }
        int bits = (version << 12) | rem;
        for (int i = 0; i < 18; i++) {
            boolean bit = getBit(bits, i);
            setFunction(modules, function, size - 11 + i % 3, i / 3, bit);
            setFunction(modules, function, i / 3, size - 11 + i % 3, bit);
        }
    }

    private static boolean getBit(int value, int index) {
        return ((value >>> index) & 1) != 0;
    }

    private static void setFunction(boolean[][] modules, boolean[][] function,
                                    int x, int y, boolean dark) {
        modules[y][x] = dark;
        function[y][x] = true;
    }

    /** 数据位从右下角起、两列一组的之字形填入非功能模块（跳过第 6 列）。 */
    private static void placeDataBits(boolean[][] modules, boolean[][] function,
                                      boolean[] dataBits) {
        int size = modules.length;
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) {
                right = 5;
            }
            boolean upward = ((right + 1) & 2) == 0;
            for (int vert = 0; vert < size; vert++) {
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    int y = upward ? size - 1 - vert : vert;
                    if (!function[y][x]) {
                        modules[y][x] = i < dataBits.length && dataBits[i];
                        i++;
                    }
                }
            }
        }
    }

    private static void applyMask(boolean[][] modules, boolean[][] function, int mask) {
        int size = modules.length;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (function[y][x]) {
                    continue;
                }
                boolean flip;
                switch (mask) {
                    case 0: flip = (y + x) % 2 == 0; break;
                    case 1: flip = y % 2 == 0; break;
                    case 2: flip = x % 3 == 0; break;
                    case 3: flip = (y + x) % 3 == 0; break;
                    case 4: flip = (y / 2 + x / 3) % 2 == 0; break;
                    case 5: flip = (y * x) % 2 + (y * x) % 3 == 0; break;
                    case 6: flip = ((y * x) % 2 + (y * x) % 3) % 2 == 0; break;
                    default: flip = ((y + x) % 2 + (y * x) % 3) % 2 == 0; break;
                }
                if (flip) {
                    modules[y][x] = !modules[y][x];
                }
            }
        }
    }

    // ---- 掩码罚分（标准四条规则，分越低越好） ----

    private static int penaltyScore(boolean[][] m) {
        int size = m.length;
        int score = 0;
        // 规则 1：行 / 列里长度 ≥5 的同色连段。
        for (int y = 0; y < size; y++) {
            score += runPenalty(m[y]);
        }
        for (int x = 0; x < size; x++) {
            boolean[] column = new boolean[size];
            for (int y = 0; y < size; y++) {
                column[y] = m[y][x];
            }
            score += runPenalty(column);
        }
        // 规则 2：2x2 同色块。
        for (int y = 0; y < size - 1; y++) {
            for (int x = 0; x < size - 1; x++) {
                if (m[y][x] == m[y][x + 1] && m[y][x] == m[y + 1][x]
                        && m[y][x] == m[y + 1][x + 1]) {
                    score += 3;
                }
            }
        }
        // 规则 3：形如 1011101 且一侧有 4 个白模块的图案（像定位图案）。
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                if (x + 11 <= size && isFinderLike(m, x, y, 1, 0)) {
                    score += 40;
                }
                if (y + 11 <= size && isFinderLike(m, x, y, 0, 1)) {
                    score += 40;
                }
            }
        }
        // 规则 4：黑模块占比偏离 50% 的程度。
        int dark = 0;
        for (boolean[] row : m) {
            for (boolean cell : row) {
                if (cell) {
                    dark++;
                }
            }
        }
        int total = size * size;
        int k = (Math.abs(dark * 20 - total * 10) + total - 1) / total - 1;
        score += k * 10;
        return score;
    }

    private static int runPenalty(boolean[] line) {
        int score = 0;
        int runLength = 1;
        for (int i = 1; i <= line.length; i++) {
            if (i < line.length && line[i] == line[i - 1]) {
                runLength++;
            } else {
                if (runLength >= 5) {
                    score += 3 + (runLength - 5);
                }
                runLength = 1;
            }
        }
        return score;
    }

    /** 检查从 (x,y) 沿方向的 11 个模块是否为 10111010000 或 00001011101。 */
    private static boolean isFinderLike(boolean[][] m, int x, int y, int dx, int dy) {
        int bits = 0;
        for (int i = 0; i < 11; i++) {
            bits = (bits << 1) | (m[y + dy * i][x + dx * i] ? 1 : 0);
        }
        return bits == 0b10111010000 || bits == 0b00001011101;
    }

    private static boolean[][] copyOf(boolean[][] modules) {
        boolean[][] copy = new boolean[modules.length][];
        for (int i = 0; i < modules.length; i++) {
            copy[i] = modules[i].clone();
        }
        return copy;
    }
}
