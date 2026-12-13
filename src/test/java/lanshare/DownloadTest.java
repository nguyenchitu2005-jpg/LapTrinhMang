package lanshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;
import lanshare.Download.State;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Nhiều peer thật nói chuyện qua TCP trong một tiến trình. Danh sách peer do kiểm thử điều khiển. */
class DownloadTest {
    static final int P = Manifest.PIECE_SIZE;
    @TempDir Path tmp;
    final byte[] data = StoreTest.random(12 * P + 7);
    final List<AutoCloseable> open = new ArrayList<>();
    final List<Peer> online = new CopyOnWriteArrayList<>();
    Manifest m;
    Store target;

    @BeforeEach
    void start() throws IOException {
        m = Manifest.of(Files.write(tmp.resolve("phim.bin"), data));
        target = store("nhan");
    }

    @AfterEach
    void stop() throws Exception {
        System.clearProperty("lanshare.uploadKBps");
        for (AutoCloseable c : open.reversed()) c.close();
    }

    private Store store(String name) throws IOException {
        Store s = new Store(tmp.resolve(name));
        open.add(s);
        return s;
    }

    private PeerServer serve(Store s) throws IOException {
        PeerServer server = new PeerServer(s);
        open.add(server);
        return server;
    }

    private static Peer peer(String name, PeerServer s) {
        return new Peer(UUID.randomUUID(), name, new InetSocketAddress(InetAddress.getLoopbackAddress(), s.port()));
    }

    /** Một máy có sẵn toàn bộ tệp. */
    private PeerServer seed(String name) throws IOException {
        Store s = store(name);
        s.share(tmp.resolve("phim.bin"));
        return serve(s);
    }

    private Download download(Store into) {
        Download d = new Download(m, into, () -> online);
        open.add(d::pause);
        return d;
    }

    private static void limit(int kbps) { System.setProperty("lanshare.uploadKBps", "" + kbps); }

    private static void waitFor(int seconds, BooleanSupplier ok) throws InterruptedException {
        long end = System.nanoTime() + seconds * 1_000_000_000L;
        while (!ok.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "quá " + seconds + " giây");
            Thread.sleep(10);
        }
    }

    private void assertComplete(Download d, String dir) throws Exception {
        waitFor(20, () -> d.status().state() == State.DONE);
        assertArrayEquals(data, Files.readAllBytes(tmp.resolve(dir).resolve("phim.bin")));
        Download.Status s = d.status();
        assertEquals(data.length, s.done());
    }

    private static long total(Download d) {
        return d.status().bytesBySource().values().stream().mapToLong(Long::longValue).sum();
    }

    @Test
    void baNguonCungGopSuc() throws Exception {
        limit(4096);
        for (String n : List.of("A", "B", "C")) online.add(peer(n, seed(n)));
        Download d = download(target);
        d.start();
        assertComplete(d, "nhan");
        assertEquals(3, d.status().bytesBySource().size(), d.status().toString());
        assertEquals(data.length, total(d), "mảnh tải trùng không được đếm hai lần");
        assertEquals(d.status().bytesBySource().keySet(), new HashSet<>(List.of(d.pieceSources())), "bản đồ mảnh khớp với số byte từng máy");
        assertEquals(1, target.list().size(), "tải xong thì tự chia sẻ lại");
    }

    @Test
    void batDauNgayKhongDoiNhipGiamSat() throws Exception {
        online.add(peer("A", seed("A")));
        Download d = download(target);
        d.start();
        assertComplete(d, "nhan");
        assertTrue(d.status().seconds() < 1.5, "mất " + d.status().seconds() + " giây");
    }

    @Test
    void tatMotNguonGiuaChungVanXong() throws Exception {
        limit(4096);
        PeerServer a = seed("A");
        online.add(peer("A", a));
        online.add(peer("B", seed("B")));
        Download d = download(target);
        d.start();
        waitFor(10, () -> d.status().bytesBySource().size() == 2);
        a.close();
        assertComplete(d, "nhan");
    }

    @Test
    void choNguonRoiTuTiepTucKhiNguonXuatHien() throws Exception {
        limit(4096);
        Download d = download(target);
        d.start();
        assertEquals(State.WAITING, d.status().state());
        PeerServer a = seed("A");
        online.add(peer("A", a));
        waitFor(10, () -> d.status().done() > 2 * P);
        a.close();
        online.clear();
        waitFor(10, () -> d.status().state() == State.WAITING);
        long kept = d.status().done();
        assertTrue(kept > 2 * P && kept < data.length);
        online.add(peer("A moi", seed("A2")));
        assertComplete(d, "nhan");
        assertEquals(data.length, total(d), "không tải lại mảnh đã có");
    }

    @Test
    void loaiNguonGuiDuLieuSai() throws Exception {
        Path bad = Files.write(tmp.resolve("ban-sao.bin"), data);
        Store s = store("xau");
        s.share(bad);
        FileTime time = Files.getLastModifiedTime(bad);
        Files.write(bad, new byte[data.length]); // cùng kích thước và thời gian nên máy phát không biết
        Files.setLastModifiedTime(bad, time);
        online.add(peer("Xau", serve(s)));
        Download d = download(target);
        d.start();
        Thread.sleep(3_000);
        assertEquals(0, d.status().done());
        assertEquals(State.WAITING, d.status().state(), "đã loại nguồn xấu, không tải mãi");
        online.add(peer("Tot", seed("Tot")));
        assertComplete(d, "nhan");
        assertEquals(List.of("Tot"), d.status().bytesBySource().keySet().stream().map(k -> k.split(":")[0]).toList());
    }

    @Test
    void nguonImLangKhongGiuChanCaTep() throws Exception {
        try (SilentSource silent = new SilentSource(m, false)) {
            online.add(silent.peer());
            limit(8192);
            Download d = download(target);
            d.start();
            silent.lost.get();
            online.add(peer("A", seed("A")));
            waitFor(9, () -> d.status().state() == State.DONE); // nhanh hơn thời gian chờ đọc 10 giây
            assertComplete(d, "nhan");
        }
    }

    @Test
    void mayGocRoiDiHaiMayDoTuHoanThienChoNhau() throws Exception {
        Store other = store("nhan2");
        target.begin(m);
        other.begin(m);
        for (int i = 0; i < m.pieces(); i++) {
            (i % 2 == 0 ? target : other).writePiece(m.id(), i, StoreTest.piece(data, i));
        }
        online.add(peer("1", serve(target)));
        online.add(peer("2", serve(other)));
        Download d1 = download(target);
        Download d2 = download(other);
        d1.start();
        d2.start();
        assertComplete(d1, "nhan");
        assertComplete(d2, "nhan2");
    }

    @Test
    void tamDungTiepTucVaHuy() throws Exception {
        limit(4096);
        online.add(peer("A", seed("A")));
        Download d = download(target);
        d.start();
        waitFor(10, () -> d.status().done() >= 2 * P);
        d.pause();
        assertEquals(State.PAUSED, d.status().state());
        long kept = d.status().done();
        Thread.sleep(700);
        assertEquals(kept, d.status().done());
        d.start();
        waitFor(10, () -> d.status().done() > kept);
        d.cancel();
        assertTrue(target.unfinished().isEmpty());
        try (var files = Files.list(tmp.resolve("nhan/meta"))) {
            assertEquals(1, files.count(), "chỉ còn tệp khóa");
        }
    }

    @Test
    void moLaiChuongTrinhTaiTiepPhanConThieu() throws Exception {
        limit(4096);
        online.add(peer("A", seed("A")));
        Download first = download(target);
        first.start();
        waitFor(10, () -> first.status().done() >= 4 * P);
        first.pause();
        long kept = first.status().done();
        target.close();
        Store reopened = store("nhan");
        assertEquals(m.id(), reopened.unfinished().get(0).id());
        Download d = download(reopened);
        d.start();
        assertComplete(d, "nhan");
        assertTrue(total(d) <= data.length - kept, "tải lại " + total(d) + " byte");
        long before = List.of(d.pieceSources()).stream().filter(Download.BEFORE::equals).count();
        assertTrue(before >= 4 && before < m.pieces(), "số mảnh đã có từ trước: " + before);
    }

    @Test
    void loiGhiDiaThiBaoLoiVaGiuMayChay() throws Exception {
        limit(4096);
        online.add(peer("A", seed("A")));
        Download d = download(target);
        d.start();
        waitFor(10, () -> d.status().done() >= P);
        target.close(); // mọi lệnh ghi sau đây đều lỗi, giống như đĩa đầy
        waitFor(10, () -> d.status().state() == State.FAILED);
        assertTrue(d.status().error().startsWith("Không ghi được đĩa"));
        assertTrue(d.status().done() >= P);
    }

    @Test
    void tepRong() throws Exception {
        Manifest empty = Manifest.of(Files.write(tmp.resolve("rong.txt"), new byte[0]));
        Download d = new Download(empty, target, List::of);
        d.start();
        waitFor(5, () -> d.status().state() == State.DONE);
        assertEquals(0, Files.size(tmp.resolve("nhan/rong.txt")));
    }

    @Test
    void timManifestBoQuaMayHong() throws Exception {
        PeerServer dead = seed("chet");
        Peer deadPeer = peer("chet", dead);
        Peer good = peer("A", seed("A")); // mở trước khi đóng máy kia, để không dùng lại cổng của nó
        dead.close();
        assertEquals(m.id(), Download.findManifest(m.id(), List.of(deadPeer, good)).id());
        assertThrows(IOException.class, () -> Download.findManifest(m.id(), List.of(deadPeer)));
    }
}
