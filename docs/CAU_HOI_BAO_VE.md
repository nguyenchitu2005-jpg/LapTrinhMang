# Câu hỏi có thể gặp khi bảo vệ

Mỗi người phải tự trả lời được phần mình phụ trách mà không nhìn giấy, và mở được đúng chỗ trong mã. Bốn câu ở mục "Cả nhóm" thì ai cũng phải trả lời được.

## Cả nhóm

**Đồ án khác gì thư mục dùng chung của Windows?**
Không có máy chủ nên không có máy nào tắt đi mà làm mọi lượt tải dừng. Tệp được lấy từ mọi máy đang có nó. Mất kết nối thì tự tải tiếp, và từng mảnh được kiểm tra bằng SHA-256.

**"Phân tán" thể hiện ở đâu?**
Mọi máy chạy cùng một chương trình, vừa phát vừa nhận. Máy mới tải được vài mảnh đã phát lại các mảnh đó. Máy có tệp gốc có thể rời đi: các máy còn lại ghép phần của nhau thành tệp đủ.

**Thêm nguồn có luôn nhanh hơn không?**
Không. Nhanh hơn khi từng nguồn chậm hơn đường nhận của máy tải, ví dụ Wi-Fi hoặc máy bận. Trên LAN dây, một nguồn có thể đã dùng hết băng thông của máy nhận. Khi đó lợi ích còn lại là chịu lỗi. Nói thẳng điều này, kèm điều kiện đo.

**Truyền tệp có đa luồng không? Những luồng nào?**
Có, ở cả hai phía. Khi được hỏi, mở đúng tệp và chỉ vào chỗ tạo luồng.

| Phía | Luồng | Việc | Chỗ trong mã |
|---|---|---|---|
| Tải | Một luồng cho mỗi nguồn | Chọn mảnh, tải, kiểm tra hash, ghi đĩa, lặp lại | `Download.hire()`, `Worker.run()` |
| Tải | Một luồng giám sát cho mỗi lượt tải | Mỗi 2 giây mở kết nối tới nguồn mới hoặc nguồn quay lại | `Download.launch()`, `supervise()` |
| Gửi | Một luồng chờ kết nối | Nhận kết nối mới | `PeerServer.acceptLoop()` |
| Gửi | Một luồng ảo cho mỗi kết nối | Trả lời yêu cầu của một máy | `PeerServer.serve()` |
| Phát hiện máy | Hai luồng | Một luồng gửi `HELLO`, một luồng nhận | `Discovery.helloLoop()`, `receiveLoop()` |

Tải từ 3 máy thì có 3 luồng nhận dữ liệu cùng lúc. Bằng chứng: tải 100 MB, mỗi nguồn giới hạn 5000 KB/s, đo trên cùng một máy, mất 20,5 giây với 1 nguồn, 10,3 giây với 2 nguồn và 7,0 giây với 3 nguồn. Khi demo, chỉ vào các ô ba màu hiện xen kẽ trên bản đồ mảnh.

## TV1: phát hiện máy và giao diện (`Discovery`, `App`, `MainWindow`, `PeerList`, `PieceMap`, `Theme`)

**Vì sao dùng UDP multicast mà không dùng TCP?**
Chưa biết địa chỉ máy kia thì không mở được kết nối TCP. Một gói multicast tới mọi máy trong nhóm. Mất một gói không sao vì 3 giây sau có gói khác.

**Vì sao multicast mà không broadcast?**
Chỉ máy đã tham gia nhóm mới nhận, không làm phiền các máy khác. Cả hai đều có thể bị Wi-Fi chặn, nên có thêm nút **Thêm IP…** gửi `PING` thẳng tới một máy.

**Vì sao phải gửi qua từng card mạng?**
Máy cài Docker hoặc máy ảo có nhiều card. Để hệ điều hành tự chọn thì gói có thể đi vào card ảo. Xem `broadcast()`.

**Làm sao biết một máy đã tắt?**
Thoát bình thường thì gửi `BYE`, bị xóa khỏi danh sách ngay. Tắt đột ngột thì sau 10 giây không có `HELLO` mới coi là offline.

**Vì sao giao diện không bị đứng khi tải?**
Băm tệp, gọi mạng và ghi đĩa đều chạy ở luồng khác. Luồng giao diện chỉ đọc trạng thái mỗi 500 ms.

## TV2: giao thức TCP (`Protocol`, `PeerServer`, `PeerClient`)

**TCP là dòng byte, làm sao biết một thông điệp kết thúc ở đâu?**
Mỗi lệnh có định dạng cố định, ghi trong `docs/GIAO_THUC.md`. Độ dài mảnh và bitmap được tính từ manifest, không đọc từ mạng.

**Máy xấu khai độ dài 2 GB thì sao?**
Không được cấp bộ nhớ. Số tệp, số mảnh và độ dài tên đều bị kiểm tra với giới hạn trước khi tạo mảng.

**Máy khác có đọc được tệp chưa chia sẻ không?**
Không. Yêu cầu chỉ chứa `fileId`, không chứa đường dẫn. Không có trong danh sách chia sẻ thì trả `NOT_FOUND`.

**Vì sao dùng luồng ảo ở phía phát?**
Mỗi kết nối phần lớn thời gian là chờ. Luồng ảo rẻ nên mỗi kết nối dùng một luồng, mã vẫn viết tuần tự dễ đọc.

**Giới hạn tốc độ gửi để làm gì?**
Để mô phỏng nguồn chậm khi đo và demo. Mặc định không giới hạn. Xem `throttle()`.

## TV3: dữ liệu và phục hồi sau khi tắt đột ngột (`Manifest`, `Store`)

**Vì sao mảnh 1 MiB?**
Nhỏ quá thì manifest lớn và nhiều lượt hỏi đáp. Lớn quá thì mất nhiều dữ liệu khi đứt kết nối. Với 1 MiB, tệp 1 GB có 1024 mảnh, manifest khoảng 32 KB, và mỗi lần đứt mất tối đa 1 MiB cho mỗi nguồn.

**Vì sao không lưu tệp tiến độ?**
Mất điện có thể để lại tiến độ ghi "đã có mảnh 5" trong khi dữ liệu chưa xuống đĩa. Băm lại `.part` thì kết luận luôn dựa trên dữ liệu thật. Cái giá là mở chương trình chậm hơn: khoảng 2 giây với tệp 1 GB đã tải một nửa.

**Nhận manifest từ máy lạ, sao tin được?**
Tính lại `fileId` từ manifest rồi so với `fileId` đã hỏi. Sửa một byte trong manifest thì không khớp. Điều này không chứng minh người chia sẻ là ai; đó là hạn chế, vì chưa có xác thực.

**Tên tệp là `..\..\x.exe` thì sao?**
Tên được làm sạch trước khi ghi đĩa: bỏ `\`, `/`, `:`, và tránh các tên như `CON`. Tệp luôn nằm trong thư mục `LanShare`.

**Mất điện đúng lúc đổi tên `.part`?**
Meta được ghi trước. Nếu `.part` còn đó thì lần mở sau vẫn coi là đang tải và hoàn tất lại. Xem `finish()` và `load()`.

## TV4: tải đa nguồn và phục hồi kết nối (`Download`)

**Vì sao không chia đều tệp cho các nguồn?**
Khi đó nguồn chậm nhất quyết định thời gian, và một nguồn chết thì phải chia lại. Lấy từng mảnh từ danh sách chung thì nguồn nhanh tự nhận nhiều hơn.

**Hai luồng có tải cùng một mảnh không?**
Bình thường không: chọn mảnh và đánh dấu "đang tải" nằm trong cùng một khối `synchronized`. Ở cuối tệp thì cố ý cho tải trùng, tối đa 2 nơi, để một nguồn chậm không giữ chân cả tệp. Mảnh tới sau bị bỏ và không được đếm.

**Chỉ một máy có tệp thì có mấy luồng tải?**
Một luồng nhận dữ liệu. Chương trình mở một kết nối cho mỗi nguồn, không mở nhiều kết nối tới cùng một máy. Trong LAN, một kết nối TCP thường đã dùng được hết băng thông, nên mở thêm ít có lợi. Đây là lập luận thiết kế, nhóm chưa đo để so sánh. Có thêm máy có tệp thì số luồng tự tăng.

**Một nguồn chậm có làm các luồng khác phải đợi không?**
Không. Luồng chờ mạng không giữ khóa, nên các luồng khác vẫn chọn và tải mảnh bình thường.

**Vì sao chọn mảnh hiếm nhất?**
Nếu chỉ một máy có mảnh đó và nó sắp tắt, lấy sớm thì không mất. Bằng nhau thì chọn ngẫu nhiên để hai máy cùng tải có mảnh khác nhau mà đổi.

**Rút dây mạng khác gì tắt chương trình?**
Tắt chương trình thì TCP báo ngay. Rút dây thì không có thông báo nào, chỉ biết khi đọc quá 10 giây. Trong lúc đó các nguồn khác vẫn tải.

**Máy nhận đổi IP sau khi có mạng lại thì sao?**
Không ảnh hưởng. Máy nhận là bên mở kết nối, và nó mở kết nối mới tới từng nguồn. Đã thử: rút mạng 60 giây, cắm lại với IP khác, tải tiếp sau 4,9 giây.

**Có nguy cơ deadlock không?**
Không giữ khóa của `Download` khi chờ mạng hoặc ghi đĩa. `Store` có thứ tự khóa cố định: khóa `Store` trước, khóa `Entry` sau.

## Câu hỏi khó, trả lời thẳng

| Câu hỏi | Trả lời |
|---|---|
| Có mã hóa, xác thực không? | Không. Ai cùng LAN cũng tải được tệp đang chia sẻ. Hướng phát triển: TLS và mã ghép nối |
| Chạy qua Internet được không? | Không. Multicast không qua router, và chưa xử lý NAT |
| Khác gì BitTorrent? | Mượn ý tưởng chia mảnh, mảnh hiếm trước, tải trùng cuối tệp. Không có tracker, không có cơ chế ăn miếng trả miếng, vì trong LAN các máy hợp tác |
| Đã thử trên mấy máy thật? | [Nhóm trả lời theo đúng những gì đã thử] |
