package lanshare;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;

/** Mô tả một tệp: tên, kích thước và SHA-256 của từng mảnh. Không đổi sau khi tạo. */
public final class Manifest {
    public static final int PIECE_SIZE = 1 << 20;
    public static final int HASH_SIZE = 32;
    public static final int MAX_PIECES = 100_000;
    public static final long MAX_SIZE = (long) MAX_PIECES * PIECE_SIZE;
    private static final int MAX_NAME = 200;

    private final String id;
    private final String name;
    private final long size;
    private final byte[] hashes;

    private Manifest(String name, long size, byte[] hashes) {
        this.name = safeName(name);
        this.size = size;
        this.hashes = hashes;
        // Tên không nằm trong id: cùng nội dung mà khác tên vẫn là cùng một tệp.
        MessageDigest sha = sha256();
        sha.update(ByteBuffer.allocate(Long.BYTES).putLong(size).array());
        this.id = HexFormat.of().formatHex(sha.digest(hashes));
    }

    /** Băm một tệp trên đĩa. Chạy lâu với tệp lớn, không gọi trên luồng giao diện. */
    public static Manifest of(Path file) throws IOException {
        long size = Files.size(file);
        checkSize(size);
        byte[] hashes = new byte[pieceCount(size) * HASH_SIZE];
        byte[] buf = new byte[PIECE_SIZE];
        MessageDigest sha = sha256();
        long total = 0;
        try (InputStream in = Files.newInputStream(file)) {
            for (int at = 0; at < hashes.length; at += HASH_SIZE) {
                int n = in.readNBytes(buf, 0, PIECE_SIZE);
                total += n;
                sha.update(buf, 0, n);
                System.arraycopy(sha.digest(), 0, hashes, at, HASH_SIZE);
            }
            if (total != size || in.read() != -1) {
                throw new IOException("Tệp bị thay đổi trong lúc băm: " + file);
            }
        }
        return new Manifest(file.getFileName().toString(), size, hashes);
    }

    public void write(DataOutput out) throws IOException {
        out.writeUTF(name);
        out.writeLong(size);
        out.write(hashes);
    }

    /** Đọc manifest từ mạng hoặc đĩa; báo lỗi nếu nội dung không khớp với id mong đợi. */
    public static Manifest read(DataInput in, String expectedId) throws IOException {
        String name = in.readUTF();
        long size = in.readLong();
        checkSize(size);
        byte[] hashes = new byte[pieceCount(size) * HASH_SIZE];
        in.readFully(hashes);
        Manifest m = new Manifest(name, size, hashes);
        if (!m.id.equals(expectedId)) {
            throw new IOException("Manifest không khớp với fileId " + expectedId);
        }
        return m;
    }

    /** 64 ký tự hex thường. */
    public String id() { return id; }

    /** Đã làm sạch, dùng được làm tên tệp trên đĩa. */
    public String name() { return name; }

    public long size() { return size; }

    public int pieces() { return pieceCount(size); }

    public int pieceLength(int index) {
        if (index < 0 || index >= pieces()) throw new IndexOutOfBoundsException(index);
        return (int) Math.min(PIECE_SIZE, size - (long) index * PIECE_SIZE);
    }

    public boolean verify(int index, byte[] data) {
        if (data.length != pieceLength(index)) return false;
        int at = index * HASH_SIZE;
        return Arrays.equals(sha256().digest(data), 0, HASH_SIZE, hashes, at, at + HASH_SIZE);
    }

    /** Biến tên lấy từ mạng thành một tên tệp an toàn, không chứa đường dẫn. */
    public static String safeName(String raw) {
        // \p{Cf} gồm ký tự đảo chiều chữ, có thể làm "exe" trông như "txt".
        String s = raw.replaceAll("[\\\\/:*?\"<>|\\p{Cc}\\p{Cf}]", "_");
        if (s.length() > MAX_NAME) {
            int dot = s.lastIndexOf('.');
            String ext = dot >= 0 && s.length() - dot <= 20 ? s.substring(dot) : "";
            s = s.substring(0, MAX_NAME - ext.length()) + ext;
        }
        s = s.replaceAll("[. ]+$", "");
        // Windows coi "CON.txt" cũng là thiết bị CON.
        if (s.isEmpty() || s.matches("(?i)(CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(COM|LPT)[0-9¹²³]) *(\\..*)?")) {
            s = "_" + s;
        }
        return s;
    }

    private static void checkSize(long size) throws IOException {
        if (size < 0 || size > MAX_SIZE) throw new IOException("Kích thước tệp không hỗ trợ: " + size);
    }

    private static int pieceCount(long size) {
        return (int) ((size + PIECE_SIZE - 1) / PIECE_SIZE);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e); // mọi JDK đều bắt buộc có SHA-256
        }
    }
}
