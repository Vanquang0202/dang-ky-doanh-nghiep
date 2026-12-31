# Từ lúc tạo nháp đến khi trả kết quả

Một hồ sơ có thể qua nhiều lần bổ sung. Sau khi người dân nộp lại, cán bộ đang xử lý mở vòng mới để xét tiếp. Hồ sơ không quay lại hàng đợi tiếp nhận.

```mermaid
stateDiagram-v2
  [*] --> DRAFT : CREATE
  DRAFT --> SUBMITTED : SUBMIT
  SUBMITTED --> RECEIVED : RECEIVE
  RECEIVED --> UNDER_REVIEW : REVIEW
  UNDER_REVIEW --> APPROVED : APPROVE
  UNDER_REVIEW --> REJECTED : REJECT
  UNDER_REVIEW --> SUPPLEMENT_REQUIRED : SUPPLEMENT
  SUPPLEMENT_REQUIRED --> RESUBMITTED : RESUBMIT
  RESUBMITTED --> UNDER_REVIEW : REVIEW
  APPROVED --> [*]
  REJECTED --> [*]
```

State machine trong Java chỉ cho phép các chuyển trạng thái trên sơ đồ. Mỗi lần chuyển thành công, Backend ghi một dòng lịch sử. Lưu nháp chỉ tăng version. Client gọi API theo hành động và không được tự gán status. Đây là workflow **đang triển khai trong bản local**, chưa bao gồm phân công cán bộ theo đơn vị, hạn xử lý, hủy hồ sơ hết hạn bổ sung hoặc trả kết quả có giá trị pháp lý.

|Hành động|Điều kiện và hiệu ứng trong một giao dịch|
|---|---|
|CREATE|Người dân chọn mẫu đang PUBLISHED của thủ tục active. Khóa procedure cùng quy ước với publish, kiểm lại phiên bản. Sinh mã, nháp rỗng, history version 0.|
|SUBMIT / RESUBMIT|Đúng chủ, đúng trạng thái, kiểm đầy đủ theo schema ghim. Đóng băng dữ liệu và liên kết, dọn phần nháp. Nộp lại giữ cán bộ cũ.|
|RECEIVE|Cán bộ nhận hồ sơ SUBMITTED chưa phân công. Gán chính actor và đổi trạng thái nguyên tử. Hiện chưa kiểm tỉnh/đơn vị của cán bộ.|
|REVIEW|Chỉ cán bộ đã nhận, từ RECEIVED hoặc RESUBMITTED, đọc vòng mới nhất.|
|SUPPLEMENT|Cùng cán bộ, lý do không trắng. Sao chép JSON và liên kết vòng cuối về nháp. Không nhân bản object.|
|APPROVE / REJECT|Cùng cán bộ, có thông báo kết quả, từ chối phải có lý do. Ghi kết quả gắn vòng cuối và kết thúc.|

```mermaid
sequenceDiagram
  actor C as Người dân
  participant A as Citizen API
  participant D as PostgreSQL
  participant B as Officer API
  C->>A: Nộp với If-Match
  A->>D: Khóa app, so version, khóa file đã chọn
  A->>A: Kiểm schema, dữ liệu, quyền và READY
  A->>D: Insert vòng n và attachments, xóa liên kết nháp
  A->>D: Xóa draft_data, đổi status, tăng version, ghi history và commit
  A-->>C: Mã hồ sơ và vòng n
  B->>D: Nhận rồi bắt đầu xét bằng hai giao dịch
  B->>D: Yêu cầu bổ sung, sao chép vòng n, ghi history và commit
  C->>A: Lưu sửa đổi và nộp lại
  A->>D: Cùng quy trình, tạo vòng n+1
  B->>D: Xét lại rồi quyết định, ghi result cùng status và history
```

Ví dụ, hai cán bộ cùng mở hồ sơ ở version 7. Khi người thứ nhất nhận, Backend khóa dòng applications trong Transaction, kiểm tra version và cập nhật với điều kiện version vẫn bằng 7. Sau commit, version là 8. Request còn lại dùng version 7 nên không thể nhận hồ sơ nữa. Từ đây, officer_id xác định ai được xử lý tiếp (Business Lock). DB không phải giữ khóa suốt thời gian cán bộ đọc hồ sơ.

Backend tính max(round_no)+1 sau khi khóa app. Nếu insert history hoặc result lỗi, rollback toàn bộ hành động. Khi mất phản hồi sau commit, GET lại trước khi thử tiếp. Chưa hỗ trợ chuyển giao khi cán bộ nghỉ, cần PM chốt.

Quy định đối chiếu ngày 31/12/2026: [Điều 40–41 Nghị định 168/2025](https://xaydungchinhsach.chinhphu.vn/toan-van-nghi-dinh-168-2025-nd-cp-ve-dang-ky-doanh-nghiep-119250702175708554.htm) xác định P04 theo trụ sở hiện tại, P05 theo trụ sở mới; hướng dẫn Cổng nêu thời hạn xử lý và hạn bổ sung. Flow trên chưa có bước xác định cơ quan nhận theo địa bàn, xác lập mốc SLA, tính ngày làm việc, cảnh báo/hủy khi quá hạn 60 ngày. Không được suy ra các mốc này từ `updated_at`. Xem [đặc tả chức năng](../business/FUNCTIONAL_SPECIFICATION.md) trước khi bổ sung trạng thái hoặc job.

Hai Backend cùng khóa theo thứ tự procedure → schema theo id → application → stored_files theo id, chỉ lấy các khóa cần thiết. Luồng sửa nháp và xét duyệt bắt đầu từ application vì mẫu đã phát hành bất biến. Đọc lại version, quyền, trạng thái sau khi khóa. Mỗi hành động dùng một Transaction READ COMMITTED gồm cả history và result nếu có. Không giữ khóa khi gọi S3. Worker chỉ khóa file khi claim, phải commit trước khi cần khóa hồ sơ. Job đối soát PENDING và dọn object của **upload lỗi** đã có; chính sách xóa vật lý file nghiệp vụ và chuyển giao cán bộ chưa chốt.

## Upload và khôi phục

SeaweedFS có thể đã lưu file nhưng Backend bị dừng trước khi ghi READY. Vì vậy Backend phải commit metadata PENDING trước khi PUT. Khi chạy lại, job có sẵn object key, kích thước và checksum để kiểm tra file.

```mermaid
sequenceDiagram
  participant A as Citizen API
  participant D as PostgreSQL
  participant S as SeaweedFS
  participant J as Job
  A->>D: TX1 kiểm quyền và nháp, insert PENDING có lease, COMMIT
  A->>S: PUT key ngẫu nhiên duy nhất ngoài TX
  alt Thành công và đúng byte, SHA256
    A->>D: TX2 chuyển sang READY nếu version còn khớp
  else Timeout hoặc tiến trình dừng
    J->>D: Claim bản ghi đến hạn khi hết lease, commit
    J->>S: HEAD và GET kiểm checksum khi cần
    J->>D: Kiểm version rồi cập nhật trạng thái hoặc hẹn kiểm tra lại
  end
```

1. Stream vào tệp tạm giới hạn dung lượng để kiểm nội dung và tính SHA-256 trước TX1, xóa tạm khi xong hoặc dọn sau crash. TX1 phải commit thật qua transaction riêng, không bọc toàn bộ request trong transaction. Không PUT khi TX1 lỗi. Không dùng tên người dùng làm key hoặc dùng lại key khi thay nội dung.
2. READY chưa tự gắn nháp. PUT nháp thay toàn bộ lựa chọn sau khi kiểm trạng thái và version app. Chỉ những tệp được chọn mới tham gia validation nộp. Tệp hoàn thành muộn không thay đổi lần đã nộp. Tái sử dụng fileId cùng app, không khử trùng lặp giữa các hồ sơ.
3. Job dùng FOR UPDATE SKIP LOCKED để bỏ qua các dòng mà worker khác đang xử lý. Khi nhận một lô file, job tăng version, đặt lease và next_attempt_at. Mọi cập nhật sau I/O so lại version, lease và trạng thái. Lease là khoảng thời gian một worker được giữ việc. Đặt timeout PUT ngắn hơn lease để job không kiểm tra file khi request vẫn đang upload. Không coi ETag là SHA-256. Nếu chưa rõ kết quả PUT, kiểm object với kích thước và hash.

   Đề xuất thử đối soát sau 1, 5, 15 phút. Thiếu object liên tiếp hoặc sai nội dung → FAILED, cần upload mới vì không giữ byte nguồn. Nếu S3 lỗi dịch vụ, tiếp tục backoff có cảnh báo. Không tự PUT lại khi thiếu nguồn.
4. DELETE file nghiệp vụ trong MVP chỉ đánh dấu logic: khóa app rồi file, kiểm DRAFT chưa từng nộp và không có tham chiếu, chuyển READY → FAILED, đặt purge_at, để deleted_at và next_attempt_at NULL. Không gọi S3; bản ghi này không vào hàng đợi xóa object. Giữ nguyên file đã gắn hoặc thuộc hồ sơ từng nộp.

   Riêng bù lỗi upload sau khi S3 đã ghi nhưng DB không xác nhận READY: metadata được đánh dấu FAILED với purge_at và next_attempt_at để job retry DELETE object. DELETE S3 ở ngoài transaction, 404 xem như đã xóa, rồi ghi deleted_at. Version và lease ngăn worker khác xử lý cùng file. Nếu chưa rõ kết quả commit, giữ PENDING để đối soát; không xóa file đã được tham chiếu.
5. Nếu object READY đã nộp bị mất, báo lỗi tải và cảnh báo phục hồi từ bản sao lưu, không tự thay bằng tệp mới hoặc sửa snapshot. Chưa có quy trình backup thực thi trong Phase 1.
