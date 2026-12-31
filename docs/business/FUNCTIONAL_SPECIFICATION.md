# Đặc tả chức năng hai phân hệ

Ngày rà soát: 31/12/2026. Áp dụng cho P01–P05 trong [BUSINESS_REQUIREMENTS.md](BUSINESS_REQUIREMENTS.md). `Đã có` nghĩa là source hiện triển khai; `Cần bổ sung` là yêu cầu nghiệp vụ chưa được code hoặc chưa đủ căn cứ để phát hành chính thức. Tài khoản và hồ sơ trong bản local phục vụ demo; kết quả trên hệ thống chưa phải Giấy chứng nhận đăng ký doanh nghiệp.

## Quy tắc dùng chung

- BR01. Người thao tác phải đăng nhập đúng phân hệ. Role `CITIZEN` quản lý hồ sơ của mình; `OFFICER` xử lý hồ sơ được phép xem; `FORM_MANAGER` cấu hình biểu mẫu. Role không chứng minh tư cách ký, địa bàn hay đơn vị công tác.
- BR02. Hồ sơ ghim `schemaId` khi tạo. Publish phiên bản mới không đổi dữ liệu, giấy tờ, validation và snapshot của hồ sơ cũ. Mỗi lần nộp/nộp lại tạo một `application_submissions` và bộ `attachments` mới; không sửa bản nộp trước.
- BR03. Lưu nháp cho phép thiếu trường và giấy tờ bắt buộc, nhưng dữ liệu đã nhập phải đúng kiểu/cấu trúc/giới hạn và file đã gắn phải thuộc hồ sơ, đúng loại, READY, đúng định dạng/dung lượng/số lượng tối đa. Nộp mới kiểm đủ trường, điều kiện giấy tờ và số file tối thiểu.
- BR04. PUT lưu nháp, POST nộp/nộp lại và các POST chuyển trạng thái phía cán bộ gửi `If-Match`; Backend kiểm phiên bản, trạng thái và quyền sau khi khóa hồ sơ. POST tạo hồ sơ, upload file và DELETE xóa logic file hiện không nhận `If-Match`; các API file kiểm quyền/trạng thái bằng cơ chế riêng, liên kết file được chốt khi PUT nháp. Lỗi 412 buộc tải lại, không ghi đè. Nếu mất phản hồi sau POST nộp/chuyển trạng thái, tra cứu lại trước khi người dùng quyết định thao tác tiếp; FE không tự retry.
- BR05. Phạm vi trạng thái hiện có: `DRAFT → SUBMITTED → RECEIVED → UNDER_REVIEW → APPROVED/REJECTED/SUPPLEMENT_REQUIRED`; `SUPPLEMENT_REQUIRED → RESUBMITTED → UNDER_REVIEW`. `RECEIVE` tự gán cán bộ đang thao tác. Phân công cho người khác, chuyển giao và hủy quá hạn chưa có.
- BR06. Cơ quan cấp tỉnh có thẩm quyền theo địa bàn trụ sở như [nguồn nghiệp vụ](BUSINESS_REQUIREMENTS.md#đối-chiếu-nghiệp-vụ-ngày-31122026). Hiện role `OFFICER` chưa giới hạn theo tỉnh/đơn vị. Phương án bổ sung quyền và định tuyến nằm ở phần cuối tài liệu; chưa dùng dữ liệu local để khẳng định hồ sơ được chuyển đúng cơ quan.
- BR07. Thời hạn 03 ngày làm việc để xem xét, thời điểm bắt đầu tính khi tiếp nhận điện tử ngoài giờ và hạn bổ sung 60 ngày có căn cứ ở [Điều 32, 38, 40–41 bản hợp nhất 29/2026](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-29-2026-vbhn-nd-btc-470413/68253.htm) và hướng dẫn P01–P03 của Cổng. Hệ thống chưa quản lý SLA; phương án ở cuối tài liệu không lấy `updated_at` hay `RECEIVED` local làm mốc pháp lý.

## Phân hệ người dân

### C01. Chọn thủ tục và tạo hồ sơ

User Story: Là người nộp, tôi muốn xem P01–P05, biết thủ tục nào có biểu mẫu đang áp dụng và tạo hồ sơ từ đúng phiên bản đó.

Use Case: đăng nhập → xem danh sách thủ tục active → mở chi tiết và danh sách giấy tờ → chọn tạo hồ sơ → Backend khóa thủ tục, xác nhận schema còn PUBLISHED, tạo `DRAFT` và trả mã hồ sơ, ETag. Ngoại lệ: thủ tục ngừng hoạt động/không tồn tại trả 404; chưa có mẫu trả lỗi rõ; mẫu thay đổi giữa lúc mở và tạo trả 409, yêu cầu tải lại.

Acceptance Criteria: không tạo hồ sơ khi schema cũ không còn PUBLISHED; hồ sơ tạo thành công ghim schema ID và có lịch sử CREATE; tài khoản khác không thấy hồ sơ. Đã có API và FE. Chưa xác minh tư cách đại diện/ủy quyền hoặc điều kiện người thành lập.

### C02. Lưu nháp và tiếp tục chỉnh sửa

User Story: Là người nộp, tôi muốn lưu thông tin chưa hoàn chỉnh và mở lại mà không mất phần đã nhập.

Use Case: mở chi tiết theo ID → Renderer dùng schema đã ghim → nhập → PUT `/draft` với `data`, `files`, `If-Match` → nhận ETag mới. Ngoại lệ: trường ngoài schema/sai kiểu trả 422; sai version trả 412; hồ sơ không thuộc tài khoản trả 404; trạng thái không cho sửa trả 409. FE giữ dữ liệu chưa lưu khi có lỗi và cảnh báo trước khi rời trang.

Acceptance Criteria: lưu được khi thiếu trường bắt buộc; reload hiển thị đúng JSON và file đã chọn; lưu nháp không tạo lần nộp; hai request cùng ETag chỉ một request thành công. Đã có cho `DRAFT` và `SUPPLEMENT_REQUIRED`.

### C03. Gắn giấy tờ

User Story: Là người nộp, tôi muốn xem giấy tờ theo phiên bản hồ sơ, upload, tải lại hoặc bỏ liên kết file trước khi nộp.

Use Case hiện có: xem cấu hình giấy tờ của `schemaId` ghim → upload file vào hồ sơ → nhận `fileId` READY → chọn loại giấy tờ → lưu nháp để gắn file. Bỏ liên kết trong nháp không xóa file của lần đã nộp. Ngoại lệ: file khác hồ sơ, PENDING/FAILED, sai nội dung thực, MIME, dung lượng hoặc vượt `maxFiles` bị từ chối. Upload thành công nhưng chưa lưu nháp chưa được tính là giấy tờ của bản nộp. Quy tắc upload của mẫu demo không đồng nghĩa mọi giấy đề nghị phải upload khi nộp điện tử; Điều 39 bản hợp nhất 29/2026 có nhánh kê khai không cần tải giấy đề nghị riêng.

Acceptance Criteria: mở lại hiển thị đúng file đã gắn; file thuộc lần nộp trước vẫn tải được khi thay trong nháp bổ sung; không lấy cấu hình giấy tờ từ bản PUBLISHED mới. Đã có; danh mục/điều kiện giấy tờ của P01–P05 hiện mới là demo.

### C04. Nộp và nộp lại

User Story: Là người nộp, tôi muốn kiểm tra thông tin, xác nhận nộp và theo dõi số lần nộp.

Use Case: FE lưu thay đổi chưa lưu trước → POST `/submit` hoặc `/resubmit` với ETag mới, body rỗng → Backend kiểm schema ghim, toàn bộ dữ liệu và giấy tờ → ghi snapshot, file, trạng thái, lịch sử trong một transaction → FE tải lại chế độ chỉ đọc. `RESUBMIT` chỉ từ `SUPPLEMENT_REQUIRED` và giữ cán bộ đang xử lý.

Ngoại lệ: thiếu trường/giấy tờ hoặc sai điều kiện trả 422; sai ETag 412; nộp trùng/sai trạng thái 409; mất phản hồi thì GET lại chi tiết trước khi thử thao tác khác. Acceptance Criteria: đúng một round mới; round cũ bất biến; không có submission/attachment/history lẻ khi transaction lỗi; sau nộp không PUT nháp. Đã có về kỹ thuật, chưa bảo đảm biểu mẫu demo khớp hồ sơ pháp lý.

### C05. Xem yêu cầu bổ sung, lịch sử và kết quả

User Story: Là người nộp, tôi muốn biết cần sửa gì, biết số lần đã nộp và xem kết quả cuối.

Use Case: xem lý do từ history khi `SUPPLEMENT_REQUIRED`; sửa bản nháp sao từ round gần nhất và nộp lại; khi `APPROVED` hoặc `REJECTED`, xem kết quả, ngày quyết định, nội dung hoặc lý do; hồ sơ cuối chỉ đọc. Ngoại lệ: người khác hỏi ID nhận 404; kết quả chưa có nhận 404; lỗi mạng hiển thị và cho tải lại GET.

Acceptance Criteria: lý do bổ sung không mất sau nộp lại; hiện đúng `latestRound`; người dân tải được file của bản đang hiển thị; không hiện nút chỉnh sửa ở trạng thái cuối. Đã có xem kết quả trong app local. Chưa có API/FE mở snapshot của từng round cũ, văn bản kết quả có giá trị pháp lý, giấy tiếp nhận/hẹn trả, ký số hay thông báo qua kênh chính thức.

## Phân hệ cán bộ

### O01. Hàng chờ và tự tiếp nhận

User Story: Là cán bộ, tôi muốn thấy hồ sơ thuộc phạm vi xử lý và nhận hồ sơ chưa được giao.

Use Case hiện có: xem `waiting` chỉ hồ sơ SUBMITTED chưa có `officer_id`; xem `mine` theo `officer_id` của mình → mở hàng chờ chỉ xem metadata → nhận với ETag → hệ thống gán chính actor, chuyển RECEIVED và ghi history. Ngoại lệ: hai người cùng nhận chỉ một thành công; version cũ 412; đã nhận/sai trạng thái 409; hồ sơ ngoài phạm vi 404.

Acceptance Criteria hiện có: hồ sơ biến khỏi waiting, hiện ở mine; không ghi đè cán bộ. **Dự kiến bổ sung:** xác định tỉnh/đơn vị tiếp nhận từ hồ sơ và tài khoản, giới hạn quyền ngay tại BE. Phân công cho cán bộ khác và chuyển giao là Use Case riêng, chưa có trong source; không đồng nhất `RECEIVE` tự nhận với phân công nghiệp vụ.

### O02. Xét duyệt và yêu cầu bổ sung

User Story: Là cán bộ được giao, tôi muốn xem đúng bản đã nộp, bắt đầu xét duyệt và gửi một yêu cầu bổ sung rõ ràng.

Use Case: từ RECEIVED hoặc RESUBMITTED chọn Bắt đầu xét duyệt → UNDER_REVIEW; mở schema ghim, submission mới nhất và giấy tờ theo round → nhập lý do, yêu cầu bổ sung → SUPPLEMENT_REQUIRED, copy dữ liệu/file về nháp, ghi history. Ngoại lệ: cán bộ khác nhận 404; thiếu hoặc quá 2.000 ký tự lý do trả 400; stale 412; trạng thái sai 409.

Acceptance Criteria: chỉ cán bộ được gán thao tác; yêu cầu bổ sung có nội dung trong history và gắn round; bản nộp cũ không đổi; resubmit có round mới. Đã có luồng kỹ thuật và snapshot mới nhất; chưa có màn hình mở/so sánh round cũ dù DB còn dữ liệu. Phương án bổ sung là một thông báo văn bản gom đủ yêu cầu cho mỗi lần xem xét bộ hồ sơ, ghi ngày ban hành để tính hạn 60 ngày; hiện chỉ lưu chuỗi reason.

### O03. Phê duyệt, từ chối và trả kết quả

User Story: Là cán bộ được giao, tôi muốn ra quyết định trên bản nộp mới nhất và người nộp xem được kết quả.

Use Case: từ UNDER_REVIEW nhập nội dung phê duyệt hoặc lý do từ chối → xác nhận → POST với If-Match → ghi `application_results`, trạng thái, version, history cùng transaction. Ngoại lệ: thiếu nội dung 400, sai ETag 412, cán bộ khác 404, hồ sơ cuối 409, lỗi DB rollback.

Acceptance Criteria: một hồ sơ tối đa một result; result trỏ đúng round cuối; hồ sơ cuối không xử lý lại; người dân sở hữu xem được kết quả. Đã có quyết định và thông báo trong app local; **chưa có** cấp Giấy chứng nhận, ký số, mẫu thông báo từ chối hay trả kết quả qua kênh chính thức. Không gọi trạng thái APPROVED local là đã cấp đăng ký doanh nghiệp.

### O04. Quản lý biểu mẫu và giấy tờ

User Story: Là cán bộ FORM_MANAGER, tôi muốn tạo nháp, kiểm tra, publish phiên bản mới mà không làm thay đổi hồ sơ cũ.

Use Case: chọn thủ tục → tạo DRAFT → cấu hình Form.io và giấy tờ → xem trước → publish với If-Match và `expectedPublishedId`; bản đang áp dụng chuyển RETIRED trong cùng transaction. Ngoại lệ: không có role trả 403; cấu hình không hỗ trợ trả 422; version cũ trả 412; hai publish đồng thời chỉ một thắng.

Acceptance Criteria: mỗi thủ tục tối đa một PUBLISHED; bản PUBLISHED/RETIRED bất biến; hồ sơ đã tạo vẫn render và validate theo schema ghim. Chức năng đã có. **Chưa đạt nghiệp vụ chính thức:** thiếu mapping từng field và giấy tờ tới phụ lục đã ký; cấu hình `infra/forms/config/P01..P05.json` đều ghi `demo-local`, P01 còn dùng `DEMO_A`.

## Quy tắc đề xuất để hoàn thiện nghiệp vụ

Các quy tắc dưới đây là **thiết kế dự kiến, chưa có trong FE/BE/DB**. Căn cứ pháp lý xác định thẩm quyền và thời hạn; cách tổ chức đơn vị, phân công và dữ liệu phần mềm là giả định triển khai, cần xác minh với cơ quan vận hành trước khi kích hoạt trên hồ sơ thật. Các nhóm trường và giấy tờ cụ thể của P01–P05 nằm trong [mapping nghiệp vụ](BUSINESS_REQUIREMENTS.md#mapping-nghiệp-vụ-đề-xuất-cho-p01p05); không dùng mẫu demo làm quy tắc pháp lý.

**Địa bàn và đơn vị — ưu tiên P0.** Theo Điều 40–41 Nghị định 168, P04 gửi nơi đặt trụ sở hiện tại, P05 gửi nơi đặt trụ sở mới; P01–P03 theo trụ sở dự kiến trong hướng dẫn của Cổng. Đề xuất lưu `receivingProvinceCode` và `receivingUnitId` tại lúc nộp, kèm căn cứ lấy từ địa chỉ cấu trúc và phiên bản danh mục hành chính; lưu lịch sử khi địa bàn được sửa hợp lệ, không tính lại âm thầm từ `enterpriseName` hay chuỗi địa chỉ. Cán bộ có quan hệ với đơn vị và vai trò xử lý trong phạm vi tỉnh; BE lọc hàng chờ và kiểm lại phạm vi tại detail, receive, download, review, supplement, approve/reject, kể cả gọi trực tiếp bằng ID. Người dân vẫn chỉ thấy hồ sơ mình. Trường hợp P05 chuyển tỉnh dùng tỉnh *mới*, P04 dùng tỉnh *hiện tại*. Giả định cần xác minh: mã đơn vị thực tế, quyền cán bộ kiêm nhiệm/được ủy quyền liên tỉnh, nguồn dữ liệu địa chỉ có hiệu lực tại ngày nộp. Hiện `users/applications` và truy vấn queue chưa có các thuộc tính này; mọi OFFICER đang thấy được hàng chờ chưa giao.

**Tiếp nhận và phân công — ưu tiên P1.** Giữ `RECEIVE` tự nhận hiện tại cho bản local. Đề xuất thêm Use Case phân công: cán bộ có vai trò quản lý hàng chờ thuộc đúng đơn vị chọn cán bộ xử lý cùng đơn vị; hệ thống ghi người giao, người nhận, thời điểm, lý do và version, sau đó hồ sơ chỉ hiện trong `mine` của người nhận. Chuyển giao khi nghỉ/vắng phải có lý do và audit, không sửa lịch sử cán bộ cũ hoặc snapshot. Trạng thái hồ sơ vẫn dùng RECEIVED/UNDER_REVIEW hiện có; không đặt trạng thái mới chỉ để chuyển người. Giả định cần xác minh: ai có quyền phân công, có cần người nhận chấp thuận và hồ sơ đã UNDER_REVIEW có được chuyển hay không. Source hiện chưa có API phân công/chuyển giao.

**Thời hạn xử lý và bổ sung — ưu tiên P1.** Nguồn: khoản 3 Điều 32 (60 ngày kể từ ngày ra thông báo bổ sung), khoản 3 Điều 38 (hồ sơ điện tử tiếp nhận ngoài giờ/ngày nghỉ tính thời hạn trả kết quả từ ngày làm việc kế tiếp), Điều 40–41 (03 ngày làm việc cho P05/P04) của [bản hợp nhất 29/2026](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-29-2026-vbhn-nd-btc-470413/68253.htm); hướng dẫn P01–P03 của Cổng cũng nêu 03 ngày làm việc. Đề xuất lưu riêng thời điểm tiếp nhận *trên hệ thống có thẩm quyền*, thời điểm bắt đầu tính, hạn xử lý, ngày ra thông báo bổ sung và hạn bổ sung; tính theo lịch làm việc/ngày nghỉ được cấu hình và giữ phiên bản lịch đã dùng. `SUBMITTED`, `RECEIVED` local và `updated_at` chỉ là dấu thao tác, chưa phải mốc pháp lý. FE hiển thị hạn và cảnh báo; khi quá 60 ngày chỉ đánh dấu cần xử lý, không tự hủy hồ sơ local trước khi có quy trình hủy và xác nhận thông báo đã ban hành. Giả định cần xác minh: nguồn thời điểm tiếp nhận điện tử, lịch cơ quan, cách tính thời hạn mới sau nộp bổ sung và cách xử lý hồ sơ quá hạn đã tồn tại. Hiện DB/API chưa có SLA hay lệnh hủy.

**Xét duyệt và trả kết quả — ưu tiên P1.** Cán bộ được giao xem snapshot đúng vòng; một lần xem xét hồ sơ chưa hợp lệ phải phát hành một thông báo gom đủ nội dung cần sửa theo Điều 32, có mã/thời điểm ban hành và gắn round. Khi nộp lại, giữ bản cũ bất biến và cho xem từng vòng. Quyết định cuối ghi người ra quyết định, thời điểm, loại kết quả, văn bản hoặc mã tham chiếu; người dân xem/tải kết quả đúng hồ sơ. `application_results.message` và APPROVED/REJECTED hiện chỉ là kết quả demo, không thay thế Giấy chứng nhận hay thông báo hợp lệ. Đề xuất tích hợp ký số và kênh trả chính thức riêng sau khi xác định cơ quan phát hành, mẫu văn bản và quyền ký. Giả định cần xác minh: mẫu thông báo/giấy tiếp nhận, vai trò người ký, cách phát hành và lưu văn bản, cơ chế liên thông Cổng; không tạo chứng nhận giả.

**Biểu mẫu — ưu tiên P0.** Cấu hình trong `infra/forms/config` đều ghi `demo-local`. Đề xuất dùng mapping P01–P05 trong tài liệu nghiệp vụ làm danh sách kiểm, đối chiếu từng ô và điều kiện của Mẫu 2/3/4/12 và các danh sách 6/7/8/10 trước khi tạo version chính thức. Backend tiếp tục validate theo schema ghim; các quy tắc cần dữ liệu đăng ký doanh nghiệp, định danh hoặc thuế phải để cán bộ đối chiếu cho tới khi có nguồn tích hợp. Publish version mới, không sửa version cũ hay hồ sơ đã ghim. Giả định cần xác minh: ô và chú thích chi tiết trong phụ lục ký ban hành, hình thức ký/xác thực văn bản điện tử, nhánh được miễn giấy tờ và dữ liệu đối chiếu được cấp quyền sử dụng.

Các đề xuất trên chưa phải API contract hoặc migration được triển khai. Acceptance Criteria bổ sung nằm ở [TEST_PLAN.md](../TEST_PLAN.md); không đánh dấu PASS cho ca chưa chạy.
