package lanshare;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/** Hằng số và định dạng gói tin. Mô tả từng byte nằm ở docs/GIAO_THUC.md. */
public final class Protocol {
    public static final int MAGIC = 0x4C534831; // "LSH1"
    public static final String UDP_GROUP = "239.77.77.77";
    public static final int UDP_PORT = 50505;
    public static final int TCP_PORT = 50506;

    public static final byte HELLO = 1, PING = 2, BYE = 3;
    public static final byte LIST = 1, MANIFEST = 2, HAVE = 3, GET = 4;
    public static final byte OK = 0, NOT_FOUND = 1;

    public static final int MAX_LIST = 10_000;

    private Protocol() {}

    /** Gói UDP. */
    public record Announce(byte type, UUID peerId, String name, int tcpPort) {
        public byte[] encode() throws IOException {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeInt(MAGIC);
            out.writeByte(type);
            out.writeLong(peerId.getMostSignificantBits());
            out.writeLong(peerId.getLeastSignificantBits());
            out.writeShort(tcpPort);
            out.writeUTF(Manifest.safeName(name));
            return bytes.toByteArray();
        }

        /** Báo IOException nếu gói không phải của chương trình này hoặc bị hỏng. */
        public static Announce decode(byte[] data, int length) throws IOException {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(data, 0, length));
            if (in.readInt() != MAGIC) throw new IOException("Sai magic");
            byte type = in.readByte();
            if (type < HELLO || type > BYE) throw new IOException("Loại gói UDP lạ: " + type);
            UUID peerId = new UUID(in.readLong(), in.readLong());
            int port = in.readUnsignedShort();
            if (port == 0) throw new IOException("Cổng TCP không hợp lệ");
            return new Announce(type, peerId, Manifest.safeName(in.readUTF()), port);
        }
    }

    /** Một dòng trong kết quả LIST. */
    public record FileInfo(String id, String name, long size) {}

    public static void writeId(DataOutput out, String id) throws IOException {
        out.write(HexFormat.of().parseHex(id));
    }

    public static String readId(DataInput in) throws IOException {
        byte[] id = new byte[Manifest.HASH_SIZE];
        in.readFully(id);
        return HexFormat.of().formatHex(id);
    }

    public static void writeList(DataOutput out, List<FileInfo> files) throws IOException {
        int n = Math.min(files.size(), MAX_LIST);
        out.writeInt(n);
        for (FileInfo f : files.subList(0, n)) {
            writeId(out, f.id());
            out.writeUTF(f.name());
            out.writeLong(f.size());
        }
    }

    public static List<FileInfo> readList(DataInput in) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > MAX_LIST) throw new IOException("Số tệp không hợp lệ: " + n);
        List<FileInfo> files = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            FileInfo f = new FileInfo(readId(in), Manifest.safeName(in.readUTF()), in.readLong());
            if (f.size() < 0 || f.size() > Manifest.MAX_SIZE) {
                throw new IOException("Kích thước tệp không hợp lệ: " + f.size());
            }
            files.add(f);
        }
        return files;
    }

    /** Hai bên đều biết số mảnh từ manifest nên không gửi độ dài bitmap. */
    public static void writeBitmap(DataOutput out, BitSet have, int pieces) throws IOException {
        out.write(Arrays.copyOf(have.toByteArray(), (pieces + 7) / 8));
    }

    public static BitSet readBitmap(DataInput in, int pieces) throws IOException {
        byte[] bytes = new byte[(pieces + 7) / 8];
        in.readFully(bytes);
        BitSet have = BitSet.valueOf(bytes);
        have.clear(pieces, bytes.length * 8); // bỏ các bit thừa ở byte cuối
        return have;
    }
}
