# Kịch bản thử và demo trên máy thật

Dùng cho hai việc: nghiệm thu trên 4 máy thật và tập demo trước khi bảo vệ. Cột "Kết quả trên LAN" là phần nhóm phải tự điền.

Đã thử trước trên **một** máy, tất cả đều đạt:

- Kịch bản 1–4, 6 và 8: nhiều cửa sổ chương trình trên Windows, tệp 300 MB.
- Kịch bản 1–7: bốn container Docker, mỗi cái có IP riêng, chạy phần lõi không giao diện, tệp 1 GB (kịch bản 7 dùng tệp 200 MB). Ở kịch bản 5, container nhận bị ngắt mạng 60 giây rồi nối lại với IP khác: "Đang chờ nguồn" sau 10,1 giây, tải tiếp sau 4,9 giây.

## Chuẩn bị (làm trước buổi demo)

1. Trên cả 4 máy: cài JDK 21 trở lên, mở tường lửa theo [README](../README.md), chép `lanshare.jar`.
2. Chép cùng một tệp khoảng 1 GB vào máy A, B, C. Máy D là máy nhận.
3. Ghi lại hash của tệp gốc: `Get-FileHash phim.mp4`.
4. Trên A, B, C chạy có giới hạn tốc độ, để lượt tải đủ dài (khoảng 70 giây) và thấy rõ phần góp của từng nguồn:
   ```
   java "-Dlanshare.uploadKBps=5000" -jar lanshare.jar
   ```
5. Trên D: `java -jar lanshare.jar`.
6. Chọn ngày thử tại đúng phòng bảo vệ. Nếu Wi-Fi ở đó không cho các máy thấy nhau, dùng router riêng hoặc điểm phát di động.

## Các bước

| # | Thao tác | Phải thấy | Kết quả trên LAN |
|---|---|---|---|
| 1 | Mở chương trình trên 4 máy | D thấy 3 máy trong 5 giây | |
| 2 | A, B, C bấm **Chia sẻ tệp…**; D chọn tệp, bấm **Tải** | "Số máy khác có" là 3; cột "Đã nhận từ từng máy" có cả 3 tên và cùng tăng; bản đồ mảnh có 3 màu xen kẽ | |
| 3 | Khoảng 30%: tắt hẳn chương trình ở A | Tiến độ không dừng, tốc độ giảm còn khoảng 2/3 | |
| 4 | Mở lại chương trình ở A | Số MB từ A tăng tiếp sau vài giây, không phải bấm gì | |
| 5 | Tắt Wi-Fi của D trong 1 phút rồi bật lại | "Đang chờ nguồn" sau tối đa khoảng 10 giây, rồi tự tải tiếp | |
| 6 | Khoảng 50%: kết thúc `java.exe` ở D bằng Task Manager, mở lại | Lượt tải tự hiện lại ở khoảng 50% và chạy tiếp | |
| 7 | Cho B bắt đầu tải một tệp chỉ A có, sau đó D cũng tải tệp đó; tắt A khi B và D cộng lại đã đủ mảnh | B và D lấy phần còn thiếu của nhau và cùng hoàn tất | |
| 8 | Sửa nội dung tệp gốc ở C khi đang phát | C không còn trong số nguồn; D vẫn tải xong | |
| Cuối | `Get-FileHash` tệp D nhận được (trong thư mục `LanShare`) | Trùng hash tệp gốc | |

Kịch bản 7 khó canh thời điểm khi demo. Cách dễ hơn: đợi B tải **xong** rồi mới tắt A, khi đó D tải tiếp từ B dù B không phải máy có tệp gốc.

Thứ tự gợi ý cho demo 5 phút: 1 → 2 → 3 → 4 → 6 → so hash. Quay sẵn video của đúng chuỗi này để dự phòng.

## Đo tốc độ trên LAN thật

Số liệu trong `docs/so-lieu` đo trên một máy nên không có giới hạn của card mạng. Để báo cáo có thêm số liệu LAN, đọc thời gian ở cột Trạng thái ("Xong (… giây)") khi D tải cùng một tệp từ 1, 2, 3 nguồn. Mỗi cấu hình đo 5 lần, lấy số đứng giữa. Trước mỗi lần đo: bỏ lượt tải khỏi danh sách, bấm **Ngừng chia sẻ** trên D và xóa tệp vừa tải.

| Giới hạn mỗi nguồn | 1 nguồn (giây) | 2 nguồn (giây) | 3 nguồn (giây) |
|---|---|---|---|
| 5000 KB/s | | | |
| Không giới hạn | | | |

Ghi kèm: loại mạng (dây hay Wi-Fi), tốc độ liên kết, cỡ tệp. Với mạng dây không giới hạn, thêm nguồn có thể không nhanh hơn vì một nguồn đã dùng hết băng thông của D; đó là kết quả đúng, không phải lỗi.

## Khi gặp trục trặc

| Hiện tượng | Cách xử lý |
|---|---|
| Không thấy máy nào | Bấm **Thêm IP…** ở một trong hai máy; nếu vẫn không được, kiểm tra tường lửa của cả hai |
| `ping` được nhưng không thấy nhau | Tường lửa chặn Java, xem mục tường lửa trong README |
| `ping` cũng không được | Wi-Fi cô lập các máy, đổi sang router riêng hoặc điểm phát di động |
| Thấy máy nhưng không thấy tệp | Cổng TCP bị chặn, hoặc máy kia chưa băm xong tệp |
| "Thư mục đang được một cửa sổ LanShare khác dùng" | Đã có một cửa sổ đang mở |
