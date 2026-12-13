package lanshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ManifestTest {
    static final int P = Manifest.PIECE_SIZE;
    @TempDir Path dir;

    private Path file(String name, byte[] data) throws IOException {
        return Files.write(dir.resolve(name), data);
    }

    private static byte[] random(int size) {
        byte[] data = new byte[size];
        new Random(size).nextBytes(data);
        return data;
    }

    private static byte[] bytes(Manifest m) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        m.write(new DataOutputStream(out));
        return out.toByteArray();
    }

    private static Manifest parse(byte[] data, String id) throws IOException {
        return Manifest.read(new DataInputStream(new ByteArrayInputStream(data)), id);
    }

    @ParameterizedTest
    @CsvSource({"0,0", "1,1", "1048575,1", "1048576,1", "1048577,2", "2621440,3"})
    void chiaManhVaKiemTraTungManh(int size, int pieces) throws IOException {
        byte[] data = random(size);
        Manifest m = Manifest.of(file("a.bin", data));
        assertEquals(size, m.size());
        assertEquals(pieces, m.pieces());
        int total = 0;
        for (int i = 0; i < pieces; i++) {
            byte[] piece = Arrays.copyOfRange(data, i * P, i * P + m.pieceLength(i));
            total += piece.length;
            assertTrue(m.verify(i, piece));
            assertFalse(m.verify(i, Arrays.copyOf(piece, piece.length - 1)));
            piece[piece.length / 2] ^= 1;
            assertFalse(m.verify(i, piece));
        }
        assertEquals(size, total);
        assertThrows(IndexOutOfBoundsException.class, () -> m.pieceLength(pieces));
        assertThrows(IndexOutOfBoundsException.class, () -> m.pieceLength(-1));
    }

    @Test
    void idChiPhuThuocNoiDung() throws IOException {
        byte[] data = random(P + 5);
        Manifest a = Manifest.of(file("a.bin", data));
        assertEquals(a.id(), Manifest.of(file("b.bin", data)).id());
        data[P + 1] ^= 1;
        assertNotEquals(a.id(), Manifest.of(file("c.bin", data)).id());
    }

    @Test
    void ghiRoiDocLai() throws IOException {
        Manifest a = Manifest.of(file("Báo cáo.pdf", random(P + 5)));
        Manifest b = parse(bytes(a), a.id());
        assertEquals("Báo cáo.pdf", b.name());
        assertEquals(a.size(), b.size());
        assertArrayEquals(bytes(a), bytes(b));
    }

    @Test
    void tuChoiManifestBiSua() throws IOException {
        Manifest m = Manifest.of(file("a", random(P + 5)));
        byte[] good = bytes(m);
        int sizeEnd = 2 + 1 + 8; // UTF "a" + size
        for (int at : new int[] {sizeEnd - 1, sizeEnd, good.length - 1}) {
            byte[] bad = good.clone();
            bad[at] ^= 1;
            assertThrows(IOException.class, () -> parse(bad, m.id()));
        }
        assertThrows(IOException.class, () -> parse(Arrays.copyOf(good, good.length - 1), m.id()));
    }

    @ParameterizedTest
    @ValueSource(longs = {-1, Long.MIN_VALUE, Long.MAX_VALUE, Manifest.MAX_SIZE + 1})
    void tuChoiKichThuocVoLy(long size) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(out);
        d.writeUTF("a");
        d.writeLong(size);
        IOException e = assertThrows(IOException.class, () -> parse(out.toByteArray(), "00"));
        assertTrue(e.getMessage().startsWith("Kích thước"), e.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"..\\..\\x", "../../etc/passwd", "C:\\Windows\\a.dll", "a.txt:ads", "..", ".", "",
            "   ", "CON", "con.txt", "NUL .log", "LPT1", "COM¹", "a.txt. . ", "a\0b", "a\nb", "\u202Etxt.exe"})
    void tenNguyHiemThanhTenAnToan(String raw) throws IOException {
        String safe = Manifest.safeName(raw);
        Path p = dir.resolve(safe).normalize();
        assertEquals(dir, p.getParent());
        assertEquals(safe, p.getFileName().toString());
        assertEquals(safe, Manifest.safeName(safe));
        // Ghi thật: tên thiết bị hoặc tên bị Windows cắt đuôi sẽ không xuất hiện trong thư mục.
        Files.write(p, new byte[] {1});
        try (var files = Files.list(dir)) {
            assertEquals(safe, files.findFirst().orElseThrow().getFileName().toString());
        }
    }

    @Test
    void tenBinhThuongGiuNguyenVaTenDaiGiuDuoi() {
        for (String s : new String[] {"Báo cáo (1).docx", ".gitignore", "console.txt", "a.tar.gz"}) {
            assertEquals(s, Manifest.safeName(s));
        }
        String s = Manifest.safeName("x".repeat(500) + ".mp4");
        assertEquals(200, s.length());
        assertTrue(s.endsWith("x.mp4"));
    }
}
