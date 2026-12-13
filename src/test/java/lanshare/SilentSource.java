package lanshare;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.BitSet;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Nguồn giả: nhận là có đủ tệp, gửi nửa mảnh đầu tiên rồi im lặng (như rút dây mạng) hoặc đóng kết nối. */
final class SilentSource implements Closeable {
    private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    private final Manifest m;
    private final boolean closeAfterHalf;
    /** Mảnh bị bỏ dở và thời điểm (nanoTime) nguồn biến mất. */
    final CompletableFuture<long[]> lost = new CompletableFuture<>();

    SilentSource(Manifest m, boolean closeAfterHalf) throws IOException {
        this.m = m;
        this.closeAfterHalf = closeAfterHalf;
        Thread.ofPlatform().daemon().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket s = server.accept();
                    Thread.ofPlatform().daemon().start(() -> serve(s));
                } catch (IOException e) {
                    return;
                }
            }
        });
    }

    Peer peer() {
        return new Peer(UUID.randomUUID(), "im-lang",
                new InetSocketAddress(InetAddress.getLoopbackAddress(), server.getLocalPort()));
    }

    private void serve(Socket s) {
        try (s) {
            DataInputStream in = new DataInputStream(s.getInputStream());
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            in.readInt();
            while (true) {
                int cmd = in.readByte();
                Protocol.readId(in);
                out.writeByte(Protocol.OK);
                if (cmd == Protocol.HAVE) {
                    BitSet all = new BitSet();
                    all.set(0, m.pieces());
                    Protocol.writeBitmap(out, all, m.pieces());
                } else {
                    int piece = in.readInt();
                    out.write(new byte[m.pieceLength(piece) / 2]);
                    lost.complete(new long[] {piece, System.nanoTime()});
                    if (closeAfterHalf) return;
                    in.read(); // chờ tới khi bên nhận bỏ cuộc
                    return;
                }
            }
        } catch (IOException e) {
            // bên nhận đã đóng
        }
    }

    @Override
    public void close() throws IOException { server.close(); }
}
