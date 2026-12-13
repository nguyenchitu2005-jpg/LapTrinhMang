package lanshare;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.BitSet;
import java.util.List;
import lanshare.Protocol.FileInfo;

/** Một kết nối tới một peer. Mỗi luồng dùng đối tượng riêng; gặp IOException thì phải đóng và tạo lại. */
public final class PeerClient implements Closeable {
    private static final int CONNECT_MS = 3_000;
    private static final int READ_MS = 10_000;

    private final Socket socket = new Socket();
    private final DataInputStream in;
    private final DataOutputStream out;

    public PeerClient(InetSocketAddress address) throws IOException {
        try {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(READ_MS);
            socket.connect(address, CONNECT_MS);
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            out.writeInt(Protocol.MAGIC); // gửi đi cùng yêu cầu đầu tiên
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    public List<FileInfo> list() throws IOException {
        out.writeByte(Protocol.LIST);
        out.flush();
        return Protocol.readList(in);
    }

    /** null nếu máy kia không có tệp. */
    public Manifest manifest(String id) throws IOException {
        return request(Protocol.MANIFEST, id) ? Manifest.read(in, id) : null;
    }

    /** null nếu máy kia không có tệp. */
    public BitSet have(Manifest m) throws IOException {
        return request(Protocol.HAVE, m.id()) ? Protocol.readBitmap(in, m.pieces()) : null;
    }

    /** null nếu máy kia không có mảnh. Dữ liệu CHƯA được kiểm tra hash; Store.writePiece làm việc đó. */
    public byte[] get(Manifest m, int piece) throws IOException {
        int length = m.pieceLength(piece);
        out.writeByte(Protocol.GET);
        Protocol.writeId(out, m.id());
        out.writeInt(piece);
        if (!found()) return null;
        byte[] data = new byte[length];
        in.readFully(data);
        return data;
    }

    @Override
    public void close() throws IOException { socket.close(); }

    private boolean request(byte cmd, String id) throws IOException {
        out.writeByte(cmd);
        Protocol.writeId(out, id);
        return found();
    }

    private boolean found() throws IOException {
        out.flush();
        byte status = in.readByte();
        if (status != Protocol.OK && status != Protocol.NOT_FOUND) throw new IOException("Trạng thái lạ: " + status);
        return status == Protocol.OK;
    }
}
