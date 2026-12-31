# Kế hoạch kiểm thử và tiêu chí nghiệm thu

## Kết quả Task 8.1 trên local ngày 26/12/2026

Luồng API thực tế đã tạo hồ sơ test mới cho P01–P05, lưu nháp, upload PDF lên SeaweedFS, nộp, tiếp nhận và xử lý. P01/P02/P04 được phê duyệt; P03 được yêu cầu bổ sung, nộp lại vòng 2 rồi phê duyệt; P05 bị từ chối. Kiểm tra lỗi thiếu trường và thiếu giấy tờ trả 422, If-Match cũ trả 412, tài khoản khác xem hồ sơ hoặc kết quả trả 404. P03 còn đủ hai snapshot và giấy tờ theo từng lần nộp. Một hồ sơ nháp P04 cũ vẫn dùng schema đã ghim ở phiên bản 2 sau khi phiên bản mới được phát hành.

Playwright Chrome đã kiểm tra người dân đăng nhập và mở Renderer của cả 5 thủ tục, người dân thấy kết quả ở chế độ chỉ đọc, cán bộ thấy trạng thái và số lần nộp trong tab Hồ sơ của tôi. Các bước nhập, lưu, upload và chuyển trạng thái trong lượt này được chạy qua API; chưa tự động thao tác đầy đủ năm luồng đó trên giao diện. Kết quả và ID hồ sơ test nằm trong `.local/task-8.1-results.json`, không đưa dữ liệu local vào Git.

Rà soát nghiệp vụ 31/12/2026 **chỉ cập nhật tài liệu, chưa chạy test mới**. Kết quả kỹ thuật trên cấu hình `demo-local` không phải bằng chứng đã đúng Mẫu 2/3/4/12 hoặc thẩm quyền địa bàn. Các ca nghiệm thu bổ sung dưới đây cần BA chốt mapping và nguồn dữ liệu trước khi triển khai.

|Nhóm nghiệm thu nghiệp vụ|Ca normal và error cần kiểm tra|Điều kiện đạt|
|---|---|---|
|P01–P03|Từng mẫu đề nghị, điều lệ, danh sách thành viên/cổ đông, chủ sở hữu hưởng lợi và nhánh cá nhân/tổ chức/nước ngoài; thiếu giấy tờ thực sự bắt buộc và trường hợp được miễn bản sao cá nhân.|Field và giấy tờ khớp phụ lục đã ký theo từng trường hợp; file demo không được nghiệm thu là mẫu chính thức.|
|P04–P05|Đổi tên hoặc địa chỉ đúng phần Mẫu 12; quyết định chủ sở hữu đúng nội dung; P05 chuyển tỉnh, đổi cơ quan thuế và thay đổi địa giới hành chính đơn thuần.|Chọn đúng cơ quan tiếp nhận và điều kiện thuế; không yêu cầu giấy tờ suy diễn, không nhận định tên hợp lệ khi chưa đối chiếu cơ sở dữ liệu quốc gia.|
|Địa bàn và đơn vị|Hai cán bộ cùng role OFFICER ở hai tỉnh/đơn vị; hồ sơ ở tỉnh trụ sở hiện tại và tỉnh trụ sở mới; thử list, detail, receive, download và quyết định bằng ID trực tiếp.|Chỉ đơn vị/cán bộ được phân quyền nhìn và xử lý; FE ẩn đúng nhưng BE vẫn chặn request trực tiếp. Hiện chưa thể chạy đạt vì schema chưa có phạm vi.|
|Thời hạn|Nộp trong giờ, ngoài giờ, ngày nghỉ, yêu cầu bổ sung, nộp lại, sát hạn 60 ngày và quá hạn.|Mốc, ngày đến hạn và cảnh báo theo quy tắc BA duyệt; không dùng `updated_at` để tính; không tự hủy khi chưa duyệt trạng thái/quy trình. Hiện chưa triển khai.|
|Workflow|Lưu nháp thiếu, nộp lần đầu, hai cán bộ cùng nhận, xét duyệt, bổ sung có lý do, nộp lại, approve/reject, xem kết quả và file theo round.|Đúng quyền, ETag, snapshot, history, transaction; không tạo vòng/result trùng. Đã có test kỹ thuật, cần chạy lại sau khi thêm địa bàn và biểu mẫu chính thức.|
|Lịch sử bản nộp|Nộp hai vòng với một file thay đổi và một file giữ nguyên; cán bộ/người dân xem từng vòng, thử ID round và file của hồ sơ khác.|API/FE trả đúng snapshot từng vòng, chặn truy cập ngoài quyền, bản cũ không đổi. DB đã lưu, màn hình/API đọc từng vòng chưa có.|
|Trả kết quả|Nội dung quyết định và người ký, văn bản kết quả, giấy tiếp nhận/hẹn trả, thời điểm trả, người nhận.|Chỉ nghiệm thu sau khi xác định mẫu và kênh pháp lý. Status APPROVED local không đồng nghĩa Giấy chứng nhận đã được cấp.|

T01 dùng để review thiết kế. Kết quả khởi tạo của T02 nằm trong [evidence ngày 17/12](evidence/2026-12-17/README.md). Các ca tích hợp dùng PostgreSQL thật qua Compose hoặc Testcontainers, SeaweedFS local và hai phiên trình duyệt độc lập khi cần kiểm tra phân quyền.

Chuẩn bị hai tài khoản người dân A, B và hai cán bộ X, Y. Chỉ X có thêm quyền quản lý mẫu. Mỗi ca bắt đầu từ bộ dữ liệu giả ban đầu trong DB test riêng. Ví dụ, để kiểm tra quyền tải file, A nộp P04 rồi B dùng chính fileId của A để gọi API.

|ID và giai đoạn|Thao tác|Kết quả phải quan sát|
|---|---|---|
|T01 · Thiết kế|Rà từng P01–P05 từ nguồn tới ca kiểm thử, đối chiếu mỗi cạnh với API và history|Đủ 8 tài liệu, 5 nguồn theo thủ tục, 8 trạng thái, mọi điểm chưa xác minh được đánh dấu, không có mã chức năng.|
|T02 · Nền tảng|Build bốn app, khởi động DB trống, chạy Flyway hai lần, restart stack, mô phỏng migration lỗi|Một lịch sử, không nhân seed, dữ liệu còn sau restart, lỗi migration chặn BE.|
|T03 · Quyền|Thử token sai audience, hết hạn, tài khoản khóa, Y gọi Builder, B đổi id sang hồ sơ A|401/403/404 đúng hợp đồng, không lộ dữ liệu và không thay đổi DB.|
|T04 · Mẫu|X tạo v1, publish, thử sửa schema và giấy tờ trực tiếp, clone v2, chạy hai publish với cùng expectedPublishedId|Bản cũ bất biến, tối đa một bản phát hành, nháp cũ vẫn mở v1, tạo mới dùng bản thắng.|
|T05 · Validator|Chèn script, URL ngoài, khóa lạ, điều kiện không hỗ trợ. Bỏ qua FE gửi dữ liệu sai và so với Renderer|Không thực thi mã, từ chối cấu hình lỗi, BE chặn nộp sai, cho lưu nháp thiếu.|
|T06 · Tệp|Tạm dừng PUT, đọc PENDING bằng connection khác. Dừng BE sau PUT trước TX2 và khởi động lại. Giả lập S3 mất kết nối, sai hash và thiếu object|Thấy PENDING trước PUT, job phục hồi đúng READY hoặc FAILED theo chính sách, không nộp tệp lỗi. TX1 rollback không có PUT.|
|T07 · Liên kết|Gắn file khác app hoặc document khác schema, thử sai MIME, quá cỡ và tải file ngoài vòng|API chặn, FK ghép từ chối insert chéo, không rò nội dung.|
|T08 · Tranh chấp|Dùng barrier để hai request cùng ETag chạy đồng thời. Thử riêng từng cặp lưu nháp, nộp, X/Y cùng nhận và duyệt/từ chối|Mỗi cặp chỉ một ghi thành công, không mất bản sửa, chỉ một vòng mới, một cán bộ, tối đa một result. Bên thua nhận lỗi theo hợp đồng.|
|T09 · Luồng|Với mỗi trạng thái, chạy unit test cho mọi hành động. Thử sai vai trò, thiếu lý do, bỏ bước và đổi cán bộ|Chỉ các cạnh cho phép thành công, lý do hiển thị đúng, không ghi history cho lỗi.|
|T10 · Bổ sung|Nộp hai tệp, yêu cầu bổ sung hai lần, mỗi lần giữ một và thay một, thử sửa vòng đầu|Ba snapshot cùng mã, số vòng 1–3, key giữ nguyên cho file cũ, key mới khi thay, vòng đầu không đổi, giữ cán bộ.|
|T11 · Giao dịch|Gây lỗi khi ghi history sau insert submission và khi ghi result sau cập nhật trạng thái. Mất phản hồi sau commit rồi gửi lại|Rollback giữ nguyên nháp hoặc UNDER_REVIEW tương ứng, không có bản ghi lẻ. Retry không nhân đôi sau commit.|
|T12 · Cleanup (hoãn)|Chạy hai job, chạy song song gắn nháp với dọn file, giả lập DELETE timeout. Dùng hạn giả trong môi trường test|Mặc định không xóa. Khi bật chỉ dọn file đủ điều kiện, không xóa file đã gắn hoặc cần giữ, retry không tạo tham chiếu hỏng.|
|T13 · E2E|Chạy từng dòng bên dưới trên hai FE, kiểm tra DB, object và màn hình kết quả|Cả năm luồng đều chạy thành công, tải đúng tệp, lịch sử và kết quả khớp vòng cuối.|

## T03 trong Phase 3

Chạy theo [README](../README.md). Với hai API, thử không có token, sai mật khẩu, đúng mật khẩu, sai phân hệ và token bị sửa chữ ký. Mỗi lần gọi /me thành công phải nhận đúng login và role, không có mật khẩu hay token trong profile.

Dùng dan02 đăng nhập trước khi khóa tài khoản. Trong lúc bị khóa, cả login và /me với token cũ phải trả 401. Mở lại tài khoản sau test. Dùng cùng endpoint kiểm tra quyền quản lý mẫu, canbo01 phải nhận 204 và canbo02 nhận 403. Unit test kiểm riêng token hết hạn, thiếu exp, sai issuer và sai audience với cùng khóa ký.

Playwright kiểm tra chuyển hướng khi chưa đăng nhập, đăng nhập, quyền hiển thị và đăng xuất. Đẩy đồng hồ trình duyệt thêm 901 giây để kiểm tra hết phiên. Đây là test timer của FE. Test JWT hết hạn chạy độc lập trên Java. Các ca gọi Builder và đổi ID hồ sơ chờ triển khai API tương ứng.

## T13 đi qua cả hai phân hệ

|Thủ tục|Dữ liệu và nhánh thử|Điểm phân biệt|
|---|---|---|
|P01|Chủ cá nhân và tổ chức, duyệt|Mẫu 2, kiểm nhánh đại diện, không ép bản sao cá nhân vô điều kiện.|
|P02|Có 02 và 50 thành viên hợp lệ; thử 01, 51 và dòng trùng; bổ sung rồi duyệt|Đối chiếu khoản 1 Điều 46: số thành viên hợp lệ 02–50, không chỉ số dòng DataGrid. Mẫu 3 và danh sách 6 giữ đúng từng dòng sau nộp lại. Đây là ca nghiệm thu dự kiến, chưa chạy trên mẫu nghiệp vụ chính thức.|
|P03|Thành lập mới với 03 cổ đông sáng lập và tỷ lệ đăng ký mua đạt 20%; thử 0–2 cổ đông hoặc tỷ lệ dưới 20%; có/không có nhà đầu tư nước ngoài|Đối chiếu khoản 1–2 Điều 120; Mẫu 4/7 bắt buộc cho P03, Mẫu 8 theo nhà đầu tư nước ngoài và Mẫu 10 theo điều kiện. Ngoại lệ chuyển đổi/tổ chức lại không áp dụng cho P03. Đây là ca nghiệm thu dự kiến, chưa chạy trên mẫu nghiệp vụ chính thức.|
|P04|Đổi tên, duyệt|Đúng phần tên mẫu 12 và quyết định hoặc nghị quyết đúng nội dung.|
|P05|Đổi trụ sở, bổ sung rồi từ chối|Đúng phần địa chỉ mẫu 12, kiểm tra nhánh thuế thủ công, không yêu cầu chứng từ suy diễn.|

Nếu P04 chạy được với mẫu giả, team có thể xác nhận luồng nộp và duyệt. Để nghiệm thu nghiệp vụ, BA còn cần đối chiếu từng trường và ngoại lệ với bảng đã duyệt của từng thủ tục.

Cuối ngày, tất cả ca trong [kế hoạch](IMPLEMENTATION_PLAN.md) của ngày đó phải pass và có evidence. Lỗi phân quyền, mất dữ liệu, ghi trùng hoặc sai phiên bản chặn nghiệm thu. Ghi rõ ca chưa chạy, lý do và ngày chạy lại.
