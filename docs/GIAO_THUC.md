# Giao thức và chữ ký các lớp

Tài liệu này là hợp đồng giữa 4 phần của chương trình. Hằng số và hàm đọc/ghi đã có trong `Protocol.java` và `Manifest.java`; các lớp khác gọi lại, không tự viết lại định dạng.

## Quy ước chung

- Số nguyên: big-endian, đúng như `DataOutputStream`.
- `utf`: định dạng của `writeUTF` (2 byte độ dài + nội dung).
- `id`: fileId, 32 byte trên đường truyền, 64 ký tự hex thường trong Java.
- Mảnh: 1 MiB (1.048.576 byte), mảnh cuối có thể ngắn hơn. Đánh số từ 0.
- `số mảnh = làm tròn lên (kích thước / 1 MiB)`. Tệp 0 byte có 0 mảnh, tối đa 100.000 mảnh.
- `fileId = SHA-256( kích thước (8 byte) + SHA-256 của từng mảnh nối lại )`. Tên tệp không tham gia.

## UDP: phát hiện peer

Multicast `239.77.77.77`, cổng `50505`. Một gói gồm:

| Byte | Kiểu | Nội dung |
|---|---|---|
| 0–3 | int | Magic `0x4C534831` ("LSH1") |
| 4 | byte | Loại: 1 `HELLO`, 2 `PING`, 3 `BYE` |
| 5–20 | 2 × long | peerId (UUID tạo mới mỗi lần mở chương trình) |
| 21–22 | unsigned short | Cổng TCP của máy gửi |
| 23– | utf | Tên máy |

- `HELLO`: gửi mỗi 3 giây qua mọi card mạng IPv4 đang bật.
- `PING`: gửi thẳng tới IP nhập tay, lặp lại mỗi 3 giây. Bên nhận ghi nhận người gửi như với `HELLO`, rồi trả một `HELLO` thẳng về địa chỉ và cổng đã gửi. Không trả lời `HELLO`, để hai máy không trả lời nhau vô hạn.
- `BYE`: gửi khi thoát, bên nhận xóa peer ngay.
- Không nghe thấy gì trong 10 giây thì coi là offline.
- IP của peer lấy từ địa chỉ nguồn của gói tin. Bỏ qua gói có peerId của chính mình.
- Gói sai định dạng: bỏ qua, luồng nhận phải chạy tiếp.

## TCP: trao đổi dữ liệu

Cổng `50506`; nếu bận thì lấy cổng bất kỳ và báo qua UDP. Bên kết nối gửi magic (int) một lần ngay sau khi kết nối, sai thì máy phát đóng kết nối. Sau đó gửi lần lượt nhiều yêu cầu trên cùng kết nối, **đợi trả lời xong mới gửi yêu cầu tiếp**.

| Lệnh (1 byte) | Phần còn lại của yêu cầu | Trả lời |
|---|---|---|
| 1 `LIST` | – | int số tệp (≤ 10.000), rồi mỗi tệp: id, utf tên, long kích thước |
| 2 `MANIFEST` | id | trạng thái; nếu OK: utf tên, long kích thước, 32 byte × số mảnh |
| 3 `HAVE` | id | trạng thái; nếu OK: bitmap `(số mảnh + 7) / 8` byte |
| 4 `GET` | id, int số thứ tự mảnh | trạng thái; nếu OK: đúng `pieceLength(i)` byte dữ liệu |

- Trạng thái (1 byte): 0 `OK`, 1 `NOT_FOUND` (không có tệp, chưa có mảnh, hoặc số mảnh ngoài phạm vi). Sau `NOT_FOUND` kết nối vẫn dùng tiếp được.
- Bitmap: mảnh `i` là bit `i % 8` (tính từ bit thấp) của byte `i / 8`, giống `BitSet.toByteArray`.
- Không gửi độ dài của bitmap và mảnh: bên nhận tính được từ manifest, nên không có con số nào để máy lạ khai gian.
- `LIST` chỉ gồm tệp đã đủ mảnh. `MANIFEST`, `HAVE`, `GET` trả lời cả với tệp đang tải dở.
- Lệnh lạ: đóng kết nối.
- Thời gian chờ: kết nối 3 giây, bên nhận đọc 10 giây, máy phát đóng kết nối rảnh sau 60 giây.
- Khi giới hạn tốc độ gửi, chia mảnh thành đoạn nhỏ rồi nghỉ xen kẽ. Nghỉ một lần quá 10 giây sẽ làm bên nhận tưởng mất kết nối.

Bên nhận **luôn** gọi `manifest.verify(i, data)` trước khi ghi đĩa.

## Chữ ký các lớp

Mọi phương thức dưới đây phải gọi được từ nhiều luồng cùng lúc.

```java
// Đã có
Manifest.of(Path)  Manifest.read(DataInput, expectedId)  write(DataOutput)
id()  name()  size()  pieces()  pieceLength(i)  verify(i, data)  Manifest.safeName(String)
Protocol.Announce, FileInfo, writeId/readId, writeList/readList, writeBitmap/readBitmap

// TV3 (đã có)
class Store implements Closeable {                  // mỗi thư mục chỉ mở được một lần
    Store(Path dataDir) throws IOException;         // nạp lại tệp chia sẻ và tệp tải dở
    Manifest share(Path file) throws IOException;   // băm rồi chia sẻ tại chỗ, không chép tệp
    List<FileInfo> list();                          // chỉ tệp đủ mảnh
    Manifest manifest(String id);                   // null nếu không có
    BitSet have(String id);                         // bản sao; null nếu không có
    byte[] readPiece(String id, int i) throws IOException;             // null nếu không có
    void begin(Manifest m) throws IOException;      // kiểm tra dung lượng đĩa, tạo .part
    boolean writePiece(String id, int i, byte[] data) throws IOException; // false nếu sai hash
    Path finish(String id) throws IOException;      // đổi tên .part, không ghi đè; chuyển sang chia sẻ
    void cancel(String id) throws IOException;      // xóa .part và manifest; tệp đã đủ thì chỉ ngừng chia sẻ
    List<Manifest> unfinished();                    // để tự tải tiếp khi mở lại
}

// TV1 (đã có)
record Peer(UUID id, String name, InetSocketAddress address) {}
class Discovery implements Closeable {
    Discovery(String name, int tcpPort) throws IOException;
    Collection<Peer> peers();                       // các peer đang online
    void addManual(InetAddress ip);                 // gửi PING định kỳ tới ip
}

// TV2 (đã có)
class PeerServer implements Closeable {
    PeerServer(Store store) throws IOException;
    int port();
}
class PeerClient implements Closeable {             // mỗi luồng dùng một đối tượng riêng
    PeerClient(InetSocketAddress address) throws IOException;
    List<FileInfo> list() throws IOException;
    Manifest manifest(String id) throws IOException;         // null nếu NOT_FOUND
    BitSet have(Manifest m) throws IOException;              // null nếu NOT_FOUND
    byte[] get(Manifest m, int i) throws IOException;        // null nếu NOT_FOUND
}

// TV4 (đã có)
class Download {
    enum State { RUNNING, WAITING, PAUSED, DONE, FAILED }
    record Status(String name, long size, long done, State state, Map<String, Long> bytesBySource,
                  String error, double speed, double seconds) {}
    static Manifest findManifest(String id, Collection<Peer> peers) throws IOException;
    Download(Manifest m, Store store, Supplier<Collection<Peer>> peers);
    void start() throws IOException;                // cũng dùng để tiếp tục sau khi tạm dừng hoặc lỗi
    void pause();
    void cancel() throws IOException;               // tệp đã tải xong thì được giữ nguyên
    Status status();
    String[] pieceSources();                        // máy đã gửi từng mảnh, để vẽ bản đồ mảnh
}
```

### Cách `Download` chạy

- Một luồng giám sát cho mỗi lượt tải, nhịp 2 giây: peer nào online mà chưa có kết nối thì mở một `Worker`.
- Mỗi `Worker` giữ một kết nối và lặp: hỏi `HAVE` (mỗi 5 giây) → chọn mảnh → `GET` → `Store.writePiece`.
- Chọn mảnh hiếm nhất, bằng nhau thì ngẫu nhiên. Khi mọi mảnh còn thiếu đều đang được tải thì cho tải trùng, tối đa 2 nơi.
- Lỗi mạng: trả mảnh về, nguồn đó được thử lại sau 1, 2, 4… tối đa 30 giây. Peer đã offline rồi online lại thì thử ngay.
- Peer gửi sai hash 3 lần bị loại tới khi lượt tải được chạy lại.
- Không giữ khóa của `Download` trong lúc chờ mạng hoặc ghi đĩa, vì giao diện gọi `status()` mỗi 500 ms.

### Tệp trong thư mục dữ liệu (chỉ `Store` đụng vào)

| Tệp | Nội dung |
|---|---|
| `meta/<id>.meta` | utf đường dẫn (rỗng nếu đang tải dở), long thời gian sửa, rồi `Manifest.write` |
| `meta/<id>.part` | Dữ liệu đang tải, mảnh `i` nằm ở vị trí `i × 1 MiB` |
| `meta/lock` | Khóa, để hai cửa sổ không cùng ghi một thư mục |
| `<tên tệp>` | Tệp tải xong |

- Ghi `.meta` vào tệp tạm rồi đổi tên, để mất điện không để lại `.meta` dở.
- Còn `.part` thì tệp được coi là đang tải dở, dù `.meta` đã có đường dẫn (mất điện đúng lúc đổi tên).
- Khi mở lại, băm từng mảnh của `.part` để biết mảnh nào đã có.
- Tệp chia sẻ có kích thước hoặc thời gian sửa khác `.meta` thì ngừng chia sẻ.
- Một `.meta` hỏng chỉ làm mất tệp đó, không được làm chương trình không mở lên được.

### Lưu ý cho giao diện (TV1)

Swing hiển thị chuỗi bắt đầu bằng `<html>` như trang web. `safeName` đã bỏ `<` và `>` khỏi tên tệp và tên máy nhận từ mạng; chuỗi khác lấy từ mạng cũng phải đi qua nó trước khi hiển thị.
