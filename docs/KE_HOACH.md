# Kế hoạch: Hệ thống truyền tệp phân tán đa nguồn trong mạng LAN, có khả năng phục hồi khi mất kết nối

## 1. Bối cảnh

Đồ án môn Lập trình mạng, nhóm 4 người, khoảng 8 tuần. Các bài tập trên lớp dùng Java + Maven, nên đồ án dùng cùng công nghệ.

**Đã chốt:** Java + Swing, P2P thuần, tự phát hiện nhau bằng UDP.

**Kết quả cần chứng minh được khi bảo vệ:**
1. Các máy trong LAN tự thấy nhau, không cần máy chủ.
2. Một tệp được tải **đồng thời từ nhiều máy**, nhanh hơn khi có thêm nguồn.
3. Rút mạng, tắt nguồn phát, hoặc tắt đột ngột máy nhận: tải tiếp từ chỗ dở, tệp cuối cùng đúng từng byte.

## 2. Kiến trúc

Mỗi máy chạy **một chương trình duy nhất**, vừa phát vừa nhận.

```
 UDP multicast (HELLO mỗi 3 giây)        TCP (danh sách, manifest, mảnh dữ liệu)
 Discovery ──► bảng peer ──► Download ──► PeerClient ═════► PeerServer (máy khác)
                                │                              │
 MainWindow (Swing) ◄───────────┴────────► Store (đĩa) ◄───────┘
```

### Quyết định thiết kế chính

| Vấn đề | Cách làm | Lý do |
|---|---|---|
| Chia tệp | Mảnh cố định 1 MiB, mỗi mảnh có SHA-256 | Mất kết nối chỉ mất tối đa mảnh đang tải |
| Định danh tệp | `fileId = SHA-256(kích thước + các hash mảnh)` | Cùng nội dung, khác tên vẫn là cùng tệp nên gộp được nguồn. Manifest nhận từ máy lạ tự kiểm tra được |
| Cân bằng nguồn | Mỗi nguồn một luồng, xong mảnh này thì tự lấy mảnh kế | Nguồn nhanh tự nhận nhiều mảnh hơn, không cần đo tốc độ |
| Chọn mảnh | Mảnh hiếm nhất trước, bằng nhau thì ngẫu nhiên | Giảm rủi ro nguồn duy nhất giữ mảnh đó rời mạng |
| Cuối tệp | Hết mảnh trống thì tải trùng mảnh đang chờ, ai xong trước thì dùng | Một nguồn chậm không giữ chân cả tệp |
| Chia sẻ khi đang tải | Máy đang tải dở vẫn phát các mảnh đã có | Đúng tính chất phân tán |
| Trạng thái phục hồi | Chỉ lưu manifest; khi mở lại thì **băm lại tệp `.part`** để biết mảnh nào đúng | Không có tệp tiến độ nên không bao giờ lệch với dữ liệu thật khi mất điện |

### Giao thức

**UDP** `239.77.77.77:50505`: `magic, loại, peerId (UUID), tên máy, cổng TCP`
- `HELLO` mỗi 3 giây, gửi qua **mọi** card mạng IPv4 đang bật (máy có Docker/VirtualBox dễ gửi nhầm card). Quá 10 giây không nghe thấy thì coi là offline. `BYE` khi thoát.
- `PING`: gửi thẳng tới IP nhập tay, bên kia trả `HELLO`. Đây là đường dự phòng khi Wi-Fi trường chặn multicast.
- Địa chỉ lấy từ gói tin nhận được; khóa là `peerId`, nên máy đổi IP vẫn nhận ra.

**TCP** (cổng 50506, bận thì lấy cổng bất kỳ), nhị phân bằng `DataInputStream/DataOutputStream`, một kết nối dùng cho nhiều yêu cầu:

| Lệnh | Gửi | Nhận |
|---|---|---|
| `LIST` | – | các cặp (fileId, tên, kích thước) |
| `MANIFEST` | fileId | tên, kích thước, danh sách hash mảnh |
| `HAVE` | fileId | bitmap các mảnh đang có |
| `GET` | fileId, số mảnh | trạng thái, dữ liệu |

Mọi độ dài đọc từ mạng đều bị giới hạn trước khi cấp bộ nhớ (tối đa 100.000 mảnh, khoảng 100 GB mỗi tệp). Máy phát chỉ nhận `fileId`, không bao giờ nhận đường dẫn. Tên tệp từ mạng được làm sạch trước khi ghi đĩa (`..`, `\`, `:`, tên cấm của Windows).

### Phục hồi theo từng sự cố

Trung tâm là **một vòng lặp giám sát** chạy mỗi 2 giây cho mỗi lượt tải: peer nào online mà chưa có luồng tải thì mở luồng. Vòng lặp này xử lý cả nguồn mới lẫn nguồn quay lại.

| Sự cố | Xử lý |
|---|---|
| Nguồn ngắt giữa mảnh | Hết giờ (kết nối 3 giây, đọc 10 giây), bỏ mảnh dở, trả về hàng đợi cho nguồn khác |
| Nguồn quay lại | Thử lại sau 1, 2, 4… tối đa 30 giây; nghe lại `HELLO` sau khi offline thì thử ngay |
| Mất hết nguồn, hoặc máy nhận mất mạng | Chuyển "Đang chờ nguồn", giữ `.part`, tự tiếp tục |
| Chương trình bị tắt hoặc mất điện | Khi mở lại: đọc manifest, băm lại `.part`, tự tải tiếp |
| Dữ liệu sai | Hash không khớp thì bỏ mảnh; nguồn sai 3 lần bị loại khỏi lượt tải |
| Tệp gốc bị sửa hoặc xóa | So kích thước và thời gian sửa trước khi phát, khác thì ngừng chia sẻ |
| Đĩa đầy | Kiểm tra dung lượng trước khi tải; lỗi ghi thì tạm dừng và báo, không mất mảnh đã có |

Hoàn tất: đổi tên `.part` thành tên thật, trùng tên thì thêm `(1)`, không ghi đè.

## 3. Cấu trúc mã nguồn

Maven, `release 21` (máy hiện có JDK 25; đặt 21 để thành viên dùng JDK 21 trở lên đều build được). Chỉ một thư viện ngoài: JUnit 5 cho kiểm thử.

```
DoanLTMang/
  pom.xml, README.md, .gitignore
  docs/KE_HOACH.md, docs/GIAO_THUC.md
  src/main/java/lanshare/
    Manifest.java    tính, đọc, ghi, kiểm tra manifest
    Store.java       tệp chia sẻ, đọc/ghi mảnh, .part, nạp lại khi khởi động
    Protocol.java    mã lệnh, giới hạn, hàm đọc/ghi gói tin
    Discovery.java   UDP, bảng peer
    PeerServer.java  trả lời 4 lệnh TCP, giới hạn tốc độ gửi
    PeerClient.java  một kết nối tới một peer
    Download.java    chọn mảnh, luồng tải, vòng lặp giám sát
    App.java         main, ghép các phần; tham số: thư mục dữ liệu
    MainWindow.java  giao diện
  src/test/java/lanshare/
```

Thư mục dữ liệu là tham số dòng lệnh (mặc định `~/LanShare`), nhờ đó chạy được nhiều peer trên một máy khi phát triển.

**Giao diện:** một cửa sổ gồm bảng máy online, bảng tệp trong mạng (tên, cỡ, số nguồn, ô lọc), bảng lượt tải (tiến độ, tốc độ, trạng thái, số MB **từ từng nguồn**). Nút: Chia sẻ tệp, Tải, Tạm dừng/Tiếp tục, Hủy, Thêm IP. Giao diện dùng `javax.swing.Timer` đọc trạng thái mỗi 500 ms; không gọi mạng hay băm tệp trên luồng giao diện.

## 4. Phân công

| Thành viên | Phụ trách | Phần trình bày khi bảo vệ |
|---|---|---|
| TV1 | `Discovery`, `App`, `MainWindow` | UDP multicast, phát hiện peer |
| TV2 | `Protocol`, `PeerServer`, `PeerClient`, đo hiệu năng | Giao thức TCP, đa luồng phía phát |
| TV3 | `Manifest`, `Store` | Toàn vẹn dữ liệu, phục hồi sau khi tắt đột ngột |
| TV4 | `Download` | Tải đa nguồn, chọn mảnh, phục hồi kết nối |

Mỗi người viết kiểm thử cho phần của mình. Mỗi phần có một người khác đọc lại trước khi gộp.

## 5. Tiến độ

Tính từ thứ Hai 14/12/2026. Tết Nguyên đán rơi vào 06/02/2027, trùng tuần 8, nên **sản phẩm phải xong ở tuần 6**; tuần 7–8 chỉ còn báo cáo và dự phòng. Nếu hạn nộp khác thì dời ngày, giữ nguyên thứ tự.

| Tuần | Công việc | Điều kiện hoàn thành |
|---|---|---|
| 1 (14–20/12) | Git, khung Maven, **chốt `GIAO_THUC.md` và chữ ký các lớp**; `Manifest`, `Protocol` | Cả 4 máy build được; kiểm thử manifest đạt |
| 2 (21–27/12) | `Discovery`; `PeerServer/Client`; `Store` đọc/ghi mảnh; khung giao diện | Hai máy thật thấy nhau; lấy được 1 mảnh qua TCP |
| 3 (28/12–03/01) | `Download` một nguồn, ghép toàn bộ | **Mốc 1:** tải trọn tệp 1 GB giữa 2 máy, đúng hash |
| 4 (04–10/01) | Đa nguồn, mảnh hiếm trước, phát khi đang tải | **Mốc 2:** 1 máy tải từ 3 nguồn cùng lúc |
| 5 (11–17/01) | Toàn bộ bảng sự cố ở mục 2 | **Mốc 3:** qua các kịch bản 3–8 ở mục 6 |
| 6 (18–24/01) | Hoàn thiện giao diện, đóng gói JAR, thử trên 4 máy; **ngừng thêm tính năng** | Demo trọn vẹn 2 lần liên tiếp không lỗi |
| 7 (25–31/01) | Đo hiệu năng, viết báo cáo, slide | Có bảng số liệu và biểu đồ |
| 8 (01–07/02) | Dự phòng, tập bảo vệ, quay video demo dự phòng | Nộp |

**Nội dung báo cáo:** đặt vấn đề; cơ sở lý thuyết (UDP multicast, TCP, P2P, hàm băm); thiết kế kiến trúc và giao thức; thuật toán tải đa nguồn và phục hồi; cài đặt; thực nghiệm; hạn chế và hướng phát triển.

## 6. Kiểm chứng

**Tự động** (`mvn test`): chạy nhiều peer thật trong một tiến trình, mỗi peer một thư mục tạm.
- Manifest: tệp 0 byte, đúng 1 MiB, 1 MiB + 1 byte; manifest bị sửa phải bị từ chối.
- Tên tệp `..\..\x`, `CON` phải được làm sạch; độ dài gói âm hoặc quá lớn phải bị từ chối.
- 3 nguồn, đóng 1 nguồn giữa chừng: tải vẫn xong, đúng hash.
- Nguồn cố ý trả dữ liệu sai: bị loại, tệp vẫn đúng.
- `.part` bị ghi hỏng một đoạn: khi mở lại chỉ tải lại đúng mảnh hỏng.

**Trên máy thật** (so hash bằng `Get-FileHash`):

| # | Kịch bản | Kết quả mong đợi |
|---|---|---|
| 1 | Mở chương trình trên 4 máy | Thấy nhau trong 5 giây |
| 2 | Tải 1 GB từ 3 nguồn | Cả 3 nguồn đều có số MB tăng |
| 3 | Tắt 1 nguồn lúc 30% | Tiếp tục từ 2 nguồn còn lại |
| 4 | Bật lại nguồn đó | Tự tham gia lại |
| 5 | Tắt Wi-Fi máy nhận 1 phút | Chuyển "Đang chờ nguồn", rồi tự tiếp tục |
| 6 | Kết thúc tiến trình bằng Task Manager lúc 50%, mở lại | Tiếp tục từ khoảng 50% |
| 7 | Máy có tệp gốc rời đi, các máy còn lại giữ đủ mảnh | Vẫn hoàn tất |
| 8 | Sửa tệp gốc khi đang phát | Nguồn ngừng chia sẻ, không có dữ liệu sai |

**Đo hiệu năng:** 1, 2, 3 nguồn; mỗi cấu hình 5 lần, lấy trung vị. Trong LAN dây, một nguồn đã có thể dùng hết băng thông máy nhận, nên thêm nguồn **sẽ không nhanh hơn**. Vì vậy `PeerServer` có tham số giới hạn tốc độ gửi (`-Dlanshare.uploadKBps=5000`) để mô phỏng nguồn chậm và thấy rõ mức tăng. Báo cáo cả hai trường hợp, có và không giới hạn, và nêu rõ điều kiện đo. Đo thêm thời gian từ lúc mất nguồn đến lúc mảnh được nguồn khác nhận.

## 7. Rủi ro

| Rủi ro | Cách xử lý |
|---|---|
| Wi-Fi trường chặn multicast | Nút Thêm IP |
| Wi-Fi cô lập các máy (AP isolation), TCP cũng không thông | Mang router riêng hoặc phát hotspot; thử tại phòng bảo vệ trước |
| Windows Firewall chặn Java | README ghi sẵn lệnh mở cổng UDP 50505 và TCP 50506 |
| Các phần ghép không khớp | Chốt giao thức tuần 1, ghép toàn bộ từ tuần 3 |

## 8. Ngoài phạm vi

Mã hóa và đăng nhập, truyền qua Internet, chia sẻ cả thư mục, ứng dụng di động. Ghi vào phần hạn chế của báo cáo: **ai cùng LAN cũng xem và tải được tệp đang chia sẻ**. Nếu xong sớm, ưu tiên thêm bản đồ mảnh tô màu theo nguồn vì giúp demo trực quan.

