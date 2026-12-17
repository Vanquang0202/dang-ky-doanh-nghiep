# Kế hoạch 17–25/12/2026

Kế hoạch gồm 7 ngày làm việc, nghỉ 19–20/12. Phase 1 đã được duyệt ngày 17/12. Mã T trong lịch dẫn tới [test case và tiêu chí nghiệm thu](TEST_PLAN.md).

|Ngày|Phạm vi và phụ thuộc|Đầu ra để nghiệm thu và evidence|
|---|---|---|
|Thứ Năm 17/12|Review thiết kế, khởi tạo 4 app, domain, Compose và Flyway. Sau khi review Phase 2, triển khai đăng nhập và phân quyền sớm hơn kế hoạch.|T01, phần khởi động T02 và kiểm tra quyền Phase 3. Xem [evidence](evidence/2026-12-17/README.md). Chưa commit hoặc push.|
|Thứ Sáu 18/12|Rà lại nền tảng, kiểm thử migration lỗi và các trường hợp phân quyền còn phụ thuộc chức năng nghiệp vụ.|T02–03, phân biệt ca đã chạy và ca chờ API hồ sơ. Chốt remote và nhánh gốc.|
|Thứ Hai 21/12|Builder và Renderer, cấu hình giấy tờ, validator Java, publish và clone. Ưu tiên P01 làm luồng mẫu|T04–05, ảnh preview, lỗi validation và truy vấn chứng minh bất biến.|
|Thứ Ba 22/12|Nháp, upload SeaweedFS, job đối soát, tải có kiểm quyền và liên kết tệp|T06–07, log lỗi có chủ đích, ảnh metadata trước và sau phục hồi.|
|Thứ Tư 23/12|Nộp, nhận, xét, bổ sung nhiều vòng và kết quả trên hai phân hệ|T08–11, chạy P01 xuyên suốt, lưu timeline, truy vấn snapshot và kết quả tranh chấp.|
|Thứ Năm 24/12|Cấu hình P02–P05 theo bảng đã duyệt, rà lại P01, kiểm tra danh sách lặp và hai nhánh mẫu 12|T13 từng thủ tục, ảnh hai vai trò và ma trận đạt/chưa đạt. Quy tắc chưa chốt chỉ thử bằng fixture.|
|Thứ Sáu 25/12|Dựng lại từ checkout sạch, hồi quy, sửa lỗi ưu tiên, cập nhật hướng dẫn chạy và demo|Chạy lại T02–11 và T13, báo cáo lỗi còn mở, log restart và bộ evidence đủ năm thủ tục. Tách kết luận kỹ thuật và pháp lý.|

## Trước khi bắt đầu code

Máy đã kiểm tra ngày 17/12 chạy Windows 11 amd64, PowerShell, Git 2.56.1.windows.2, Microsoft OpenJDK 21.0.8 và Maven 3.9.11 dùng cùng JDK. Node.js 20.18.1, npm 10.8.2, Docker CLI và Engine 28.3.0, Compose v2.38.1-desktop.

Sandbox không thấy Node/npm và không truy cập được Docker pipe. Trên host, node -v, npm.cmd -v và docker info đều chạy được. Team chưa pull image hoặc build. Trước khi chốt dependency, cần kiểm tra phiên bản Node mà Next.js và Form.io hỗ trợ.

## Cách làm việc sau Phase 1

- Đầu ngày chọn phạm vi và nhánh theo ngày từ nhánh tích hợp đã thống nhất. Repo ban đầu chỉ có .git trên nhánh master, chưa có commit hay remote nên cần thống nhất cách tạo nhánh gốc, nơi lưu mã và quyền PR.
- Mỗi ngày triển khai chạy lint, typecheck, build FE, Maven verify, ca tích hợp và E2E tương ứng. Lưu evidence/YYYY-MM-DD/ với mã ca, môi trường, dữ liệu giả, bước tái hiện, kỳ vọng, thực tế, ảnh hoặc log đã che thông tin. Đối chiếu bằng SHA commit trong PR.
- Chỉ sau khi được phép thao tác Git, commit theo phạm vi, push và tạo PR mỗi ngày, mô tả migration, test, evidence, lỗi còn mở và cách phục hồi. Nếu chưa có remote hoặc quyền, báo rõ phần chưa thực hiện. Không tự merge.
- BA cần rà phụ lục từ 18/12 và trả kết quả trước 24/12. Nếu trễ, giữ luồng kỹ thuật bằng mẫu giả, ghi rõ thủ tục bị chặn và điều chỉnh lịch nghiệm thu nghiệp vụ. Các ca kiểm tra quyền, rollback và bảo toàn file vẫn phải đạt trước khi demo.
