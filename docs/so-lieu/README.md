# Số liệu đo hiệu năng

`do-tren-mot-may.csv` đo ngày 13/12/2026 bằng `lanshare.Benchmark 100 5`: tệp 100 MB, 5 lần mỗi cấu hình. **Nguồn và máy nhận chạy trên cùng một máy** (Intel Core i5-12500H, RAM 16 GB, SSD, Windows 11, JDK 25), nên số liệu chưa có ảnh hưởng của card mạng, dây hay Wi-Fi. Mỗi lần đo đều kiểm tra lại hash của tệp nhận được.

Trung vị của 5 lần:

| Tình huống | 1 nguồn | 2 nguồn | 3 nguồn |
|---|---|---|---|
| Mỗi nguồn giới hạn 5000 KB/s | 20,49 giây | 10,27 giây | 6,98 giây |
| Không giới hạn | 1,21 giây | 0,50 giây | 0,36 giây |

| Sự cố (2 nguồn tốt + 1 nguồn hỏng ở mảnh đầu tiên, 5000 KB/s) | Thời gian tải | Lúc đứng yên lâu nhất | Mảnh mất được tải lại xong sau |
|---|---|---|---|
| Nguồn đóng kết nối | 10,26 giây | 0,16 giây | 5,66 giây |
| Nguồn im lặng | 10,27 giây | 0,14 giây | 10,25 giây |

Cách đọc:

- Khi có giới hạn, tốc độ tăng gần đúng theo số nguồn. Khi không giới hạn, mức tăng đến từ việc dùng nhiều nhân CPU; trên LAN thật, card mạng của máy nhận sẽ là giới hạn và thêm nguồn có thể không nhanh hơn.
- Mất một nguồn thì thời gian bằng trường hợp chỉ có 2 nguồn: sự cố không làm mất thêm thời gian.
- Mảnh bị mất quay về danh sách chung và được chọn ngẫu nhiên, nên thời điểm tải lại không cố định. Trong lúc đó các mảnh khác vẫn được tải.

Cột trong tệp CSV: `gian_doan_dai_nhat_giay` là khoảng dài nhất không có mảnh nào hoàn thành; `tai_lai_manh_mat_giay` tính từ lúc nguồn hỏng đến lúc mảnh dở được nguồn khác tải xong.
