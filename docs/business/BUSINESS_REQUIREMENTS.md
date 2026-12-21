# Người dân và cán bộ xử lý hồ sơ thế nào?

Ví dụ, một công ty TNHH một thành viên cần đổi tên. Người nộp chọn P04, điền phần đổi tên của Mẫu 12, đính kèm quyết định của chủ sở hữu rồi lưu nháp. Người đăng nhập có thể là người đi nộp thay. Tài khoản local chỉ cho biết ai thao tác, chưa chứng minh được tư cách đại diện.

Khi người dân bấm Nộp, Backend kiểm tra dữ liệu và giấy tờ theo phiên bản mẫu của hồ sơ. Nếu hợp lệ, hệ thống lưu lần nộp đầu tiên. Người dân tra cứu bằng mã hồ sơ và chỉ xem được hồ sơ của mình.

Cán bộ lọc hàng đợi theo mã, thủ tục hoặc trạng thái rồi nhận hồ sơ. Giả sử quyết định đính kèm lại nói về đổi trụ sở. Cán bộ ghi rõ nội dung cần sửa và yêu cầu bổ sung. Người dân xem thông báo, thay file trên bản nháp và nộp lại cùng mã. Cán bộ có thể mở cả hai lần nộp để đối chiếu.

Khi duyệt hoặc từ chối, cán bộ trả kết quả trong hệ thống. Nếu từ chối, cán bộ phải ghi lý do. Từ lúc đó người dân chỉ được xem lịch sử và kết quả. Bản demo local không cấp giấy chứng nhận có giá trị pháp lý.

## Năm thủ tục trong MVP

P01–P05 là mã nội bộ. Link ở từng dòng dẫn tới hướng dẫn trên Cổng đăng ký doanh nghiệp.

|Mã và nguồn Cổng|Nội dung kê khai cần phân biệt|Thành phần theo hướng dẫn và điểm cán bộ kiểm tra|
|---|---|---|
|[P01 TNHH một thành viên](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=18&lhID=3)|Thành lập, chủ sở hữu cá nhân hoặc tổ chức|Giấy đề nghị mẫu 2 theo TT121, điều lệ. Đối chiếu tư cách chủ sở hữu và người đại diện với giấy tờ theo trường hợp.|
|[P02 TNHH hai thành viên trở lên](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=23&lhID=4)|Thành lập, danh sách thành viên và phần vốn góp|Giấy đề nghị mẫu 3 theo TT121, điều lệ, danh sách thành viên mẫu 6 theo TT68. Đối chiếu từng thành viên với điều lệ.|
|[P03 Cổ phần](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=8&lhID=1)|Thành lập, phân biệt cổ đông sáng lập và nhà đầu tư nước ngoài|Giấy đề nghị mẫu 4 theo TT121, điều lệ, danh sách sáng lập mẫu 7 và danh sách nhà đầu tư nước ngoài mẫu 8 theo TT68 theo đối tượng áp dụng. Kiểm tra người cùng thuộc hai nhóm.|
|[P04 Đổi tên TNHH một thành viên](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=19&lhID=3)|Đối chiếu doanh nghiệp hiện hữu và tên đề nghị|Mẫu 12 theo TT121 phần đổi tên, bản chính hoặc bản sao nghị quyết hoặc quyết định của chủ sở hữu về đổi tên. Không kết luận tên khả dụng từ DB local.|
|[P05 Đổi trụ sở TNHH một thành viên](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=19&lhID=3)|Đối chiếu trụ sở chính hiện tại và nơi chuyển đến|Mẫu 12 theo TT121 phần địa chỉ, bản chính hoặc bản sao nghị quyết hoặc quyết định của chủ sở hữu về đổi trụ sở. Rà soát khả năng đổi cơ quan thuế quản lý, chưa yêu cầu tệp xác nhận thuế.|

Với P01–P03, cán bộ kiểm tra danh sách chủ sở hữu hưởng lợi mẫu 10 theo TT121 nếu có. Phân biệt giấy tờ pháp lý cá nhân với giấy tờ tổ chức, văn bản cử đại diện và giấy tờ của người đại diện. Theo các hướng dẫn trên, xét miễn bản sao cá nhân khi kê khai định danh đúng khoản 1 Điều 11 NĐ168 cho đúng đối tượng. Không mặc định yêu cầu ảnh CCCD.

Với tổ chức nước ngoài rà soát hợp pháp hóa lãnh sự và ngoại lệ. Với nhà đầu tư nước ngoài rà soát điều kiện cần giấy chứng nhận đăng ký đầu tư. Người được tổ chức cử làm đại diện và người được ủy quyền đi nộp hồ sơ có thể là hai người khác nhau.

Một số thông tin đã có trên biểu mẫu. Chỉ yêu cầu upload file riêng khi có căn cứ. P04/P05 chấp nhận một trong hai loại văn bản đúng nội dung. MVP xét từng thay đổi riêng, chưa xử lý hồ sơ gộp, chuyển đổi loại hình hay tổ chức lại.

## Căn cứ đã đối chiếu ngày 17/12/2026

- [Danh mục văn bản của Cổng](https://dangkykinhdoanh.gov.vn/vn/pages/Vanban.aspx) liệt kê Luật Doanh nghiệp 59/2020/QH14 và Luật sửa đổi 76/2025/QH15. Đối chiếu nhóm Điều 21–24 về hồ sơ thành lập và Điều 30 về thay đổi với hướng dẫn từng loại hình ở trên.
- Đối chiếu [Nghị định 168/2025](https://xaydungchinhsach.chinhphu.vn/toan-van-nghi-dinh-168-2025-nd-cp-ve-dang-ky-doanh-nghiep-119250702175708554.htm) cùng [296/2026 sửa đổi, hiệu lực 23/07/2026](https://chinhphu.vn/?docid=218986&pageid=27160&typegroupid=4). Cần kiểm tra bản hợp nhất trước khi tự động hóa ngoại lệ định danh, ủy quyền, thuế và thời hạn.
- Tra cứu [TT 68/2025/TT-BTC](https://dangkykinhdoanh.gov.vn/vn/Pages/ChiTietVanBan.aspx?vID=27044) với [TT 121/2026/TT-BTC](https://dangkykinhdoanh.gov.vn/vn/Pages/ChiTietVanBan.aspx?vID=27056) [hiệu lực 21/08/2026](https://sotuphap.tuyenquang.gov.vn/vi/tin-bai/bo-tai-chinh-sua-doi-bo-sung-mot-so-bieu-mau-dang-ky-doanh-nghiep?id=255803&type=NEWS). Số mẫu ở trên theo từng trang hướng dẫn của Cổng. Đã đối chiếu danh mục, chưa kiểm từng ô và chú thích trong tệp phụ lục ký ban hành. Chưa xác nhận đầy đủ mọi thay đổi pháp luật đến ngày chốt.

## Điều kiện phát hành biểu mẫu

Chỉ cán bộ được cấp thêm quyền quản lý mẫu mới được dùng Builder để cấu hình, xem thử, gắn căn cứ và phát hành mẫu. Cán bộ xử lý hồ sơ thông thường không có quyền này.

1. BA đối chiếu từng field Form.io gồm mẫu, mục, trích dẫn, điều kiện hiển thị, bắt buộc, ngoại lệ, cách ký và hình thức cung cấp. So sánh phụ lục gốc với trang Cổng, ghi ngày kiểm. Nếu chưa rõ điều kiện áp dụng, team chỉ test trên mẫu giả có ghi chú và chưa phát hành mẫu nghiệp vụ.
2. Xác minh trường hợp không có cổ đông sáng lập, nghĩa vụ cập nhật thông tin hưởng lợi khi P04/P05, quy định chuyển tiếp, ủy quyền nộp, miễn giấy tờ và thủ tục thuế trước chuyển trụ sở. Không thêm hợp đồng thuê hay tài liệu chứng minh tên theo suy đoán.
3. Trang P01 nêu 03 ngày làm việc từ khi nhận hồ sơ. Chưa chốt mốc nhận điện tử, cách tính lại khi bổ sung, hạn bổ sung, phí, thẩm quyền địa phương và thời hạn bảo quản cho cả năm quy trình. MVP chỉ ghi thời điểm, không tự hết hạn. Chưa tích hợp định danh quốc gia, ký số, thanh toán, liên thông thuế hay Cổng thật.
