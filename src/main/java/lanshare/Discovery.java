package lanshare;

import java.io.Closeable;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.net.SocketAddress;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lanshare.Protocol.Announce;

/** Tự phát hiện các máy khác trong LAN bằng UDP multicast, không cần máy chủ. */
public final class Discovery implements Closeable {
    private static final int HELLO_MS = 3_000;
    private static final long OFFLINE_NS = TimeUnit.SECONDS.toNanos(10);
    private static final long REJOIN_NS = TimeUnit.SECONDS.toNanos(30);

    private record Seen(Peer peer, long at) {}

    private final UUID myId = UUID.randomUUID();
    private final String name;
    private final int tcpPort;
    private final int udpPort;
    private final InetSocketAddress group;
    private final Map<UUID, Seen> seen = new ConcurrentHashMap<>();
    private final Set<InetAddress> manual = ConcurrentHashMap.newKeySet();
    private final CountDownLatch closed = new CountDownLatch(1);

    private volatile MulticastSocket socket;
    private Map<NetworkInterface, List<InetAddress>> joined = Map.of();
    private long joinedAt;

    public Discovery(String name, int tcpPort) throws IOException {
        this(name, tcpPort, Protocol.UDP_PORT);
    }

    /** Kiểm thử dùng cổng riêng để không lẫn với chương trình thật đang chạy trong LAN. */
    Discovery(String name, int tcpPort, int udpPort) throws IOException {
        this.name = name;
        this.tcpPort = tcpPort;
        this.udpPort = udpPort;
        this.group = new InetSocketAddress(InetAddress.getByName(Protocol.UDP_GROUP), udpPort);
        rejoinIfNeeded();
        Thread.ofPlatform().daemon().name("udp-receive").start(this::receiveLoop);
        Thread.ofPlatform().daemon().name("udp-hello").start(this::helloLoop);
    }

    /** Các máy đang online, không gồm máy này. */
    public Collection<Peer> peers() {
        long now = System.nanoTime();
        seen.values().removeIf(s -> now - s.at > OFFLINE_NS);
        return seen.values().stream().map(Seen::peer).toList();
    }

    /** Dự phòng khi mạng chặn multicast: gửi PING thẳng tới ip ở mỗi nhịp HELLO. */
    public void addManual(InetAddress ip) {
        manual.add(ip);
    }

    @Override
    public synchronized void close() {
        if (closed.getCount() == 0) return;
        broadcast(Protocol.BYE);
        for (InetAddress ip : manual) send(Protocol.BYE, new InetSocketAddress(ip, udpPort));
        closed.countDown();
        socket.close();
    }

    private void helloLoop() {
        try {
            do {
                hello();
            } while (!closed.await(HELLO_MS, TimeUnit.MILLISECONDS));
        } catch (InterruptedException e) {
            // không ai ngắt luồng này; nếu có thì dừng
        }
    }

    private synchronized void hello() {
        if (closed.getCount() == 0) return;
        try {
            rejoinIfNeeded();
        } catch (IOException e) {
            System.err.println("Không mở lại được UDP, sẽ thử lại: " + e);
            return;
        }
        broadcast(Protocol.HELLO);
        for (InetAddress ip : manual) send(Protocol.PING, new InetSocketAddress(ip, udpPort));
    }

    /**
     * Tham gia nhóm multicast trên mọi card mạng. Làm lại từ đầu khi card mạng thay đổi (bật lại Wi-Fi, đổi IP)
     * và định kỳ, vì hệ điều hành có thể âm thầm bỏ nhóm sau khi mất mạng hoặc ngủ máy.
     */
    private void rejoinIfNeeded() throws IOException {
        Map<NetworkInterface, List<InetAddress>> now = interfaces();
        MulticastSocket old = socket;
        if (old != null && !old.isClosed() && now.equals(joined) && System.nanoTime() - joinedAt < REJOIN_NS) return;
        if (old != null) old.close();
        MulticastSocket s = new MulticastSocket(udpPort); // tự bật SO_REUSEADDR: chạy được nhiều chương trình trên một máy
        for (NetworkInterface ni : now.keySet()) {
            try {
                s.joinGroup(group, ni);
            } catch (IOException e) {
                System.err.println("Không nhận được multicast trên " + ni.getDisplayName() + ": " + e);
            }
        }
        joined = now;
        joinedAt = System.nanoTime();
        socket = s;
    }

    private static Map<NetworkInterface, List<InetAddress>> interfaces() throws SocketException {
        Map<NetworkInterface, List<InetAddress>> result = new HashMap<>();
        for (NetworkInterface ni : NetworkInterface.networkInterfaces().toList()) {
            List<InetAddress> ipv4 = ni.inetAddresses().filter(a -> a instanceof Inet4Address).toList();
            if (!ipv4.isEmpty() && ni.isUp() && ni.supportsMulticast()) result.put(ni, ipv4);
        }
        return result;
    }

    /** Gửi qua từng card mạng: mặc định hệ điều hành chỉ chọn một card, có thể là card ảo của Docker. */
    private void broadcast(byte type) {
        for (NetworkInterface ni : joined.keySet()) {
            try {
                socket.setNetworkInterface(ni);
            } catch (IOException e) {
                continue; // card vừa tắt, nhịp sau sẽ cập nhật lại
            }
            send(type, group);
        }
    }

    private void send(byte type, SocketAddress to) {
        try {
            byte[] data = new Announce(type, myId, name, tcpPort).encode();
            socket.send(new DatagramPacket(data, data.length, to));
        } catch (IOException e) {
            // Mất mạng tạm thời: nhịp sau gửi lại.
        }
    }

    private void receiveLoop() {
        byte[] buf = new byte[1500];
        while (closed.getCount() > 0) {
            MulticastSocket s = socket;
            DatagramPacket packet = new DatagramPacket(buf, buf.length);
            try {
                s.receive(packet);
            } catch (IOException e) {
                // Socket vừa được thay trong rejoinIfNeeded, hoặc đang tắt.
                try {
                    if (closed.await(50, TimeUnit.MILLISECONDS)) return;
                } catch (InterruptedException ex) {
                    return;
                }
                continue;
            }
            try {
                handle(Announce.decode(packet.getData(), packet.getLength()), packet);
            } catch (IOException e) {
                // Gói lạ hoặc hỏng: bỏ qua.
            }
        }
    }

    private void handle(Announce a, DatagramPacket packet) {
        if (a.peerId().equals(myId)) return;
        if (a.type() == Protocol.BYE) {
            seen.remove(a.peerId());
            return;
        }
        InetSocketAddress address = new InetSocketAddress(packet.getAddress(), a.tcpPort());
        seen.put(a.peerId(), new Seen(new Peer(a.peerId(), a.name(), address), System.nanoTime()));
        // Chỉ trả lời PING; trả lời cả HELLO thì hai máy sẽ trả lời nhau mãi.
        if (a.type() == Protocol.PING) send(Protocol.HELLO, packet.getSocketAddress());
    }
}
