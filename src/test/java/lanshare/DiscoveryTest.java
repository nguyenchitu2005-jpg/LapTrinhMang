package lanshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lanshare.Protocol.Announce;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DiscoveryTest {
    private int udpPort;

    @BeforeEach
    void pickPort() throws IOException {
        try (DatagramSocket s = new DatagramSocket()) {
            udpPort = s.getLocalPort();
        }
    }

    private static void waitFor(BooleanSupplier ok) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L; // kịch bản 1: thấy nhau trong 5 giây
        while (!ok.getAsBoolean()) {
            assertTrue(System.nanoTime() < end, "quá 5 giây");
            Thread.sleep(20);
        }
    }

    private static List<String> names(Discovery d) {
        return d.peers().stream().map(Peer::name).sorted().toList();
    }

    @Test
    void baMayThayNhauVaBietKhiMotMayThoat() throws Exception {
        try (Discovery a = new Discovery("A", 1001, udpPort);
                Discovery b = new Discovery("B", 1002, udpPort)) {
            Discovery c = new Discovery("C", 1003, udpPort);
            waitFor(() -> names(a).equals(List.of("B", "C")));
            waitFor(() -> names(b).equals(List.of("A", "C")));
            waitFor(() -> names(c).equals(List.of("A", "B")));
            assertEquals(List.of(1002, 1003), a.peers().stream().map(p -> p.address().getPort()).sorted().toList());
            c.close();
            c.close();
            waitFor(() -> names(a).equals(List.of("B")));
        }
    }

    @Test
    void traLoiPingVaKhongChetViGoiHong() throws Exception {
        InetSocketAddress target = new InetSocketAddress(InetAddress.getLoopbackAddress(), udpPort);
        try (Discovery d = new Discovery("A", 1001, udpPort);
                DatagramSocket raw = new DatagramSocket(0, InetAddress.getLoopbackAddress())) {
            raw.setSoTimeout(5_000);
            raw.send(new DatagramPacket(new byte[] {1, 2, 3}, 3, target));
            byte[] ping = new Announce(Protocol.PING, UUID.randomUUID(), "Nhập tay", 2002).encode();
            raw.send(new DatagramPacket(ping, ping.length, target));
            DatagramPacket reply = new DatagramPacket(new byte[1500], 1500);
            raw.receive(reply);
            Announce hello = Announce.decode(reply.getData(), reply.getLength());
            assertEquals(Protocol.HELLO, hello.type());
            assertEquals(1001, hello.tcpPort());
            assertEquals(List.of("Nhập tay"), names(d));
        }
    }

    @Test
    void guiPingToiIpNhapTay() throws Exception {
        InetAddress other = InetAddress.getByName("127.0.0.2");
        DatagramSocket raw = new DatagramSocket(null);
        raw.setReuseAddress(true);
        raw.bind(new InetSocketAddress(other, udpPort));
        raw.setSoTimeout(8_000);
        try (raw; Discovery d = new Discovery("A", 1001, udpPort)) {
            d.addManual(other);
            DatagramPacket p = new DatagramPacket(new byte[1500], 1500);
            Announce a;
            do {
                raw.receive(p);
                a = Announce.decode(p.getData(), p.getLength());
            } while (a.type() != Protocol.PING);
            assertEquals("A", a.name());
        }
    }
}
