# Kiến trúc chạy local

Mỗi phân hệ có một Frontend Next.js và một Backend Spring Boot riêng. Hai Backend cùng đọc và ghi một PostgreSQL. Khi người dân nộp xong và Transaction đã commit, cán bộ có thể thấy hồ sơ ngay lần tải hàng đợi tiếp theo. Citizen API không cần gọi Officer API để đồng bộ trạng thái.

PostgreSQL lưu dữ liệu kê khai, phiên bản mẫu và metadata của file. SeaweedFS lưu nội dung file. Khi cán bộ mở quyết định đổi tên, Officer API kiểm tra người được giao và lần nộp trong DB trước khi dùng object key để đọc file qua S3.

```mermaid
flowchart LR
  C[Người dân] --> N[Next.js citizen 3100]
  O[Cán bộ] --> M[Next.js officer 3101]
  N -->|HTTP| A[Spring Boot citizen 18180]
  M -->|HTTP| B[Spring Boot officer 18181]
  A --> P[(PostgreSQL)]
  B --> P
  F[Flyway chạy một lần] --> P
  A -->|PUT HEAD GET DELETE| S[(SeaweedFS S3 private)]
  B -->|GET| S
  J[Scheduled Job trong citizen API] --> P
  J --> S
```

## Các phần trong monorepo

|Đường dẫn|Trách nhiệm|
|---|---|
|apps/citizen-web, apps/officer-web|Hai build Next.js TypeScript. Renderer phía client ở cả hai, Builder chỉ tải trong trang quản lý mẫu. Chuyển tiếp API cùng origin tới đúng BE.|
|services/citizen-api|Java 21 Spring Boot, tài khoản dân, danh mục, nháp, upload qua server, nộp, theo dõi, job tệp.|
|services/officer-api|Java 21 Spring Boot, hàng đợi, xử lý, tải theo lần nộp, quản lý phiên bản.|
|libs/domain|Enum trạng thái hồ sơ dùng chung. Controller, validation, transaction và repository nằm trong từng Backend; hai Backend không gọi vòng qua HTTP.|
|libs/security|Dùng chung cấu hình Spring Security, đọc tài khoản, kiểm tra BCrypt và JWT. Tách khỏi domain để domain không phụ thuộc HTTP hoặc JDBC.|
|libs/portal|Hai Frontend dùng chung phần quản lý phiên và proxy cho login, me. Mỗi app giữ route và nhận diện riêng.|
|db/migration, infra|Một lịch sử Flyway và Compose. PostgreSQL và SeaweedFS có volume riêng. Cấu hình demo P01–P05 nằm trong `infra/forms/config`, nạp qua Officer API, không nằm trong migration.|

Sơ đồ ghi cổng host trên loopback. Trong mạng Compose, Next.js gọi API theo tên service ở cổng 8080. Khi PostgreSQL sẵn sàng, Flyway chạy migration cho cả hai Backend. Actuator kiểm tra kết nối DB. Smoke test S3 dùng AWS CLI riêng. Citizen API upload/download và job đối soát dùng SeaweedFS qua S3; Officer API đọc file của bản nộp theo quyền cán bộ.

Nếu migration lỗi, dừng Backend, sửa bằng migration kế tiếp khi đã áp dụng. S3 mất kết nối sau khởi động vẫn cho đọc dữ liệu DB, trả lỗi tạm thời khi cần nội dung tệp. Kiểm thử restart giữ cả DB lẫn object. Chưa dùng Kafka, Redis, Kubernetes, workflow engine hoặc Form.io server.

## Form.io và Versioning

Web cán bộ dùng Form.io JS cài trong project. Trang /forms tải Builder và preview trên trình duyệt sau khi kiểm tra role. Proxy của officer-web chuyển tiếp API bản nháp và phát hành, gồm If-Match và ETag. V5 thêm DEMO_A/B và hàm khóa procedure; V7 thêm danh mục loại giấy tờ dùng chung. Officer API chỉ được SELECT danh mục. Không có mẫu chính thức trong migration.

Khi phát hành, Officer API khóa thủ tục trước rồi khóa bản nháp và bản đang áp dụng theo thứ tự UUID. Sau khi lấy khóa, Service đọc lại version, trạng thái và ID bản hiện hành, kiểm tra trường và giấy tờ. Hai lệnh đổi trạng thái dùng chung Transaction. Nếu lệnh thứ hai thất bại, bản cũ vẫn được áp dụng.

Ví dụ, P02 có danh sách thành viên. Builder cho phép cán bộ cấu hình danh sách dạng datagrid. Renderer hiển thị từng dòng cho người dân nhập. Nếu người dùng gửi thẳng request có một dòng sai kiểu dữ liệu, Backend vẫn phải phát hiện được lỗi dù request bỏ qua Renderer.

Lưu JSON Form.io và cấu hình tài liệu trong cùng phiên bản. Builder chỉ cho component đã kiểm thử gồm đúng textfield, number, select tĩnh và datagrid một cấp. Chặn script, HTML tùy ý, custom validation JS, URL ngoài, khóa trùng hoặc nguy hiểm và độ sâu vượt giới hạn cấu hình. Tệp do API riêng quản lý.
Frontend hỗ trợ nhập liệu. Backend kiểm tra lại kiểu, khóa hợp lệ, cấu trúc lặp, quy tắc điều kiện khai báo và giấy tờ khi nộp.

Java kiểm required, minLength/maxLength cho chuỗi, min/max cho số, giá trị thuộc danh sách select, min/max số dòng và từng field trong datagrid. Ngoài danh sách này, kể cả regex và component lồng thêm, phải từ chối publish. Điều kiện chỉ dùng phép so sánh bằng hoặc khác và nhóm AND/OR được hỗ trợ. Từ chối phát hành nếu không biên dịch được luật hoặc thiếu căn cứ. Test cùng bộ dữ liệu trên Renderer và Java. Nháp cho thiếu giá trị bắt buộc nhưng vẫn kiểm tra cấu trúc và dung lượng.
Hồ sơ ghim schema từ lúc tạo nháp. Ví dụ, người dân đang khai P02 theo v1 thì v2 được phát hành. Hồ sơ mới dùng v2; hồ sơ cũ vẫn mở và nộp theo v1 trong bản demo. Nếu pháp lý yêu cầu đổi mẫu bắt buộc, team cần duyệt cách chuyển đổi trước khi áp dụng. Hệ thống không tự ánh xạ lại JSON.

## Bảo vệ dữ liệu

Mỗi Backend dùng Spring Security để kiểm tra chữ ký JWT theo thuật toán đã cấu hình, cùng các claim issuer, audience, exp và sub. Vì vậy token của người dân không dùng được ở Officer API.

Mỗi API dùng khóa HS256 riêng từ biến môi trường. Audience là citizen-api hoặc officer-api, issuer tương ứng là urn:dkdn:citizen-api hoặc urn:dkdn:officer-api. sub là UUID tài khoản. [Spring Security Resource Server](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html) kiểm chữ ký trước khi Backend kiểm claim và đọc lại active, role trong DB. Mật khẩu demo dùng [BCrypt](https://docs.spring.io/spring-security/reference/features/authentication/password-storage.html) cost 12.

FE giữ token trong bộ nhớ theo `expiresIn` API trả về. FE gọi /me sau khi đăng nhập, mỗi phút và khi quay lại cửa sổ. Nếu không xác minh được phiên, FE xóa token và chuyển về /login. Không lưu token trong localStorage, cookie hay URL. Next.js proxy login, me và các API nghiệp vụ qua whitelist; Backend vẫn kiểm quyền dù FE có ẩn nút.

Backend lấy danh tính từ token và kiểm tra quyền trên từng hồ sơ. Dù người dùng thay ID trên URL hoặc tự gửi owner, role, status hay object key, họ vẫn chỉ được đọc dữ liệu thuộc phạm vi của mình.

Tách DB user migration và hai runtime, giới hạn quyền từng bảng và cột theo tác vụ. S3 cấp quyền riêng theo sơ đồ. Không đưa credential vào Git hay NEXT_PUBLIC.

Download qua Backend, Content-Disposition attachment, tên đã lọc, nosniff, no-store. Kiểm kích thước ở proxy và stream, đối chiếu MIME với chữ ký file và danh sách cho phép cần chốt. Không thực thi nội dung tải lên. Chưa có quét mã độc, chỉ dùng tệp thử an toàn.

Log requestId, actorId, action, appId, kết quả và lỗi phân quyền. Loại bỏ token, JSON kê khai, nội dung lý do, tên tệp và dữ liệu định danh khỏi log và evidence. Giới hạn local, chưa đánh giá điều kiện vận hành với dữ liệu thật.
