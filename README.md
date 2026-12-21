# Đăng ký doanh nghiệp

MVP chạy local cho 5 thủ tục. Người dân lập và nộp hồ sơ. Cán bộ tiếp nhận, yêu cầu bổ sung và trả kết quả trên phân hệ riêng.

Phase 4.2 hỗ trợ tạo nháp, sao chép và phát hành biểu mẫu thử nghiệm ở phân hệ cán bộ. Chưa triển khai nộp hồ sơ hay xét duyệt.

## Chạy local

Dùng PowerShell tại thư mục gốc, Docker Desktop chạy Linux containers, Compose v2.38.1, JDK 21 và Maven 3.9.11. Hai web dùng npm workspaces, Node 20.18.1, Next.js 15.5.31 và React 19.2.9. Web cán bộ dùng Form.io JS 5.7.3 cho Builder và xem trước.

Các lệnh dưới đây dành cho lần chạy đầu tiên. Docker Desktop cần được mở trước. Kiểm tra các cổng trong `.env.example` và đổi trong `.env` nếu trùng. Dùng PowerShell 7 và Google Chrome để chạy browser test trên Windows.

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
npm.cmd ci
npm.cmd run lint
npm.cmd run typecheck
npm.cmd run build
node infra/demo.mjs init
mvn.cmd -B -ntp verify
docker compose -p $env:COMPOSE_PROJECT_NAME up -d --build
docker compose -p $env:COMPOSE_PROJECT_NAME ps -a
node infra/demo.mjs seed
docker compose -p $env:COMPOSE_PROJECT_NAME run --rm s3cli s3 ls
```

Nếu lệnh liệt kê bucket báo chưa kết nối được, chờ SeaweedFS khởi động rồi chạy lại. Khi chưa có bucket `dkdn-local`, chạy `docker compose -p $env:COMPOSE_PROJECT_NAME run --rm s3cli s3 mb s3://dkdn-local` một lần. Kiểm tra `docker compose -p $env:COMPOSE_PROJECT_NAME ps -a` để thấy migrate đã thoát với code 0. Hai API chỉ khởi động sau khi Flyway thành công. Chỉ thêm migration mới trong db/migration.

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
Get-Content -Raw tests/schema.sql | docker compose -p $env:COMPOSE_PROJECT_NAME exec -T postgres psql -X -U dkdn -v ON_ERROR_STOP=1
./tests/health.ps1 $env:COMPOSE_PROJECT_NAME
node tests/auth.mjs $env:COMPOSE_PROJECT_NAME
node tests/browser.mjs
./tests/storage.ps1 $env:COMPOSE_PROJECT_NAME
./tests/npm-workspaces.ps1
node tests/forms.mjs
node tests/forms-browser.mjs
```

Maven verify kiểm tra health, bảo vệ endpoint và JWT. `auth.mjs` tạm khóa dan02 rồi luôn mở lại trong `finally`. Các script Docker nhận project name tường minh; chỉ chạy trên project demo đã chỉ định. Browser test dùng Chrome và lưu ảnh trong `.local/evidence/pr17/`.

Script storage chạy lại Flyway, so sánh dữ liệu mẫu, upload file giả và restart PostgreSQL cùng SeaweedFS trong project được truyền vào. File test nằm trong prefix `smoke/`. Không lưu nội dung `.env`, mật khẩu, JWT hoặc kết quả đầy đủ của `docker compose config` vào evidence.

`node tests/publish.mjs` cần JAR Officer API đã build. Script tạo stack Compose riêng để test phát hành đồng thời và rollback. Hai script forms tạo bản nháp thử nghiệm trong database local; `forms-browser.mjs --publish` chỉ chạy khi P04 chưa có bản đang áp dụng và sẽ để lại hai phiên bản giả. Kiểm tra project và dữ liệu trước khi chạy.

Chạy `docker compose -p $env:COMPOSE_PROJECT_NAME stop` để dừng, `docker compose -p $env:COMPOSE_PROJECT_NAME start` để chạy lại. Hai volume pgdata và objects giữ dữ liệu. Sau khi build lại JAR, chạy `docker compose -p $env:COMPOSE_PROJECT_NAME up -d --force-recreate citizen-api officer-api` để mount JAR mới.

## Tài liệu

1. [Nghiệp vụ và căn cứ của 5 thủ tục](docs/business/BUSINESS_REQUIREMENTS.md)
2. [Kiến trúc và bảo mật](docs/architecture/ARCHITECTURE.md)
3. [ERD và ràng buộc](docs/database/DATABASE_DESIGN.md)
4. [Luồng xử lý và phục hồi](docs/architecture/DATA_FLOW.md)
5. [Hợp đồng API](docs/api/API_DESIGN.md)
6. [Kiểm thử và nghiệm thu](docs/TEST_PLAN.md)
7. [Kế hoạch 7 ngày làm việc](docs/IMPLEMENTATION_PLAN.md)
