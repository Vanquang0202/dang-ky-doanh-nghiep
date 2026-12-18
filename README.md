# Đăng ký doanh nghiệp

MVP chạy local cho 5 thủ tục. Người dân lập và nộp hồ sơ. Cán bộ tiếp nhận, yêu cầu bổ sung và trả kết quả trên phân hệ riêng.

Phase 4.2 hỗ trợ tạo nháp, sao chép và phát hành biểu mẫu thử nghiệm ở phân hệ cán bộ. Chưa triển khai nộp hồ sơ hay xét duyệt.

## Chạy local

Dùng PowerShell tại thư mục gốc, Docker Desktop chạy Linux containers, Compose v2.38.1, JDK 21 và Maven 3.9.11. Hai web dùng npm workspaces, Node 20.18.1, Next.js 15.5.31 và React 19.2.9. Web cán bộ dùng Form.io JS 5.7.3 cho Builder và xem trước.

Các lệnh dưới đây dành cho lần chạy đầu tiên. Docker Desktop cần được mở trước. Kiểm tra các cổng trong `.env.example` và đổi trong `.env` nếu trùng. Dùng PowerShell 7 và Microsoft Edge để chạy bộ test trên Windows.

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
npm.cmd ci
node infra/demo.mjs init
mvn.cmd -B -ntp verify
docker compose up -d --build
docker compose ps -a
node infra/demo.mjs seed
docker compose run --rm s3cli s3 ls
```

Nếu lệnh liệt kê bucket báo chưa kết nối được, chờ SeaweedFS khởi động rồi chạy lại. Khi liệt kê thành công nhưng chưa có bucket dkdn-local, chạy `docker compose run --rm s3cli s3 mb s3://dkdn-local` một lần. Kiểm tra `docker compose ps -a` để thấy migrate đã thoát với code 0. Hai API chỉ khởi động sau khi Flyway thành công. Chỉ thêm migration mới trong db/migration.

|Phân hệ|Web|Health API|
|---|---|---|
|Người dân|[3100](http://127.0.0.1:3100)|[18180](http://127.0.0.1:18180/actuator/health)|
|Cán bộ|[3101](http://127.0.0.1:3101)|[18181](http://127.0.0.1:18181/actuator/health)|

PostgreSQL dùng 127.0.0.1:25432, database dkdn. S3 dùng http://127.0.0.1:18333. Lệnh init sinh mật khẩu DB, S3 secret và hai khóa JWT nếu chưa có biến tương ứng. Không khai báo biến rỗng. Nếu đã chạy Phase 2, giữ nguyên .env vì thay mật khẩu trong file không tự đổi mật khẩu trên volume DB.

## Tài khoản demo

Đăng nhập ở /login. Người dân dùng dan01 hoặc dan02. Cán bộ dùng canbo01 (có FORM_MANAGER) hoặc canbo02. Xem mật khẩu riêng trên máy bằng `Get-Content .local/demo.json`. Seed không ghi đè tài khoản đã có. Giữ file này cùng môi trường DB local. Không gửi nội dung file hoặc .env lên Git.

Token nằm trong bộ nhớ trang trong 15 phút. Khi tải lại trang, đăng xuất hoặc hết phiên, người dùng đăng nhập lại. Đăng xuất xóa token phía trình duyệt. Token đã sao chép vẫn có thể dùng tới khi hết hạn nếu tài khoản còn quyền.

Đăng nhập bằng canbo01, vào **Quản lý biểu mẫu**, chọn thủ tục rồi tạo nháp. Kéo trường từ bên trái, rê chuột lên trường và chọn sửa để đặt mã, nhãn và giới hạn. Xem trước chỉ chạy trên web cán bộ. Mỗi lần lưu thay toàn bộ cấu hình và giấy tờ của bản nháp. Lưu nháp rồi chọn Phát hành biểu mẫu và kiểm tra phiên bản sắp ngừng áp dụng. Muốn sửa bản đã phát hành, chọn Sao chép thành bản nháp.

## Build và test

```powershell
npm.cmd run lint
npm.cmd run typecheck
npm.cmd run build
Get-Content -Raw tests/schema.sql | docker compose exec -T postgres psql -X -U dkdn
./tests/health.ps1
node tests/auth.mjs
node tests/browser.mjs
node tests/forms.mjs
node tests/forms-browser.mjs
./tests/storage.ps1
```

Maven verify kiểm tra health, bảo vệ endpoint và JWT. Script health gọi API và kiểm tra hai trang login. Chỉ chạy test trên môi trường demo. auth.mjs tạm khóa dan02 rồi mở lại trong finally. browser.mjs dùng Edge headless và ghi đè ảnh cùng tên trong [evidence ngày 17/12](docs/evidence/2026-12-17/README.md). Kiểm tra thay đổi trước khi đưa ảnh lên Git.

`node tests/publish.mjs` cần JAR Officer API đã build. Script tạo stack Compose riêng, test phát hành đồng thời và rollback rồi dọn stack test. `node tests/forms-browser.mjs --publish` chỉ chạy khi P04 chưa có bản đang áp dụng, để lại hai phiên bản giả trên DB local và lưu ảnh vào `docs/evidence/2026-12-18/phase-4-2`.

Hai script forms khi chạy mặc định tạo bản nháp thử nghiệm P02 và P01 trong DB local. Ảnh của forms-browser.mjs nằm trong docs/evidence/2026-12-18. Script storage chạy lại Flyway, so sánh dữ liệu mẫu, upload file giả và **restart PostgreSQL cùng SeaweedFS của dkdn-local**. File test nằm trong prefix smoke/. Không lưu nội dung .env, .local, JWT hoặc kết quả `docker compose config` vào evidence. Dùng `docker compose config --quiet` để kiểm tra cấu hình.

Chạy `docker compose stop` để dừng, `docker compose start` để chạy lại. Hai volume pgdata và objects giữ dữ liệu. Trước khi build lại JAR trên Windows, dừng hai API để tránh khóa file. Sau khi build, dùng `docker compose up -d --force-recreate citizen-api officer-api` để mount JAR mới.

## Tài liệu

1. [Nghiệp vụ và căn cứ của 5 thủ tục](docs/business/BUSINESS_REQUIREMENTS.md)
2. [Kiến trúc và bảo mật](docs/architecture/ARCHITECTURE.md)
3. [ERD và ràng buộc](docs/database/DATABASE_DESIGN.md)
4. [Luồng xử lý và phục hồi](docs/architecture/DATA_FLOW.md)
5. [Hợp đồng API](docs/api/API_DESIGN.md)
6. [Kiểm thử và nghiệm thu](docs/TEST_PLAN.md)
7. [Kế hoạch 7 ngày làm việc](docs/IMPLEMENTATION_PLAN.md)
