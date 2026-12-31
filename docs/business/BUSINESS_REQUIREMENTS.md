# Người dân và cán bộ xử lý hồ sơ thế nào?

Ví dụ, một công ty TNHH một thành viên cần đổi tên. Người nộp chọn P04, điền phần đổi tên của Mẫu 12, đính kèm quyết định của chủ sở hữu rồi lưu nháp. Người đăng nhập có thể là người đi nộp thay. Tài khoản local chỉ cho biết ai thao tác, chưa chứng minh được tư cách đại diện.

Khi người dân bấm Nộp, Backend kiểm tra dữ liệu và giấy tờ theo phiên bản mẫu của hồ sơ. Nếu hợp lệ, hệ thống lưu lần nộp đầu tiên. Người dân tra cứu bằng mã hồ sơ và chỉ xem được hồ sơ của mình.

Cán bộ lọc hàng đợi theo mã, thủ tục hoặc trạng thái rồi nhận hồ sơ. Giả sử quyết định đính kèm lại nói về đổi trụ sở. Cán bộ ghi rõ nội dung cần sửa và yêu cầu bổ sung. Người dân xem thông báo, thay file trên bản nháp và nộp lại cùng mã. DB giữ cả hai lần nộp, nhưng màn hình chi tiết cán bộ hiện chỉ trả snapshot mới nhất; chức năng mở và so sánh từng lần chưa có.

Khi duyệt hoặc từ chối, cán bộ trả kết quả trong hệ thống. Nếu từ chối, cán bộ phải ghi lý do. Từ lúc đó người dân chỉ được xem lịch sử và kết quả. Bản demo local không cấp giấy chứng nhận có giá trị pháp lý.

## Năm thủ tục trong MVP

P01–P05 là mã nội bộ. Nguồn Cổng đăng ký doanh nghiệp gắn trong bảng đối chiếu bên dưới.

Với P01–P03, cán bộ kiểm tra danh sách chủ sở hữu hưởng lợi mẫu 10 theo TT121 nếu có. Phân biệt giấy tờ pháp lý cá nhân với giấy tờ tổ chức, văn bản cử đại diện và giấy tờ của người đại diện. Theo các hướng dẫn trên, xét miễn bản sao cá nhân khi kê khai định danh đúng khoản 1 Điều 11 NĐ168 cho đúng đối tượng. Không mặc định yêu cầu ảnh CCCD.

Với tổ chức nước ngoài rà soát hợp pháp hóa lãnh sự và ngoại lệ. Với nhà đầu tư nước ngoài rà soát điều kiện cần giấy chứng nhận đăng ký đầu tư. Người được tổ chức cử làm đại diện và người được ủy quyền đi nộp hồ sơ có thể là hai người khác nhau.

Một số thông tin đã có trên biểu mẫu. Chỉ yêu cầu upload file riêng khi có căn cứ. P04/P05 chấp nhận một trong hai loại văn bản đúng nội dung. MVP xét từng thay đổi riêng, chưa xử lý hồ sơ gộp, chuyển đổi loại hình hay tổ chức lại.

## Đối chiếu nghiệp vụ ngày 31/12/2026

P01–P03 dành cho người thành lập doanh nghiệp hoặc người được ủy quyền nộp. P04–P05 là hồ sơ thay đổi của doanh nghiệp TNHH một thành viên đã tồn tại. Tài khoản `CITIZEN` hiện chỉ xác định người thao tác trên hệ thống local; chưa xác thực người đại diện, người ký hoặc quan hệ ủy quyền. Trước khi coi hồ sơ điện tử là hồ sơ chính thức phải đối chiếu tư cách nộp, chữ ký, bản điện tử và giấy tờ ủy quyền theo trường hợp.

|Thủ tục|Thông tin cần khai và đối chiếu|Giấy tờ, điều kiện và ngoại lệ theo nguồn hiện có|
|---|---|---|
|[P01](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=18&lhID=3)|Tên, trụ sở, người đại diện, vốn và thông tin chủ sở hữu theo Mẫu 2; đối chiếu điều lệ.|Điều lệ, chủ sở hữu hưởng lợi nếu có, giấy tờ pháp lý và ủy quyền theo từng chủ thể. Không mặc định bản sao giấy tờ cá nhân khi đủ điều kiện định danh theo hướng dẫn của Cổng.|
|[P02](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=23&lhID=4)|Các mục Mẫu 3 và từng thành viên trong Mẫu 6; đối chiếu danh sách với điều lệ.|Điều lệ, danh sách thành viên, chủ sở hữu hưởng lợi nếu có. Phân biệt thành viên cá nhân, tổ chức, tổ chức nước ngoài và nhà đầu tư nước ngoài để áp dụng giấy tờ tương ứng.|
|[P03](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=8&lhID=1)|Các mục Mẫu 4; phân biệt cổ đông sáng lập, cổ đông là nhà đầu tư nước ngoài và chủ sở hữu hưởng lợi.|Điều lệ, danh sách Mẫu 7, Mẫu 8 và Mẫu 10 theo đối tượng; giấy tờ cá nhân/tổ chức, cử đại diện, hợp pháp hóa lãnh sự và giấy chứng nhận đầu tư khi thuộc trường hợp áp dụng.|
|[P04](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=19&lhID=3)|Mã/tên doanh nghiệp hiện hữu và tên đề nghị theo đúng phần đổi tên Mẫu 12.|Giấy đề nghị thay đổi và nghị quyết hoặc quyết định của chủ sở hữu về đổi tên. Tên phải được cơ quan có thẩm quyền kiểm trên dữ liệu quốc gia; DB local không thể kết luận tên hợp lệ.|
|[P05](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=19&lhID=3)|Mã doanh nghiệp, địa chỉ hiện tại và địa chỉ mới theo đúng phần đổi trụ sở Mẫu 12.|Giấy đề nghị thay đổi và nghị quyết hoặc quyết định của chủ sở hữu về đổi trụ sở. Nếu chuyển địa chỉ làm đổi cơ quan thuế quản lý, phải hoàn tất thủ tục thuế trước khi đăng ký; chưa có tích hợp để xác minh tự động. Chỉ đổi tên địa giới hành chính cần phân biệt với doanh nghiệp thực sự chuyển trụ sở.|

Các nhóm trường trên là phạm vi đối chiếu, **không phải danh sách field bắt buộc đã duyệt**. Chưa kiểm từng ô, chú thích, điều kiện khai của Mẫu 2/3/4/12 và Mẫu 6/7/8/10 trong phụ lục đã ký. Chưa đủ căn cứ để biến mọi giấy tờ nêu trên thành upload bắt buộc: một số thông tin nằm trong giấy đề nghị, một số chỉ phát sinh theo đối tượng, và bản sao cá nhân có ngoại lệ. Mapping đề xuất ở dưới là bước đầu; trước khi publish nghiệp vụ, mỗi trường cần có `mẫu → mục/ô → key Form.io → điều kiện → giấy tờ → căn cứ` được kiểm từ phụ lục gốc.

Đối chiếu với file cấu hình đang dùng làm nguồn khởi tạo ở `infra/forms/config/` (không khẳng định DB local hiện giống hệt các file này):

|Thủ tục|Validation demo hiện có|Khoảng trống trước khi dùng chính thức|
|---|---|---|
|P01|Tên, trụ sở, người đại diện, điện thoại, vốn, ngành nghề và email là các trường bắt buộc; chỉ có giấy tờ `DEMO_A` bắt buộc.|Chưa biểu diễn nhánh chủ sở hữu cá nhân/tổ chức, điều lệ, hưởng lợi, đầu tư nước ngoài và các ngoại lệ giấy tờ. Ngành nghề đang là select demo; email/điện thoại mới là textfield.|
|P02|Tên, trụ sở, đại diện, vốn, danh sách thành viên DataGrid 2–50 dòng; điều kiện file Mẫu 10 dựa trên cờ `hasBeneficialOwners`.|Số lượng 2–50 thành viên phù hợp khoản 1 Điều 46 Luật Doanh nghiệp, nhưng DataGrid demo chưa đủ ô Mẫu 3/6, chưa kiểm thành viên trùng, tổng vốn, tư cách thành viên và điều kiện giấy tờ pháp lý/ủy quyền/đầu tư.|
|P03|Tên, trụ sở, đại diện, vốn; hai DataGrid cổ đông/nhà đầu tư nước ngoài 0–100 dòng và cờ chọn danh sách giấy tờ.|P03 là thành lập mới nên 0 cổ đông sáng lập không hợp lệ theo khoản 1 Điều 120 Luật Doanh nghiệp. Chưa đủ ô Mẫu 4/7/8, chưa kiểm tỷ lệ đăng ký mua tối thiểu 20%, cơ cấu cổ phần/vốn hoặc các nhánh giấy tờ pháp lý.|
|P04|Mã doanh nghiệp, tên hiện tại, tên đề nghị, người đại diện; upload giấy đề nghị và quyết định chủ sở hữu bắt buộc theo demo.|Chưa đối chiếu mọi mục Mẫu 12, tư cách người ký, tên hiện hữu và khả năng trùng/gây nhầm lẫn trên dữ liệu quốc gia.|
|P05|Mã doanh nghiệp, tên, địa chỉ cũ/mới, người đại diện; upload giấy đề nghị và quyết định chủ sở hữu bắt buộc theo demo.|Chưa tách thành phần địa chỉ theo Mẫu 12, xác định tỉnh tiếp nhận từ trụ sở mới, điều kiện chuyển cơ quan thuế và xác nhận thủ tục thuế.|

`InputValidator` ở Citizen API hiện kiểm required, kiểu text/number/select/DataGrid, min/max và trường ngoài schema; điều kiện giấy tờ hỗ trợ `EQ`, `NE`, `AND`, `OR`. Đây là kiểm tra kỹ thuật theo schema demo, không thay thế quy tắc pháp lý hoặc đối chiếu giấy tờ của cán bộ.

Thẩm quyền: P01–P03 nộp cho Cơ quan đăng ký kinh doanh cấp tỉnh nơi dự kiến đặt trụ sở; P04 tại nơi doanh nghiệp đang đặt trụ sở; P05 tại nơi đặt trụ sở mới. [Điều 40–41 trong bản hợp nhất 29/2026/VBHN-NĐ-BTC](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-29-2026-vbhn-nd-btc-470413/68253.htm) nêu rõ hai trường hợp thay đổi. Cổng hướng dẫn thời hạn 03 ngày làm việc để xem xét hồ sơ thành lập và thông báo bổ sung/từ chối hoặc cấp kết quả; Điều 40–41 nêu 03 ngày làm việc cho P05/P04. Khoản 3 Điều 38 quy định hồ sơ được tiếp nhận qua mạng sau giờ hành chính hoặc ngày nghỉ thì thời hạn tính từ ngày làm việc kế tiếp. Hệ thống local chưa xác định mốc tiếp nhận pháp lý, lịch ngày làm việc và cách tính khi bổ sung; không dùng `SUBMITTED`, `RECEIVED` hay `updated_at` hiện có làm mốc pháp lý.

Khoản 3 Điều 32 [bản hợp nhất 29/2026/VBHN-NĐ-BTC](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-29-2026-vbhn-nd-btc-470413/68253.htm) quy định thời hạn sửa đổi, bổ sung là 60 ngày kể từ ngày cơ quan đăng ký kinh doanh cấp tỉnh ra thông báo. Quá hạn mà không nộp bổ sung, hồ sơ không còn giá trị và cơ quan đăng ký kinh doanh hủy trên Hệ thống thông tin quốc gia. Workflow local **chưa có** nhánh hết hạn/hủy; không tự chuyển trạng thái theo đồng hồ máy chủ.

## Mapping nghiệp vụ đề xuất cho P01–P05

Các bảng dưới đây là phương án cấu hình và kiểm thử phiên bản mới, **không mô tả cấu hình đã publish trong DB**. “Bắt buộc khi nộp” chỉ áp dụng cho dữ liệu cốt lõi của nhánh thủ tục đã chọn; không chặn lưu nháp. Các trường/tài liệu có điều kiện chỉ bắt buộc khi điều kiện phát sinh. Trường ghi “đề xuất” cần đối chiếu từng ô của phụ lục ký ban hành trước khi công bố là biểu mẫu chính thức. Không đặt min/max độ dài, regex, giới hạn số thành viên/cổ đông hoặc số MB như quy định pháp luật nếu nguồn không quy định; các giới hạn kỹ thuật hiện tại là cấu hình demo. Theo [Điều 3, 38–39 bản hợp nhất 29/2026](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-29-2026-vbhn-nd-btc-470413/68253.htm), văn bản điện tử dùng PDF; hồ sơ có thể thể hiện bằng văn bản hoặc dữ liệu điện tử. Giấy đề nghị/thông báo đã kê khai trên Hệ thống thông tin quốc gia và chỉ cần người nộp có thẩm quyền ký có trường hợp **không phải tải file**. Nếu do người được ủy quyền nộp, hoặc giấy tờ cần nhiều người ký, áp dụng nhánh ký/tải lên tương ứng. Hệ thống local chưa có xác thực điện tử, ký số hay kết nối Cổng nên không mặc định JSON Form.io hoặc PDF upload đã đáp ứng điều kiện nộp chính thức.

### P01 — Thành lập công ty TNHH một thành viên

Nguồn thành phần hồ sơ và Mẫu 2, Mẫu 10: [hướng dẫn P01 của Cổng](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=18&lhID=3).

|Nhóm thông tin cần khai|Mức áp dụng khi nộp và validation đề xuất|
|---|---|
|Tên doanh nghiệp, địa chỉ trụ sở dự kiến, vốn điều lệ, người đại diện theo pháp luật|Bắt buộc trong phương án nhập. Không nhận rỗng; vốn là số không âm. Kiểm tra tên hợp lệ/trùng và địa chỉ thực tế cần dữ liệu ngoài hệ thống, không chỉ dùng regex.|
|Chủ sở hữu: cá nhân hoặc tổ chức; thông tin nhận diện và người đại diện theo ủy quyền khi là tổ chức|Bắt buộc chọn đúng nhánh; trường nhận diện theo nhánh. Bản sao giấy tờ cá nhân chỉ xét khi không thuộc diện miễn theo khoản 1 Điều 11 Nghị định 168. Chi tiết từng ô Mẫu 2 cần đối chiếu trước khi publish.|
|Ngành nghề, điện thoại, thư điện tử người nộp; thông tin hưởng lợi|Ngành nghề và liên hệ cần đối chiếu Mẫu 2/Điều 38; không dùng select ngành nghề demo làm danh mục chính thức. Thông tin hưởng lợi khai theo Điều 17–18, danh sách Mẫu 10 khi có trường hợp áp dụng; không suy ra chỉ từ một checkbox.|

Giấy đề nghị Mẫu 2 và điều lệ là thành phần hồ sơ; danh sách Mẫu 10 **nếu có**. Mẫu 2 không mặc định phải upload riêng trong mọi nhánh nộp điện tử theo Điều 39. Giấy tờ cá nhân/tổ chức, văn bản cử đại diện, hợp pháp hóa lãnh sự đối với tổ chức nước ngoài, giấy chứng nhận đăng ký đầu tư và giấy tờ ủy quyền chỉ áp dụng đúng nhánh được hướng dẫn. Đề xuất cấu hình điều kiện từ loại chủ sở hữu, quốc tịch/tư cách tổ chức, người nộp được ủy quyền và trường hợp đầu tư; không đặt mọi loại giấy tờ là REQUIRED. `DEMO_A` hiện tại không tương ứng danh mục hồ sơ pháp lý.

### P02 — Thành lập công ty TNHH hai thành viên trở lên

Nguồn Mẫu 3, Mẫu 6, Mẫu 10 và thành phần hồ sơ: [hướng dẫn P02 của Cổng](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=23&lhID=4). Khoản 1 [Điều 46 Luật Doanh nghiệp hợp nhất](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-67-vbhn-vpqh-45865/58269.htm) quy định công ty có từ 02 đến 50 thành viên.

|Nhóm thông tin cần khai|Mức áp dụng khi nộp và validation đề xuất|
|---|---|
|Tên, trụ sở, vốn điều lệ, người đại diện|Bắt buộc trong phương án nhập; không rỗng, vốn là số không âm. Các mục còn lại của Mẫu 3 phải đối chiếu phụ lục gốc.|
|Danh sách thành viên Mẫu 6|Bắt buộc có danh sách với 02–50 thành viên theo khoản 1 Điều 46. Mỗi dòng cần tư cách cá nhân/tổ chức, thông tin nhận diện và phần vốn góp theo Mẫu 6. Đề xuất chặn thành viên trùng, kiểm kiểu số, không cho giá trị âm và đối chiếu tổng góp vốn với vốn điều lệ theo Điều 47 sau khi xác định đơn vị/cách thể hiện trong mẫu. DataGrid demo đang giới hạn 2–50 **dòng**; giới hạn dòng chỉ hỗ trợ nhập liệu, chưa chứng minh có 2–50 thành viên hợp lệ hoặc đủ nội dung Mẫu 6.|
|Chủ sở hữu hưởng lợi, thành viên nước ngoài, người đại diện theo ủy quyền|Có điều kiện theo Điều 17–18, tư cách thành viên và từng giấy tờ đi kèm. Không coi checkbox `hasBeneficialOwners` là kết luận pháp lý tự động.|

Giấy đề nghị Mẫu 3, điều lệ và danh sách thành viên Mẫu 6 là thành phần hồ sơ; Mẫu 3 không mặc định phải upload riêng trong mọi nhánh nộp điện tử theo Điều 39. Danh sách Mẫu 10 nếu có; giấy tờ pháp lý và văn bản cử đại diện theo loại thành viên; giấy tờ tổ chức nước ngoài cần hợp pháp hóa lãnh sự; giấy chứng nhận đăng ký đầu tư theo trường hợp luật đầu tư; giấy tờ ủy quyền khi nộp thay. Khi thành viên/người đại diện khai số định danh theo khoản 1 Điều 11, áp dụng ngoại lệ bản sao cá nhân nêu trên Cổng. Hệ thống cần kiểm sự thống nhất giữa DataGrid và văn bản danh sách đã ký, chưa thể tự xác nhận bằng các field demo.

### P03 — Thành lập công ty cổ phần

Nguồn Mẫu 4, Mẫu 7/8/10 và thành phần hồ sơ: [hướng dẫn P03 của Cổng](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=8&lhID=1). Khoản 1–2 [Điều 120 Luật Doanh nghiệp hợp nhất](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-67-vbhn-vpqh-45865/58269.htm) quy định yêu cầu với cổ đông sáng lập khi thành lập mới.

|Nhóm thông tin cần khai|Mức áp dụng khi nộp và validation đề xuất|
|---|---|
|Tên, trụ sở, vốn điều lệ, người đại diện; thông tin cổ phần theo Mẫu 4|Các mục cốt lõi bắt buộc trong phương án nhập; giá trị số không âm. Loại cổ phần, số lượng, mệnh giá và tổng vốn cần đối chiếu chính xác Mẫu 4 trước khi đặt công thức kiểm chéo.|
|Cổ đông sáng lập Mẫu 7 và cổ đông là nhà đầu tư nước ngoài Mẫu 8|P03 là thành lập mới: phải có ít nhất 03 cổ đông sáng lập; họ cùng đăng ký mua ít nhất 20% tổng số cổ phần phổ thông được quyền chào bán khi đăng ký thành lập. Đề xuất kiểm số cổ đông sáng lập hợp lệ và tỷ lệ sau khi khai đủ số cổ phần theo Mẫu 4/7; DataGrid demo min 0–100 không đáp ứng quy tắc này. Mỗi dòng cần phân biệt cá nhân/tổ chức, thông tin nhận diện và sở hữu cổ phần theo mẫu. Mẫu 8 chỉ áp dụng khi có cổ đông là nhà đầu tư nước ngoài.|
|Chủ sở hữu hưởng lợi Mẫu 10, đại diện theo ủy quyền|Có điều kiện theo Điều 17–18 và tư cách cổ đông. Kiểm cờ khai và số dòng khớp nhau; việc xác định hưởng lợi gián tiếp/quyền chi phối cần người khai và cán bộ đối chiếu, không suy ra từ tỷ lệ trực tiếp đơn giản.|

Giấy đề nghị Mẫu 4, điều lệ và danh sách cổ đông sáng lập Mẫu 7 là thành phần hồ sơ P03 thành lập mới; Mẫu 8 khi có cổ đông là nhà đầu tư nước ngoài, Mẫu 10 nếu có chủ sở hữu hưởng lợi theo quy định. Mẫu 4 không mặc định phải upload riêng trong mọi nhánh nộp điện tử theo Điều 39. Giấy tờ pháp lý, văn bản cử đại diện, hợp pháp hóa lãnh sự, giấy chứng nhận đăng ký đầu tư và giấy tờ ủy quyền xử lý theo từng cổ đông/người nộp; ngoại lệ bản sao cá nhân khi khai định danh vẫn áp dụng. Ngoại lệ **không nhất thiết có cổ đông sáng lập** của Điều 120 áp dụng cho chuyển đổi từ doanh nghiệp nhà nước/TNHH hoặc chia, tách, hợp nhất, sáp nhập từ công ty cổ phần khác; các trường hợp đó không thuộc P03 thành lập mới trong MVP.

Hai giới hạn pháp lý về số thành viên P02 và cổ đông sáng lập P03 không thay thế việc đối chiếu từng trường, từng chú thích và điều kiện của Mẫu 3/4/6/7/8/10 trong phụ lục chính thức với `key`, kiểu dữ liệu, required và giấy tờ của schema Form.io trước khi publish nghiệp vụ.

### P04 — Đổi tên công ty TNHH một thành viên

Nguồn Mẫu 12 và thành phần hồ sơ: [hướng dẫn thay đổi của Cổng](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=19&lhID=3), [Điều 41 Nghị định 168](https://xaydungchinhsach.chinhphu.vn/toan-van-nghi-dinh-168-2025-nd-cp-ve-dang-ky-doanh-nghiep-119250702175708554.htm).

|Nhóm thông tin cần khai|Mức áp dụng khi nộp và validation đề xuất|
|---|---|
|Mã số và tên doanh nghiệp hiện tại, tên đề nghị đổi|Bắt buộc trong phương án nhập; không rỗng. Đối chiếu mã/tên hiện hữu và tên mới với Cơ sở dữ liệu quốc gia; DB local chưa đủ căn cứ để chấp nhận hay từ chối tên.|
|Phần đổi tên trên Mẫu 12, thông tin người ký/người nộp|Chỉ lấy các mục thuộc thay đổi tên. Xác minh tư cách ký/ủy quyền; không bắt khai các phần thay đổi vốn, trụ sở hoặc loại hình của cùng Mẫu 12.|

Giấy đề nghị đăng ký thay đổi và bản chính **hoặc** bản sao nghị quyết/quyết định của chủ sở hữu về đổi tên là thành phần hồ sơ; giấy tờ ủy quyền có điều kiện. Giấy đề nghị không mặc định phải upload riêng trong mọi nhánh nộp điện tử theo Điều 39. Đề xuất người dân chọn loại bản của quyết định, không ép upload cả bản chính và bản sao. Kiểm tra nội dung quyết định đúng việc đổi tên do cán bộ thực hiện; `OWNER_DECISION` demo mới kiểm sự tồn tại file.

### P05 — Đổi địa chỉ trụ sở công ty TNHH một thành viên

Nguồn Mẫu 12 và thành phần hồ sơ: [hướng dẫn thay đổi của Cổng](https://dangkykinhdoanh.gov.vn/vn/Pages/Noidunghuongdan.aspx?htID=19&lhID=3), [Điều 40 Nghị định 168](https://xaydungchinhsach.chinhphu.vn/toan-van-nghi-dinh-168-2025-nd-cp-ve-dang-ky-doanh-nghiep-119250702175708554.htm).

|Nhóm thông tin cần khai|Mức áp dụng khi nộp và validation đề xuất|
|---|---|
|Mã/tên doanh nghiệp, địa chỉ hiện tại, địa chỉ trụ sở mới|Bắt buộc trong phương án nhập; địa chỉ mới cần tách tỉnh và các thành phần đúng Mẫu 12/danh mục hành chính đang hiệu lực. Tỉnh trụ sở mới dùng định tuyến cơ quan tiếp nhận; không suy ra từ chuỗi địa chỉ tự do.|
|Thay đổi cơ quan thuế quản lý, người ký/người nộp|Có điều kiện; nếu đổi cơ quan thuế thì phải hoàn tất thủ tục thuế liên quan trước khi đăng ký. Hệ thống chưa liên thông thuế nên cần cán bộ xác minh, không bắt upload giấy xác nhận thuế nếu chưa có căn cứ.|

Giấy đề nghị đăng ký thay đổi và bản chính **hoặc** bản sao nghị quyết/quyết định của chủ sở hữu về đổi trụ sở là thành phần hồ sơ; giấy tờ ủy quyền có điều kiện. Giấy đề nghị không mặc định phải upload riêng trong mọi nhánh nộp điện tử theo Điều 39. Nếu chỉ đổi tên địa giới hành chính mà doanh nghiệp không chuyển địa điểm thì khoản 2 Điều 57 Nghị định 168 quy định không bắt buộc đăng ký thay đổi địa chỉ; hệ thống cần hướng người dùng sang trường hợp cập nhật phù hợp, không tự tạo hồ sơ P05. `headquartersAddress` demo đang là một textfield, chưa đủ để định tuyến hoặc kiểm địa bàn.

**Quy tắc validation chung đề xuất:** khi lưu nháp chỉ kiểm cấu trúc, kiểu dữ liệu và field có trong schema ghim; khi nộp mới kiểm required/điều kiện/giấy tờ. Backend phải kiểm lại theo schema ghim và snapshot file READY, không tin cờ do FE gửi. Các đối chiếu với cơ sở dữ liệu doanh nghiệp, định danh, thuế, quyền ký và nội dung văn bản do cán bộ thực hiện cho tới khi có tích hợp được cấp phép. Với từng loại giấy tờ, `minFiles/maxFiles/maxFileSize/allowedFormats` là cấu hình kỹ thuật cần công bố trên giao diện; bản hợp nhất quy định văn bản điện tử là PDF, còn số lượng và dung lượng từng loại không được suy ra từ cấu hình demo. Không tự mở rộng điều kiện pháp lý chỉ từ giới hạn kỹ thuật.

## Căn cứ đã đối chiếu

- [Danh mục văn bản của Cổng](https://dangkykinhdoanh.gov.vn/vn/pages/Vanban.aspx) liệt kê Luật Doanh nghiệp 59/2020/QH14 và Luật sửa đổi 76/2025/QH15. Đối chiếu nhóm Điều 21–24 về hồ sơ thành lập và Điều 30 về thay đổi với hướng dẫn từng loại hình ở trên.
- Đã đối chiếu [bản hợp nhất 29/2026/VBHN-NĐ-BTC](https://congbao.chinhphu.vn/van-ban/van-ban-hop-nhat-so-29-2026-vbhn-nd-btc-470413/68253.htm) của Nghị định 168/2025 và Nghị định 296/2026 sửa đổi. Điều 3, 32, 38–41, 57 là căn cứ cho văn bản điện tử, hạn bổ sung, nộp trực tuyến, địa bàn và thay đổi thông tin. Các ngoại lệ cần dữ liệu định danh/thuế không thể tự động hóa bằng DB local.
- Tra cứu [TT 68/2025/TT-BTC](https://dangkykinhdoanh.gov.vn/vn/Pages/ChiTietVanBan.aspx?vID=27044) với [TT 121/2026/TT-BTC](https://vanban.chinhphu.vn/?docid=219269&pageid=27160), có hiệu lực 21/08/2026. Số mẫu ở trên theo từng trang hướng dẫn của Cổng. Đã đối chiếu danh mục, chưa kiểm từng ô và chú thích trong tệp phụ lục ký ban hành. Chưa xác nhận đầy đủ mọi thay đổi pháp luật đến ngày chốt.

## Điều kiện phát hành biểu mẫu

Chỉ cán bộ được cấp thêm quyền quản lý mẫu mới được dùng Builder để cấu hình, xem thử, gắn căn cứ và phát hành mẫu. Cán bộ xử lý hồ sơ thông thường không có quyền này.

1. Dùng mapping đề xuất ở trên làm checklist, đối chiếu từng field Form.io với mục/ô và chú thích trong phụ lục gốc, ghi nguồn và ngày kiểm. Field hoặc điều kiện chưa kiểm chỉ dùng trong mẫu demo, không gắn nhãn biểu mẫu chính thức.
2. Với nhánh không có cổ đông sáng lập, thông tin hưởng lợi khi P04/P05, ủy quyền nộp, miễn bản sao cá nhân và chuyển cơ quan thuế, chọn cách xử lý có điều kiện như bảng trên; trường hợp không có dữ liệu xác thực thì để cán bộ đối chiếu thủ công, không sinh nghĩa vụ upload mới. Không thêm hợp đồng thuê hay tài liệu chứng minh tên theo suy đoán.
3. Đề xuất địa bàn, đơn vị, mốc thời hạn, phân công và trả kết quả nằm trong [FDD](FUNCTIONAL_SPECIFICATION.md#quy-tắc-đề-xuất-để-hoàn-thiện-nghiệp-vụ). Các giả định về đơn vị vận hành, thời điểm tiếp nhận điện tử, lịch ngày làm việc, phí và bảo quản dữ liệu cần xác minh với nguồn có thẩm quyền trước khi kích hoạt. MVP hiện chỉ ghi thời điểm thao tác, không tự hết hạn; chưa tích hợp định danh quốc gia, ký số, thanh toán, liên thông thuế hay Cổng thật.

Đặc tả thao tác hai phân hệ và tiêu chí nghiệm thu nằm ở [FUNCTIONAL_SPECIFICATION.md](FUNCTIONAL_SPECIFICATION.md); tài liệu này chỉ giữ căn cứ và phạm vi của từng thủ tục.
