# PostgreSQL và ERD

Mỗi hồ sơ có một dòng trong `applications`. Người dân có thể lưu nháp nhiều lần nhưng mỗi lần bấm Nộp thành công mới tạo một dòng trong `application_submissions`. Nhờ vậy cán bộ xem lại được đúng dữ liệu đã nhận ở từng vòng.

Ví dụ P04 có hai lần nộp. Lần thứ hai người dân thay quyết định đổi tên và giữ nguyên một file khác. Hai lần nộp có hai bộ `attachments`. File giữ nguyên cùng trỏ đến một dòng `stored_files`, còn quyết định mới có object key riêng.

`draft_attachments` giữ liên kết file của bản nháp hiện hành. Khi người dân bỏ file khỏi nháp, Backend chỉ gỡ liên kết ở bảng này; liên kết trong lần nộp trước vẫn còn. Vì mỗi hồ sơ chỉ có một nháp hiện hành, `draft_data` nằm ngay trên `applications`.

Rà soát nghiệp vụ 31/12/2026: ERD dưới đây là schema **đang có**, chưa đáp ứng đủ thẩm quyền địa bàn và thời hạn giải quyết. Khoảng trống nghiệp vụ được mô tả ở [đặc tả chức năng](../business/FUNCTIONAL_SPECIFICATION.md).

```mermaid
erDiagram
  users ||--o{ user_roles : has
  roles ||--o{ user_roles : grants
  users ||--o{ applications : owns
  users o|--o{ applications : handles
  users ||--o{ form_schemas : creates
  procedures ||--o{ form_schemas : versions
  form_schemas ||--o{ procedure_documents : configures
  document_types ||--o{ procedure_documents : identifies
  form_schemas ||--o{ applications : pins
  applications ||--o{ stored_files : scopes
  applications ||--o{ draft_attachments : edits
  stored_files ||--o{ draft_attachments : selects
  procedure_documents ||--o{ draft_attachments : classifies
  applications ||--o{ application_submissions : records
  application_submissions ||--o{ attachments : freezes
  stored_files ||--o{ attachments : reuses
  procedure_documents ||--o{ attachments : classifies
  applications ||--|{ application_status_history : tracks
  application_submissions o|--o{ application_status_history : concerns
  users ||--o{ application_status_history : acts
  applications ||--o| application_results : concludes
  application_submissions ||--o| application_results : decides
```

## Cách đọc schema

Mặc định id UUID PK trừ khi ghi PK riêng, cột NOT NULL trừ dấu ?, chuỗi text, hậu tố _at timestamptz, _no int dương, version bigint không âm tăng khi sửa. FK ghi bằng → tới id trừ khóa ghép bên dưới. U là UNIQUE, C là CHECK. FK ON DELETE RESTRICT. Dùng thời gian DB. Cột mã và tên không rỗng sau trim.

### Tài khoản và phân quyền

`users` lưu tài khoản, `roles` lưu các quyền và `user_roles` gán quyền cho từng tài khoản. Ví dụ, cán bộ cấu hình mẫu cần cả OFFICER và FORM_MANAGER.

Ba bảng này chưa lưu tỉnh, cơ quan hoặc đơn vị công tác của cán bộ. `applications` cũng chưa có tỉnh trụ sở/cơ quan tiếp nhận được chuẩn hóa để kiểm quyền. Truy vấn hàng chờ hiện lọc theo trạng thái, còn hồ sơ đã giao lọc theo `officer_id`; mọi cán bộ có role OFFICER có thể thấy và tự nhận hồ sơ SUBMITTED chưa giao. BA/PM cần chốt nguồn địa bàn cho P01–P05, quan hệ cán bộ–đơn vị và quyền khi doanh nghiệp chuyển trụ sở sang tỉnh khác trước khi thiết kế migration.

|Bảng|Cột ngoài id|Ràng buộc|
|---|---|---|
|users|login, password_hash, full_name, email?, phone?, active boolean, created_at, updated_at|U(lower(login)) bằng unique index, updated_at >= created_at|
|roles|code|U(code), C thuộc CITIZEN, OFFICER, FORM_MANAGER|
|user_roles|user_id → users, role_id → roles|PK(user_id,role_id)|

### Thủ tục và phiên bản biểu mẫu

`procedures` xác định thủ tục. Mỗi lần thay mẫu, team tạo một phiên bản trong `form_schemas`. Danh mục `document_types` dùng chung (DEMO_A/B ở V5, mã giấy tờ dùng chung ở V7), còn `procedure_documents` lưu tên hiển thị, chế độ bắt buộc, điều kiện, số file, dung lượng, định dạng và căn cứ theo từng phiên bản. V7 không gán quy tắc bắt buộc vào danh mục. P04 và P05 cùng dùng Mẫu 12 nhưng mỗi thủ tục có cấu hình riêng để phân biệt quyết định đổi tên với quyết định đổi trụ sở.

|Bảng|Cột ngoài id|Ràng buộc|
|---|---|---|
|procedures|code, name, active boolean|U(code), chỉ seed P01–P05|
|form_schemas|procedure_id → procedures, revision_no, state, schema_json jsonb, source_ref, created_by → users, created_at, published_by? → users, published_at?, retired_at?, version|U(procedure_id,revision_no), C JSON object, C trạng thái và mốc bên dưới|
|document_types|code, name|U(code), mã cố định|
|procedure_documents|schema_id → form_schemas, type_id → document_types, label, mode, condition_json? jsonb, min_files int, max_files int, max_file_size bigint, allowed_formats text[], source_ref|U(schema_id,type_id), U(id,schema_id), C mode REQUIRED/OPTIONAL/CONDITIONAL, chỉ CONDITIONAL có điều kiện dạng object|

### Hồ sơ, file và kết quả

Từ `applications.schema_id` có thể tra ngược ra thủ tục. Mỗi lần nộp giữ một bản JSONB và danh sách file riêng. `application_status_history` ghi ai đã làm gì, vào lúc nào, với lần nộp nào. `application_results` chỉ lưu quyết định cuối. Ví dụ, yêu cầu bổ sung có trong lịch sử nhưng chưa tạo kết quả. MVP dùng lịch sử này để audit việc chuyển trạng thái.

|Bảng|Cột ngoài id|Ràng buộc|
|---|---|---|
|applications|code, owner_id → users, officer_id? → users, schema_id → form_schemas, status, enterprise_name?, draft_data? jsonb, version, created_at, updated_at|U(code), U(id,schema_id), C trạng thái bên dưới, updated_at >= created_at|
|application_submissions|app_id → applications, round_no, data jsonb, submitted_by → users, submitted_at|U(app_id,round_no), U(id,app_id), C JSON object|
|stored_files|app_id → applications, object_key, original_name, media_type, size_bytes bigint, sha256, state, created_at, attempts int, next_attempt_at?, lease_until?, purge_at?, deleted_at?, version|U(object_key), U(id,app_id), C size_bytes > 0, sha256 đúng 64 ký tự hex, attempts >= 0, state PENDING/READY/FAILED, deleted_at chỉ khi có purge_at và state FAILED|
|draft_attachments|app_id, schema_id, document_id, file_id|PK(app_id,document_id,file_id), FK ghép|
|attachments|submission_id, app_id, schema_id, document_id, file_id|PK(submission_id,document_id,file_id), FK ghép|
|application_status_history|app_id → applications, submission_id?, actor_id → users, action, from_status?, to_status, reason?, occurred_at, app_version bigint|U(app_id,app_version), CHECK app_version >= 0, quy tắc dưới|
|application_results|app_id → applications, submission_id, decision, message, decided_by → users, decided_at|U(app_id), U(submission_id), C APPROVED/REJECTED, message không trắng|

## Đồng bộ tên doanh nghiệp và giới hạn file

Schema chưa lưu `received_at` pháp lý, mốc bắt đầu/đến hạn xử lý, lịch làm việc hoặc hạn bổ sung. `created_at`, `updated_at`, `submitted_at` và `application_status_history.occurred_at` ghi dấu thao tác; không đủ để tính SLA theo ngày làm việc và trường hợp nhận hồ sơ ngoài giờ. Chưa có trạng thái hoặc dữ liệu hủy hồ sơ vì quá hạn bổ sung. Không thêm cột/trạng thái cho đến khi chốt quy tắc ở [BUSINESS_REQUIREMENTS.md](../business/BUSINESS_REQUIREMENTS.md#đối-chiếu-nghiệp-vụ-ngày-31122026).

Backend lấy `applications.enterprise_name` từ key gốc `enterpriseName` hoặc `tenDoanhNghiep` nếu key đó có trong schema. P01 hiện dùng `tenDoanhNghiep`; P02/P03 lấy tên đăng ký, P04 lấy tên đề nghị, P05 lấy tên hiện tại qua `enterpriseName`. Đây là mapping nội bộ của cấu hình demo, chưa chốt trường pháp lý. Backend trim khoảng trắng hai đầu, chuỗi rỗng thành NULL, không lấy tên từ tham số tìm kiếm. Lưu nháp DRAFT và nộp hồ sơ đều cập nhật `enterprise_name` trong cùng Transaction với dữ liệu nguồn. Khi bổ sung, giữ tên của lần nộp gần nhất tới lúc RESUBMIT để cán bộ không thấy thay đổi chưa nộp. Tìm theo tiền tố không phân biệt hoa thường bằng index lower(enterprise_name) text_pattern_ops sau khi giới hạn quyền.

Mỗi loại giấy tờ có 0 ≤ min_files ≤ max_files, max_files và max_file_size (byte mỗi file) phải dương. REQUIRED và CONDITIONAL cần tối thiểu một file khi áp dụng, OPTIONAL có min_files = 0. allowed_formats là danh sách MIME không rỗng. Backend kiểm tra nội dung thực và số file khi gắn, kiểm tra mức tối thiểu khi nộp. Giá trị từng mẫu cần được duyệt.

## Ràng buộc khi ghi dữ liệu

Nếu chỉ kiểm tra file_id tồn tại, một request có thể gắn nhầm file của hồ sơ B vào hồ sơ A. FK ghép buộc cả file và hồ sơ phải khớp.

Hai bảng draft_attachments và attachments có chung ba FK ghép.

- (app_id,schema_id) → applications(id,schema_id) để lấy đúng phiên bản mẫu của hồ sơ.
- (document_id,schema_id) → procedure_documents(id,schema_id) để chọn đúng loại giấy tờ của phiên bản đó.
- (file_id,app_id) → stored_files(id,app_id) để file thuộc đúng hồ sơ.

Ngoài ra, attachments, application_status_history và application_results dùng (submission_id,app_id) → application_submissions(id,app_id). Các cột lặp chỉ để FK ngăn nối chéo. Tên giấy tờ hiển thị lấy từ label bất biến.
CHECK của form_schemas yêu cầu published_by, published_at và retired_at đều NULL khi ở DRAFT. Khi PUBLISHED, phải có người và thời điểm phát hành, còn retired_at vẫn NULL. Khi RETIRED, cả ba cột phải có giá trị và retired_at >= published_at.

Unique index (procedure_id) WHERE state='PUBLISHED'. Trigger khóa hàng schema cha khi sửa giấy tờ, chỉ cho sửa DRAFT. Trigger schema chỉ cho DRAFT → PUBLISHED → RETIRED, cấm thay nội dung và xóa sau phát hành. Khi phát hành khóa procedure rồi schema theo thứ tự id, retire bản trước rồi publish trong cùng giao dịch.
CHECK của applications giới hạn status trong tám giá trị ở [sơ đồ](../architecture/DATA_FLOW.md). officer_id NULL đúng khi DRAFT hoặc SUBMITTED. draft_data là object khác NULL đúng khi DRAFT hoặc SUPPLEMENT_REQUIRED, còn lại SQL NULL.

CHECK của application_status_history kiểm tra bộ (action,from_status,to_status) theo bảng chuyển, dùng IS NULL tường minh cho CREATE, chỉ CREATE thiếu submission_id. SUPPLEMENT và REJECT cần reason khác NULL và không trắng. Tránh để biểu thức CHECK trả UNKNOWN khi thiếu dữ liệu.
Trigger cấm đổi owner, schema và cán bộ đã gán. DB role runtime không UPDATE/DELETE submissions, attachments, history, results. Chỉ thêm attachments trong giao dịch tạo lần nộp, kiểm trạng thái nháp tại insert trước khi đổi status. Chặn sửa key, checksum, phạm vi file.

Khi kiểm tra liên bảng, service chung khóa hồ sơ trước, sau đó khóa các file theo id tăng dần. Xác nhận đúng chủ, quyền, vòng mới nhất, đúng schema, READY chưa purge, chưa có kết quả. CHECK đơn bảng không thể bảo đảm các điều này.
Trạng thái cuối phải có đúng một result khớp quyết định và lần nộp cuối. Service ghi cùng transaction với history. Đối soát test bằng LEFT JOIN kết quả theo app và so với trạng thái cuối, kiểm max(round_no) và history mới nhất. Không tạo result khi yêu cầu bổ sung.

## Index ngoài PK và UNIQUE

|Index B-tree|Truy vấn|
|---|---|
|applications(owner_id,updated_at DESC,id DESC)|Trang cá nhân|
|applications(status,updated_at,id), applications(officer_id,status,updated_at,id)|Hàng chờ và việc được giao|
|applications(schema_id,status), procedure_documents(type_id), user_roles(role_id)|Lọc theo phiên bản, tra cứu tham chiếu ngược|
|stored_files(app_id,state), stored_files(next_attempt_at,id) WHERE deleted_at IS NULL AND next_attempt_at IS NOT NULL|Chọn tệp và quét job đến hạn|
|attachments(file_id), draft_attachments(file_id)|Kiểm tra tham chiếu trước dọn|
|application_status_history(submission_id)|Các hành động theo lần nộp|

U(app_id,round_no) hỗ trợ lấy lần cuối, U(app_id,app_version) hỗ trợ timeline có khoảng trống do lưu nháp. Không lập GIN toàn bộ JSONB khi chưa có truy vấn theo trường. Kiểm tra EXPLAIN với dữ liệu giả trước khi bổ sung index.
