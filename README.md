# LanShare

Truyền tệp phân tán đa nguồn trong mạng LAN, tự phục hồi khi mất kết nối. Đồ án môn Lập trình mạng.

- Kế hoạch và phân công: [docs/KE_HOACH.md](docs/KE_HOACH.md)
- Giao thức và chữ ký các lớp: [docs/GIAO_THUC.md](docs/GIAO_THUC.md)

**Trạng thái:** tuần 2. Các máy tự thấy nhau, chia sẻ tệp và thấy danh sách tệp của nhau. Chưa có nút Tải (tuần 3).

## Build

Cần JDK 21 trở lên và Maven.

```
mvn package
```

## Chạy

```
java -jar target/lanshare.jar
```

Dữ liệu nằm ở `LanShare` trong thư mục người dùng. Muốn thử nhiều peer trên một máy thì mở mỗi cửa sổ với một thư mục riêng:

```
java -jar target/lanshare.jar peerA
java -jar target/lanshare.jar peerB
```

Thêm `-Dlanshare.uploadKBps=5000` trước `-jar` để giới hạn tốc độ gửi.

**Mọi máy cùng LAN đều xem và tải được tệp bạn chia sẻ.**

## Kiểm tra tuần 2 trên hai máy thật

1. Mở tường lửa (mục dưới) và chạy chương trình trên cả hai máy: phải thấy nhau trong 5 giây. Nếu không, bấm **Thêm IP**.
2. Máy A chia sẻ một tệp: tệp phải hiện ở máy B.
3. Trên máy B, chạy `jshell --class-path target/lanshare.jar` rồi dán đoạn sau, thay bằng IP của máy A. Kết quả đúng là `true`.

```java
import lanshare.*;
var c = new PeerClient(new InetSocketAddress("192.168.1.20", 50506));
var m = c.manifest(c.list().get(0).id());
System.out.println(m.name() + ": " + m.verify(0, c.get(m, 0)));
```

## Mở tường lửa Windows

Chạy một lần trên mỗi máy, trong PowerShell mở bằng quyền Administrator. Lệnh chỉ cho máy cùng mạng LAN kết nối vào.

```powershell
New-NetFirewallRule -DisplayName "LanShare UDP" -Direction Inbound -Protocol UDP -LocalPort 50505 -RemoteAddress LocalSubnet -Action Allow
New-NetFirewallRule -DisplayName "LanShare TCP" -Direction Inbound -Protocol TCP -LocalPort 50506 -RemoteAddress LocalSubnet -Action Allow
```

Nếu vẫn không kết nối được, tìm trong Windows Defender Firewall xem có luật **chặn** Java không (xuất hiện khi từng bấm Cancel ở hộp thoại hỏi quyền) và xóa luật đó, vì luật chặn được ưu tiên hơn luật cho phép.

## Quy ước làm việc

- Mỗi người làm trên nhánh riêng, người khác đọc lại rồi mới gộp vào `main`.
- `mvn test` phải đạt trước khi gộp.
- Muốn đổi giao thức hoặc chữ ký lớp: sửa `docs/GIAO_THUC.md` trước và báo cả nhóm.
