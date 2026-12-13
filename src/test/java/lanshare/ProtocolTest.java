package lanshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.UUID;
import lanshare.Protocol.Announce;
import lanshare.Protocol.FileInfo;
import org.junit.jupiter.api.Test;

class ProtocolTest {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final DataOutputStream out = new DataOutputStream(bytes);

    private DataInputStream in() {
        return new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    }

    @Test
    void announce() throws IOException {
        Announce a = new Announce(Protocol.HELLO, UUID.randomUUID(), "Máy của Tú", 65535);
        byte[] data = a.encode();
        assertEquals(a, Announce.decode(Arrays.copyOf(data, 1500), data.length));
        // Gói bị cắt ở bất kỳ đâu đều phải báo lỗi, không trả về dữ liệu sai.
        for (int n = 0; n < data.length; n++) {
            int len = n;
            assertThrows(IOException.class, () -> Announce.decode(data, len));
        }
        byte[] wrongMagic = data.clone();
        wrongMagic[0] ^= 1;
        assertThrows(IOException.class, () -> Announce.decode(wrongMagic, data.length));
        byte[] wrongType = data.clone();
        wrongType[4] = 9;
        assertThrows(IOException.class, () -> Announce.decode(wrongType, data.length));
    }

    @Test
    void list() throws IOException {
        List<FileInfo> files = List.of(
                new FileInfo("ab".repeat(32), "Đề thi.pdf", 0),
                new FileInfo("0f".repeat(32), "phim.mp4", Manifest.MAX_SIZE));
        Protocol.writeList(out, files);
        assertEquals(files, Protocol.readList(in()));
    }

    @Test
    void listTuChoiSoLuongVaKichThuocVoLy() throws IOException {
        for (int n : new int[] {-1, Protocol.MAX_LIST + 1, Integer.MAX_VALUE}) {
            bytes.reset();
            out.writeInt(n);
            IOException e = assertThrows(IOException.class, () -> Protocol.readList(in()));
            assertTrue(e.getMessage().startsWith("Số tệp"), e.toString());
        }
        bytes.reset();
        Protocol.writeList(out, List.of(new FileInfo("ab".repeat(32), "a", -1)));
        assertThrows(IOException.class, () -> Protocol.readList(in()));
    }

    @Test
    void bitmap() throws IOException {
        for (int pieces : new int[] {0, 1, 8, 9, 100}) {
            BitSet have = new BitSet();
            for (int i = 0; i < pieces; i += 3) have.set(i);
            bytes.reset();
            Protocol.writeBitmap(out, have, pieces);
            assertEquals((pieces + 7) / 8, bytes.size());
            assertEquals(have, Protocol.readBitmap(in(), pieces));
        }
        bytes.reset();
        out.writeShort(0xFFFF); // bit thừa phải bị bỏ
        assertEquals(9, Protocol.readBitmap(in(), 9).cardinality());
    }
}
