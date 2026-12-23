# API cho hai phân hệ

Ví dụ, người dân mở nháp P04, upload quyết định đổi tên rồi lưu nháp. Frontend gọi lần lượt GET /applications/{id}, POST /applications/{id}/files và PUT /applications/{id}/draft. Upload chỉ trả về fileId và trạng thái. Frontend cần đợi READY rồi gửi fileId trong danh sách files khi lưu. Nếu bỏ qua bước lưu, lần nộp tiếp theo vẫn dùng danh sách file cũ.

Hai Frontend đều dùng prefix /api/v1 và proxy tới Backend tương ứng. API dùng JSON UTF-8, id dạng UUID và thời gian UTC theo ISO 8601.

## Đăng nhập và quyền truy cập (Phase 3)

POST /auth/login nhận JSON gồm login và password. Khi thành công, API trả accessToken và expiresIn tính bằng giây (900). Không gửi mật khẩu quá 72 byte UTF-8. Sai thông tin, sai phân hệ hoặc tài khoản bị khóa đều trả 401. Mỗi API giới hạn theo tên đăng nhập trong bộ nhớ. Quá 10 lần liên tiếp khi chưa đăng nhập thành công thì trả 429. Chờ một phút kể từ lần thử cuối.

GET /me nhận Authorization Bearer, trả id, login, fullName, email, phone và roles của tài khoản hiện tại. Officer API có thêm GET /me/permissions/form-manager để kiểm tra quyền, trả 204 nếu có cả OFFICER và FORM_MANAGER. Thiếu quyền trả 403. Endpoint này chưa thao tác biểu mẫu.

Lỗi xác thực trả HTTP 401 với `{"code":"UNAUTHORIZED"}`. Người đã xác thực nhưng không đủ quyền nhận HTTP 403 với `{"code":"FORBIDDEN"}`. GET /actuator/health nằm ngoài prefix /api/v1 và cho phép truy cập công khai. Ngoài health và login, mọi endpoint đều cần Bearer của đúng phân hệ.

Officer API đã hỗ trợ danh mục, bản nháp và phát hành biểu mẫu. API hồ sơ vẫn là thiết kế.

Danh sách trả items và nextCursor, limit mặc định 20, tối đa 100. Cursor theo cặp updatedAt và id, cá nhân mới trước, hàng chờ cũ trước.

Chi tiết hồ sơ trả code, enterpriseName, status, version, schemaId, latestRound, allowedActions và ETag phiên bản dạng "7". Máy chủ luôn kiểm lại quyền.

## Citizen API

|Phương thức và đường dẫn|Dữ liệu và kết quả|
|---|---|
|GET /procedures, GET /procedures/{code}|Danh mục active, chi tiết trả căn cứ, schema PUBLISHED và documents. Chưa có mẫu thì không cho tạo.|
|POST /applications|{procedureCode,schemaId} → 201, Location và chi tiết nháp. Mẫu vừa đổi trả 409.|
|GET /applications?status=, GET /applications/{id}|Chỉ của mình. Chi tiết kèm schema đã ghim, `documents` của chính schema đó (kể cả khi đã RETIRED), dữ liệu nháp, file đã gắn và yêu cầu bổ sung hiện tại.|
|POST /applications/{id}/files|multipart gồm documentId và file (một tệp/request). MVP kiểm nội dung PDF, JPG, PNG và giới hạn dung lượng theo procedure_documents; MIME khác trả 415. Trả 201 {fileId,state,originalName,mediaType,sizeBytes,sha256} khi READY. Lỗi sau khi tạo metadata trả lỗi; bản ghi giữ PENDING nếu kết quả S3 chưa rõ, hoặc FAILED sau khi dọn object thành công. Không gắn draft_attachments, không tăng version app.|
|GET /applications/{id}/files, GET /applications/{id}/files/{fileId}|Danh sách trả {items:[{fileId,state,originalName,mediaType,sizeBytes,sha256,createdAt}]}; chi tiết trả một metadata cùng dạng. Chỉ chủ hồ sơ được xem; file đã xóa logic không còn trong danh sách và chi tiết trả 404. PENDING/FAILED chưa xóa logic vẫn xem được để đối chiếu upload mất phản hồi.|
|GET /applications/{id}/files/{fileId}/content|Stream READY được phép đọc trong app.|
|DELETE /applications/{id}/files/{fileId}|204 khi file READY chưa được tham chiếu, thuộc hồ sơ DRAFT chưa từng nộp; lặp lại DELETE trả 204. Chỉ đánh dấu FAILED và purge_at, giữ object S3 và deleted_at NULL. File đã gắn nháp hoặc từng nộp trả 409.|
|PUT /applications/{id}/draft|If-Match, thay toàn bộ data và files, trả version mới. Bỏ liên kết bằng cách bỏ phần tử trong files, không DELETE object.|
|POST /applications/{id}/submit hoặc /applications/{id}/resubmit|If-Match, body rỗng, nộp đúng bản đã lưu, trả status, version, round và submissionId.|

Body dưới đây lưu được một nháp trống. Khi nộp, Backend sẽ kiểm tra thêm các trường và giấy tờ bắt buộc theo phiên bản đã chọn.

```json
{"data":{},"files":[]}
```

Mỗi phần tử files chứa documentId của procedure_documents và fileId của stored_files. Không nhận objectKey, ownerId hoặc schema thay thế.

## Officer API

|Phương thức và đường dẫn|Phạm vi và hợp đồng|
|---|---|
|GET /applications?queue=waiting hoặc queue=mine|OFFICER, lọc thêm enterpriseName theo tiền tố, code, procedureCode, status. waiting chỉ metadata SUBMITTED. mine chỉ hồ sơ được giao.|
|GET /applications/{id}|Hàng chờ trả tóm tắt và ETag để nhận. Sau nhận chỉ người được giao đọc nội dung đã nộp. Không trả nháp đang bổ sung.|
|POST /applications/{id}/receive|Nhận cho chính mình, body rỗng.|
|POST /applications/{id}/review|Bắt đầu xét hoặc xét lại, body rỗng.|
|POST /applications/{id}/supplement|{reason} hiển thị cho người dân.|
|POST /applications/{id}/reject|{reason} ghi vào history và result.message.|
|POST /applications/{id}/approve|{message} cho kết quả mô phỏng.|
|GET /procedures|Danh mục thủ tục active dành cho cán bộ có FORM_MANAGER.|
|GET /procedures/{code}/schemas, GET /schemas/{id}|OFFICER có thêm FORM_MANAGER xem các phiên bản mới trước, cursor theo revisionNo. Mỗi trang trả thêm published (bản đang áp dụng hoặc null). Chi tiết trả ETag theo version.|
|POST /procedures/{code}/schemas|Tạo DRAFT mới, có thể truyền cloneFromId cùng thủ tục, sao chép cả cấu hình giấy tờ với id mới. Khóa procedure để cấp revision_no.|
|PUT /schemas/{id}|If-Match, {schemaJson,documents,sourceRef} thay trọn bản DRAFT. Mỗi cấu hình có typeId, label, mode, conditionJson, minFiles, maxFiles, maxFileSize, allowedFormats và sourceRef.|
|GET /document-types|Danh mục mã nội bộ phục vụ Builder.|
|POST /schemas/{id}/publish|FORM_MANAGER gửi If-Match của nháp và `{"expectedPublishedId":null}` khi phát hành lần đầu. Khi thay thế, truyền UUID bản đang áp dụng. Thiếu trường trả 400, bản hiện hành thay đổi trả 409 PUBLISHED_CHANGED. Thành công trả 200 kèm chi tiết và ETag mới.|

Ví dụ P01 có revisionNo 2, version 0. Khi sửa gửi `If-Match: "0"`, lưu thành công vẫn là phiên bản số 2 nhưng ETag thành `"1"`. Thiếu header trả 428, version cũ trả 412, mẫu không còn DRAFT trả 409. Lỗi JSON trả 400, cấu hình không hỗ trợ trả 422. Các lỗi này không thay đổi dữ liệu.

Điều kiện giấy tờ dùng `{"op":"EQ","key":"demoName","value":"A"}`, hỗ trợ NE và nhóm AND/OR có mảng rules. Chỉ tham chiếu trường đơn cấp gốc. Với REQUIRED và OPTIONAL để conditionJson là null.

## Tra cứu trên cả hai Backend

Các endpoint sau dùng GET với prefix /applications/{id}. Chỉ chủ hồ sơ và cán bộ được giao mới có quyền truy cập.

- `/history` trả lịch sử xử lý theo thời gian.
- `/submissions` liệt kê các lần nộp. `/submissions/{round}` trả dữ liệu, schema và attachments của lần được chọn.
- `/submissions/{round}/files/{fileId}/content` chỉ trả nội dung nếu file thuộc đúng lần nộp. Backend không trả URL bucket.
- `/result` trả quyết định cuối hoặc 404 nếu hồ sơ chưa có kết quả.

## Tranh chấp và lỗi

Ví dụ, sau khi lưu nháp, Frontend nhận ETag `"8"`. Request nộp phải gửi `If-Match: "8"`. Nếu dùng lại `"7"` từ trước khi lưu, Backend trả 412. Quy tắc này áp dụng cho mọi POST chuyển trạng thái hồ sơ. Khi thành công API trả 200 và ETag mới.

Xem [điều kiện từng cạnh](../architecture/DATA_FLOW.md). Thiếu điều kiện trả 428, version cũ trả 412, sai cạnh hoặc đã được nhận trả 409 khi còn quyền xem. Gửi lại cùng version không tạo vòng hay kết quả thứ hai. Sau timeout đọc lại lịch sử.

POST tạo nháp và upload chưa có khóa idempotency, không tự động retry, đối chiếu danh sách trước.

|HTTP|Cách FE xử lý|
|---|---|
|400, 413, 415|Sửa định dạng, kích thước hay loại tệp.|
|401, 403, 404|Đăng nhập lại, báo thiếu quyền chức năng, hoặc ẩn tài nguyên ngoài phạm vi.|
|409, 412, 428|Tải lại trạng thái và ETag. Giữ thay đổi trên màn hình để người dùng so sánh trước khi lưu lại.|
|422|Hiển thị lỗi theo path hoặc documentId, gồm file chưa READY.|
|500, 503|Hiển thị requestId, kiểm tra kết quả hành động trước khi thử lại. Không trả stack trace.|

```json
{"code":"VALIDATION_FAILED","requestId":"demo-01","errors":[{"path":"files[0]","code":"FILE_NOT_READY"}]}
```

Phase 4.3 dùng token CITIZEN. GET /procedures trả items gồm code và name. GET /procedures/{code} trả procedure, schemaId, revisionNo, sourceRef, schemaJson và documents. Thủ tục active chưa phát hành trả 200 với schemaId null. Thủ tục ngừng hoạt động hoặc không tồn tại trả 404.

POST /procedures/{code}/validate nhận {schemaId,data}. Citizen API đọc bản PUBLISHED và giấy tờ trong cùng một câu SELECT. Khi schemaId đã đổi, trả 409 PUBLISHED_CHANGED để người dân chủ động mở bản mới. Dữ liệu sai trả 422 với errors gồm path và message. Kết quả hợp lệ trả valid và requiredDocumentIds, gồm giấy tờ bắt buộc và giấy tờ thỏa điều kiện. Thao tác này chỉ đọc dữ liệu.
