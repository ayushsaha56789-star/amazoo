package app.shop.media;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Finds one number in a JPEG: how the phone was held (1 to 8, where 1 means upright). */
final class Exif {

    private static final int ORIENTATION = 0x0112;

    private Exif() {}

    static int orientation(byte[] file) {
        try {
            return find(file);
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            return 1;
        }
    }

    private static int find(byte[] f) {
        if (f.length < 4 || u16(f, 0) != 0xFFD8) {
            return 1;
        }
        for (int at = 2; at + 4 <= f.length;) {
            int marker = u16(f, at);
            int length = u16(f, at + 2);
            if (marker >> 8 != 0xFF || marker == 0xFFDA || length < 2) {
                return 1;
            }
            if (marker == 0xFFE1 && length > 16 && f[at + 4] == 'E' && f[at + 5] == 'x' && f[at + 6] == 'i' && f[at + 7] == 'f') {
                return fromTiff(ByteBuffer.wrap(f, at + 10, length - 8).slice());
            }
            at += 2 + length;
        }
        return 1;
    }

    private static int fromTiff(ByteBuffer b) {
        b.order(b.getShort(0) == 0x4949 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
        int table = b.getInt(4);
        int entries = b.getShort(table) & 0xFFFF;
        for (int i = 0; i < entries; i++) {
            int at = table + 2 + 12 * i;
            if ((b.getShort(at) & 0xFFFF) == ORIENTATION) {
                return b.getShort(at + 8) & 0xFFFF;
            }
        }
        return 1;
    }

    private static int u16(byte[] f, int at) {
        return (f[at] & 255) << 8 | f[at + 1] & 255;
    }
}
