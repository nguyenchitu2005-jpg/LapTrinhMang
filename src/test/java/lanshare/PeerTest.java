package lanshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** PeerClient và PeerServer nói chuyện thật qua TCP. */
class PeerTest {
    static final int P = Manifest.PIECE_SIZE;
    @TempDir Path tmp;
    final byte[] data = StoreTest.random(3 * P + 7);
    Store store;
    PeerServer server;
    Manifest m;

    @BeforeEach
    void start() throws IOException {
        store = new Store(tmp.resolve("data"));
        m = store.share(Files.write(tmp.resolve("đề thi.bin"), data));
        server = new PeerServer(store);
    }

    @AfterEach
    void stop() throws IOException {
        server.close();
        store.close();
    }

    private static PeerClient connect(PeerServer s) throws IOException {
        return new PeerClient(new InetSocketAddress(InetAddress.getLoopbackAddress(), s.port()));
    }

    @Test
    void bonLenhTrenCungMotKetNoi() throws IOException {
        Manifest unknown = Manifest.of(Files.write(tmp.resolve("x"), new byte[5]));
        try (PeerClient c = connect(server)) {
            assertEquals(store.list(), c.list());
            assertNull(c.manifest(unknown.id()));
            assertNull(c.have(unknown));
            assertNull(c.get(unknown, 0));
            Manifest got = c.manifest(m.id());
            assertEquals("đề thi.bin", got.name());
            assertEquals(4, c.have(got).cardinality());
            for (int i = 3; i >= 0; i--) assertArrayEquals(StoreTest.piece(data, i), c.get(got, i));
        }
    }

    @Test
    void nhieuKetNoiCungLuc() throws Exception {
        Callable<Void> job = () -> {
            try (PeerClient c = connect(server)) {
                for (int n = 0; n < 40; n++) assertArrayEquals(StoreTest.piece(data, n % 4), c.get(m, n % 4));
            }
            return null;
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (var f : pool.invokeAll(Collections.nCopies(8, job))) f.get();
        }
    }

    @Test
    void dongKetNoiKhiSaiMagicHoacLenhLa() throws IOException {
        for (int[] start : new int[][] {{0x47455420, Protocol.LIST}, {Protocol.MAGIC, 99}}) {
            try (Socket s = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                s.setSoTimeout(5_000);
                DataOutputStream out = new DataOutputStream(s.getOutputStream());
                out.writeInt(start[0]);
                out.writeByte(start[1]);
                int r;
                try {
                    r = s.getInputStream().read();
                } catch (SocketException e) {
                    r = -1; // đóng khi còn dữ liệu chưa đọc thì hệ điều hành gửi RST
                }
                assertEquals(-1, r);
            }
        }
    }

    @Test
    void tatMayPhatThiBenNhanBietNgay() throws IOException {
        try (PeerClient c = connect(server)) {
            c.list();
            server.close();
            long start = System.nanoTime();
            assertThrows(IOException.class, () -> c.get(m, 0));
            assertTrue(System.nanoTime() - start < 2_000_000_000L);
        }
    }

    @Test
    void gioiHanTocDoGui() throws IOException {
        System.setProperty("lanshare.uploadKBps", "4096");
        try (PeerServer slow = new PeerServer(store); PeerClient c = connect(slow)) {
            long start = System.nanoTime();
            for (int n = 0; n < 8; n++) c.get(m, n % 3);
            double seconds = (System.nanoTime() - start) / 1e9; // 8 MiB ở 4 MiB/s
            assertTrue(seconds > 1.7 && seconds < 3, "mất " + seconds + " giây");
        } finally {
            System.clearProperty("lanshare.uploadKBps");
        }
    }
}
