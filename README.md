# LanShare

Truyền tệp phân tán đa nguồn trong mạng LAN, tự phục hồi khi mất kết nối. Đồ án môn Lập trình mạng.

- Kế hoạch và phân công: [docs/KE_HOACH.md](docs/KE_HOACH.md)
- Giao thức và chữ ký các lớp: [docs/GIAO_THUC.md](docs/GIAO_THUC.md)
- Câu hỏi có thể gặp khi bảo vệ: [docs/CAU_HOI_BAO_VE.md](docs/CAU_HOI_BAO_VE.md)

**Trạng thái:** đủ tính năng. Tự phát hiện máy, tải đa nguồn, phục hồi khi mất kết nối hoặc tắt đột ngột. Còn phải nghiệm thu trên 4 máy thật.

## Build

Cần JDK 21 trở lên và Maven.

```
mvn package
```

## Chạy

```
java -jar target/lanshare.jar
```

Dữ liệu nằm ở `LanShare` trong thư mục người dùng. Muốn thử nhiều peer trên một máy thì mở mỗi cửa sổ với một thư mục riêng. Lệnh PowerShell sau mở 4 cửa sổ, mỗi cửa sổ gửi tối đa 3000 KB/s để kịp nhìn:

```powershell
foreach ($p in "A","B","C","D") { Start-Process javaw "-Dlanshare.uploadKBps=3000 -jar target\lanshare.jar `"$HOME\LanShareThu\$p`"" }
```

Trong PowerShell, khi gõ trực tiếp thì phải để tham số này trong ngoặc kép: `java "-Dlanshare.uploadKBps=5000" -jar target/lanshare.jar`.

**Mọi máy cùng LAN đều xem và tải được tệp bạn chia sẻ.**

## Cách dùng

1. **Chia sẻ tệp…**: chọn một tệp. Tệp nằm nguyên chỗ cũ; nếu sửa hoặc xóa nó thì việc chia sẻ tự dừng.
2. Trên máy khác, chọn tệp trong "Tệp trong mạng" rồi bấm **Tải** (hoặc bấm đúp). Chương trình tự lấy từ mọi máy có tệp. Bản đồ bên dưới tô màu mỗi mảnh theo máy đã gửi nó.
3. Mất mạng, nguồn tắt hoặc chương trình bị tắt: không cần làm gì, lượt tải tự tiếp tục khi có thể. Tệp đã xong nằm trong thư mục `LanShare`.
4. Không thấy máy kia: bấm **Thêm IP…**.

Thử trên nhiều máy và tập demo: [docs/KICH_BAN_THU.md](docs/KICH_BAN_THU.md).

## Đo hiệu năng

```
mvn test-compile
java -cp "target/classes;target/test-classes" lanshare.Benchmark 100 5
```

Hai số cuối là cỡ tệp (MB) và số lần đo. Kết quả đã đo: [docs/so-lieu](docs/so-lieu).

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
