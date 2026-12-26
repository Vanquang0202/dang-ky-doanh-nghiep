# Đăng ký doanh nghiệp

MVP chạy local cho 5 thủ tục P01–P05. Người dân xem biểu mẫu Form.io, tạo nháp, đính kèm file, nộp hoặc nộp lại hồ sơ và xem kết quả. Cán bộ quản lý phiên bản biểu mẫu, tiếp nhận, xét duyệt, yêu cầu bổ sung, phê duyệt hoặc từ chối. Biểu mẫu và kết quả trong môi trường này phục vụ demo, không có giá trị pháp lý.

Monorepo gồm `apps/citizen-web`, `apps/officer-web` (Next.js), `services/citizen-api`, `services/officer-api` (Java 21, Spring Boot), `libs/domain`, `libs/security`, `libs/portal`, `db/migration`, `infra` và `tests`. Hai API dùng chung PostgreSQL; nội dung file nằm trên SeaweedFS S3. Chỉ service Flyway trong Compose chạy migration. FE gọi API qua proxy cùng origin, không gọi chéo hai Backend.

## Chạy local

Cần Docker Desktop (Linux containers), Node.js 20, npm, JDK 21, Maven 3.9 và PowerShell. Mặc định các cổng là 3100/3101 (web), 18180/18181 (API), 25432 (PostgreSQL), 18333 (S3); có thể đổi trong `.env` trước lần chạy đầu.

```powershell
if (!(Test-Path .env)) { Copy-Item .env.example .env }
npm ci
node infra/demo.mjs init
mvn -B -ntp -pl services/citizen-api,services/officer-api -am package
docker compose up -d --build
docker compose ps -a
node infra/demo.mjs seed
docker compose run --rm s3cli s3 ls
```

`init` thay giá trị mẫu bằng secret local trong `.env`. `seed` tạo bốn tài khoản demo và không ghi đè tài khoản đã có. Flyway chạy khi Compose khởi động; `migrate` phải thoát với code 0. Nếu bucket `dkdn-local` chưa có, tạo một lần bằng `docker compose run --rm s3cli s3 mb s3://dkdn-local`. SeaweedFS lấy credential từ `.env` qua Compose config; DB và object dùng volume riêng. Không đổi mật khẩu trong `.env` của một volume DB đã dùng rồi và kỳ vọng DB tự đổi theo.

Sau khi thêm migration mới, chạy `docker compose run --rm migrate`. Sau khi build lại JAR trong lúc API đang chạy, chạy `docker compose restart citizen-api officer-api` để JVM nạp JAR mới. Để cập nhật FE đã sửa, chạy `docker compose up -d --build --no-deps --force-recreate citizen-web officer-web`; cờ `--force-recreate` bảo đảm container dùng image vừa build.

| Phân hệ | Web | Health API |
|---|---|---|
| Người dân | http://localhost:3100 | http://localhost:18180/actuator/health |
| Cán bộ | http://localhost:3101 | http://localhost:18181/actuator/health |

Tài khoản người dân: `dan01`, `dan02`. Tài khoản cán bộ: `canbo01` (có `FORM_MANAGER`), `canbo02`. Mật khẩu được tạo trong `.local/demo.json`; không đưa file này, `.env`, token hoặc ảnh có credential lên Git. FE giữ token trong bộ nhớ, dùng `expiresIn` từ API và yêu cầu đăng nhập lại khi tải lại trang.

## Biểu mẫu demo trên môi trường mới

Flyway V5/V7 tạo danh mục loại giấy tờ, không tự publish biểu mẫu. Năm file trong `infra/forms/config/` là cấu hình demo theo `typeCode`, không chứa UUID của DB local. Script `infra/forms/apply.mjs` tra `typeCode` qua Officer API, tạo DRAFT, lưu schema cùng giấy tờ rồi publish. Chỉ chạy trên môi trường demo đã seed tài khoản có `FORM_MANAGER`.

```powershell
$env:FORM_MANAGER_LOGIN = 'canbo01'
$env:FORM_MANAGER_PASSWORD = (Get-Content .local/demo.json | ConvertFrom-Json).canbo01
$env:OFFICER_API_URL = 'http://127.0.0.1:18181'
node infra/forms/apply.mjs --check
node infra/forms/apply.mjs --publish
Remove-Item Env:FORM_MANAGER_PASSWORD,Env:FORM_MANAGER_LOGIN,Env:OFFICER_API_URL
```

`--check` chỉ đọc API. `--publish` bỏ qua bản PUBLISHED có nội dung trùng file cấu hình; nếu một thủ tục đang publish nội dung khác, script dừng trước khi tạo bản mới. Mỗi lần publish thành công sẽ xuất hiện cho người dân. Hồ sơ đã tạo vẫn dùng schema ID đã ghim. Cấu hình demo chưa đối chiếu từng ô của phụ lục chính thức; xem [nghiệp vụ và điểm cần xác minh](docs/business/BUSINESS_REQUIREMENTS.md).

## Build và autotest

```powershell
npm run lint
npm run typecheck
npm run build
mvn -B -ntp -pl libs/security,services/citizen-api,services/officer-api -am test
mvn -B -ntp -pl tests/backend-integration -am verify "-Dskip.unit.tests=true"
node tests/citizen-result-ui.mjs
node tests/officer-decision-ui.mjs
node tests/resubmit-ui.mjs
```

Java integration test dùng Testcontainers tạo PostgreSQL và SeaweedFS riêng; cần Docker Desktop nhưng không dùng DB local. Browser test dùng Google Chrome và một FE local đang chạy bản source mới nhất; một số script mock API, không chứng minh tích hợp BE. Các script Node API cũ trong `tests/` được giữ để đối chiếu coverage, không thay thế test Java. Trước khi chạy script có ghi dữ liệu hoặc khởi động Compose riêng, đọc phần đầu script để xác định project và fixture. Kết quả E2E P01–P05 gần nhất được ghi tại [kế hoạch kiểm thử](docs/TEST_PLAN.md).

## Tài liệu

- [Nghiệp vụ và căn cứ](docs/business/BUSINESS_REQUIREMENTS.md)
- [Kiến trúc và data flow](docs/architecture/ARCHITECTURE.md), [sơ đồ luồng](docs/architecture/DATA_FLOW.md)
- [Database](docs/database/DATABASE_DESIGN.md), [API](docs/api/API_DESIGN.md)
- [Test plan](docs/TEST_PLAN.md), [kế hoạch triển khai](docs/IMPLEMENTATION_PLAN.md)
