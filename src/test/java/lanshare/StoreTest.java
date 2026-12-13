package lanshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StoreTest {
    static final int P = Manifest.PIECE_SIZE;
    @TempDir Path tmp;

    static byte[] random(int size) {
        byte[] data = new byte[size];
        new Random(size).nextBytes(data);
        return data;
    }

    static byte[] piece(byte[] data, int i) {
        return Arrays.copyOfRange(data, i * P, Math.min(data.length, (i + 1) * P));
    }

    private Path source(String name, byte[] data) throws IOException {
        return Files.write(Files.createDirectories(tmp.resolve("src")).resolve(name), data);
    }

    private Store open() throws IOException { return new Store(tmp.resolve("data")); }

    private static BitSet bits(int... on) {
        BitSet b = new BitSet();
        for (int i : on) b.set(i);
        return b;
    }

    @Test
    void chiaSeVaNapLaiSauKhiMoLai() throws IOException {
        byte[] data = random(2 * P + 7);
        Path file = source("a.bin", data);
        Manifest m;
        try (Store s = open()) {
            m = s.share(file);
            assertEquals(m.id(), s.share(file).id());
        }
        try (Store s = open()) {
            assertEquals(List.of(new Protocol.FileInfo(m.id(), "a.bin", data.length)), s.list());
            assertEquals(bits(0, 1, 2), s.have(m.id()));
            for (int i = 0; i < 3; i++) assertArrayEquals(piece(data, i), s.readPiece(m.id(), i));
            assertNull(s.readPiece(m.id(), 3));
            assertNull(s.readPiece(m.id(), -1));
            assertNull(s.readPiece("00", 0));
            s.cancel(m.id()); // ngừng chia sẻ nhưng không xóa tệp của người dùng
            assertTrue(s.list().isEmpty());
            assertTrue(Files.exists(file));
        }
    }

    @Test
    void ngungChiaSeKhiTepGocBiSuaHoacXoa() throws IOException {
        Path a = source("a", random(10));
        Path b = source("b", random(20));
        try (Store s = open()) {
            String ida = s.share(a).id();
            String idb = s.share(b).id();
            Files.setLastModifiedTime(a, FileTime.fromMillis(1_000_000));
            Files.delete(b);
            assertNull(s.readPiece(ida, 0));
            assertNull(s.manifest(idb));
            assertTrue(s.list().isEmpty());
        }
    }

    @Test
    void taiTungManhRoiHoanTatKhongGhiDe() throws IOException {
        byte[] data = random(2 * P + 7);
        Manifest m = Manifest.of(source("a.bin", data));
        try (Store s = open()) {
            Files.writeString(tmp.resolve("data/a.bin"), "tệp có sẵn");
            s.begin(m);
            s.begin(m);
            assertTrue(s.list().isEmpty(), "tệp dở không nằm trong danh sách");
            assertEquals(1, s.unfinished().size());
            assertTrue(s.writePiece(m.id(), 2, piece(data, 2)));
            assertFalse(s.writePiece(m.id(), 0, new byte[P]));
            assertEquals(bits(2), s.have(m.id()));
            assertArrayEquals(piece(data, 2), s.readPiece(m.id(), 2), "vừa tải vừa phát");
            assertNull(s.readPiece(m.id(), 0));
            assertThrows(IOException.class, () -> s.finish(m.id()));
            assertTrue(s.writePiece(m.id(), 0, piece(data, 0)));
            assertTrue(s.writePiece(m.id(), 1, piece(data, 1)));
            Path done = s.finish(m.id());
            assertEquals("a (1).bin", done.getFileName().toString());
            assertArrayEquals(data, Files.readAllBytes(done));
            assertEquals("tệp có sẵn", Files.readString(tmp.resolve("data/a.bin")));
            assertTrue(s.writePiece(m.id(), 1, piece(data, 1)), "mảnh trùng đến muộn");
            assertEquals(done, s.finish(m.id()));
            assertThrows(IOException.class, () -> s.begin(m));
            assertTrue(s.unfinished().isEmpty());
        }
        try (Store s = open()) {
            assertEquals(1, s.list().size());
            assertArrayEquals(piece(data, 1), s.readPiece(m.id(), 1));
        }
    }

    @Test
    void moLaiChiMatDungManhHong() throws IOException {
        byte[] data = random(3 * P + 7);
        Manifest m = Manifest.of(source("a.bin", data));
        try (Store s = open()) {
            s.begin(m);
            for (int i : new int[] {0, 1, 3}) s.writePiece(m.id(), i, piece(data, i));
        }
        try (RandomAccessFile f = new RandomAccessFile(tmp.resolve("data/meta/" + m.id() + ".part").toFile(), "rw")) {
            f.seek(P + 100);
            f.write(~data[P + 100]);
        }
        try (Store s = open()) {
            assertEquals(m.id(), s.unfinished().get(0).id());
            assertEquals(bits(0, 3), s.have(m.id()));
        }
    }

    @Test
    void matDienGiuaLucDoiTenVanTaiTiepDuoc() throws IOException {
        byte[] data = random(P + 7);
        Path file = source("a.bin", data);
        Manifest m;
        try (Store s = open()) {
            m = s.share(file); // meta đã có đường dẫn đích
        }
        Files.write(tmp.resolve("data/meta/" + m.id() + ".part"), data); // nhưng .part chưa kịp đổi tên
        try (Store s = open()) {
            assertEquals(1, s.unfinished().size());
            assertArrayEquals(data, Files.readAllBytes(s.finish(m.id())));
        }
    }

    @Test
    void huyXoaSachVaTepRongVanTaiDuoc() throws IOException {
        Manifest m = Manifest.of(source("a.bin", random(P)));
        Manifest empty = Manifest.of(source("rong.txt", new byte[0]));
        try (Store s = open()) {
            s.begin(m);
            s.cancel(m.id());
            assertThrows(IOException.class, () -> s.writePiece(m.id(), 0, random(P)));
            try (var files = Files.list(tmp.resolve("data/meta"))) {
                assertEquals(List.of("lock"), files.map(p -> p.getFileName().toString()).toList());
            }
            s.begin(empty);
            assertEquals(0, Files.size(s.finish(empty.id())));
        }
    }

    @Test
    void metaHongKhongChanKhoiDongVaThuMucChiMoMotLan() throws IOException {
        Manifest m;
        try (Store s = open()) {
            m = s.share(source("a.bin", random(P)));
            assertThrows(IOException.class, this::open);
        }
        Files.write(tmp.resolve("data/meta/" + "ab".repeat(32) + ".meta"), new byte[] {0, 1, 2});
        try (Store s = open()) {
            assertEquals(1, s.list().size());
            assertEquals(m.id(), s.list().get(0).id());
        }
    }
}
