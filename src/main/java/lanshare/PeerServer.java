package lanshare;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.BindException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.BitSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.LockSupport;

/** Phía phát: trả lời LIST, MANIFEST, HAVE, GET. Mỗi kết nối một luồng. */
public final class PeerServer implements Closeable {
    private static final int IDLE_MS = 60_000;
    private static final int CHUNK = 16 * 1024;

    private final Store store;
    private final ServerSocket server;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    /** Giới hạn chung cho cả máy, để mô phỏng nguồn chậm khi đo hiệu năng. 0 là không giới hạn. */
    private final long bytesPerSecond = Math.max(0, Integer.getInteger("lanshare.uploadKBps", 0)) * 1024L;
    private long nextFree = System.nanoTime();

    public PeerServer(Store store) throws IOException {
        this.store = store;
        this.server = bind();
        Thread.ofPlatform().daemon().name("tcp-accept").start(this::acceptLoop);
    }

    public int port() { return server.getLocalPort(); }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket s : sockets) s.close();
    }

    private static ServerSocket bind() throws IOException {
        try {
            return new ServerSocket(Protocol.TCP_PORT);
        } catch (BindException e) {
            return new ServerSocket(0); // cổng thật được báo cho máy khác qua UDP
        }
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket s = server.accept();
                Thread.ofVirtual().start(() -> serve(s));
            } catch (IOException e) {
                if (server.isClosed()) return;
                System.err.println("Không nhận được kết nối: " + e);
                LockSupport.parkNanos(100_000_000); // lỗi kéo dài thì không chiếm hết CPU
            }
        }
    }

    private void serve(Socket socket) {
        sockets.add(socket);
        try (socket) {
            if (server.isClosed()) return; // close() có thể đã duyệt xong danh sách trước khi thêm
            socket.setSoTimeout(IDLE_MS);
            socket.setTcpNoDelay(true);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            DataOutputStream out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            if (in.readInt() != Protocol.MAGIC) return;
            for (int cmd; (cmd = in.read()) != -1; out.flush()) {
                if (!answer(cmd, in, out)) return;
            }
        } catch (IOException | InterruptedException e) {
            // Bên kia ngắt hoặc để rảnh quá lâu: bình thường, bên nhận tự kết nối lại.
        } finally {
            sockets.remove(socket);
        }
    }

    private boolean answer(int cmd, DataInputStream in, DataOutputStream out)
            throws IOException, InterruptedException {
        switch (cmd) {
            case Protocol.LIST -> Protocol.writeList(out, store.list());
            case Protocol.MANIFEST -> {
                Manifest m = store.manifest(Protocol.readId(in));
                if (status(out, m)) m.write(out);
            }
            case Protocol.HAVE -> {
                String id = Protocol.readId(in);
                Manifest m = store.manifest(id);
                BitSet have = store.have(id);
                if (status(out, m == null ? null : have)) Protocol.writeBitmap(out, have, m.pieces());
            }
            case Protocol.GET -> {
                byte[] data = read(Protocol.readId(in), in.readInt());
                if (status(out, data)) send(out, data);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private static boolean status(DataOutputStream out, Object result) throws IOException {
        out.writeByte(result == null ? Protocol.NOT_FOUND : Protocol.OK);
        return result != null;
    }

    private byte[] read(String id, int piece) {
        try {
            return store.readPiece(id, piece);
        } catch (IOException e) {
            System.err.println("Không đọc được mảnh " + piece + " của " + id + ": " + e);
            return null; // lỗi đĩa của máy này không nên làm đứt kết nối
        }
    }

    private void send(DataOutputStream out, byte[] data) throws IOException, InterruptedException {
        if (bytesPerSecond == 0) {
            out.write(data);
            return;
        }
        for (int at = 0; at < data.length; at += CHUNK) {
            int n = Math.min(CHUNK, data.length - at);
            throttle(n);
            out.write(data, at, n);
            out.flush();
        }
    }

    private void throttle(int bytes) throws InterruptedException {
        long wait;
        synchronized (this) {
            long now = System.nanoTime();
            // Cho phép bù tối đa 100 ms, vì Thread.sleep trên Windows thường ngủ lâu hơn yêu cầu.
            nextFree = Math.max(nextFree, now - 100_000_000) + bytes * 1_000_000_000L / bytesPerSecond;
            wait = nextFree - now;
        }
        if (wait > 0) Thread.sleep(wait / 1_000_000, (int) (wait % 1_000_000));
    }
}
