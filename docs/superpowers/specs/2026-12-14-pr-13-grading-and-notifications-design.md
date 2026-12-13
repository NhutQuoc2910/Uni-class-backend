# PR #13 · Sửa chấm điểm và thông báo

Trạng thái: Đã chốt quy tắc cảnh báo vắng ngày 14/12/2026. Thiết kế sáu bản sửa chấm điểm và thông báo đã được duyệt ngày 14/12/2026. Mã nguồn đối chiếu là commit `5f8b755` của [PR #13](https://github.com/NhutQuoc2910/Uni-class-backend/pull/13). Phạm vi là hai lỗi chấm điểm mức Major và bốn vấn đề trong lượt review cuối. [Hai lỗi Major](https://github.com/NhutQuoc2910/Uni-class-backend/pull/13#pullrequestreview-6321414243) · [Lượt review cuối](https://github.com/NhutQuoc2910/Uni-class-backend/pull/13#pullrequestreview-6321461886)

> [!DECISION]
> Sửa trên nhánh backend của PR #13. Thao tác chấm điểm mới xác nhận đúng bài nộp và nhóm bản nháp đã xem. Request cũ tiếp tục công bố điểm cho một sinh viên và giữ bản nháp của sinh viên đó. Android `main` hiện dùng request cũ. Client muốn dùng luồng mới cần đọc và gửi thông tin phiên bản theo hợp đồng dưới đây.

## Thống kê điểm danh đang có trong PR

> [!DECISION]
> Cảnh báo khi số buổi vắng đã ghi nhận vượt 20% tổng số buổi theo lịch của lớp. Đúng 20% hoặc chưa có lịch thì không cảnh báo.

| Chỉ số | Quy tắc trên PR #13 |
| --- | --- |
| Buổi theo lịch | Đếm theo lịch định kỳ, trừ buổi hủy đã công bố và cộng buổi học bù đã công bố. Đổi giờ hoặc phòng vẫn tính một buổi. |
| Phiên đã chốt | Đếm phiên điểm danh có trạng thái `CLOSED`, gồm cả lịch sử của buổi đã bị xóa khỏi lịch hiện tại. |
| Lượt điểm danh được tính | Mỗi cặp sinh viên trong danh sách hiện tại và phiên đã chốt đủ điều kiện được tính một lượt. Tỷ lệ có mặt của lớp là số lượt có mặt chia số lượt đủ điều kiện. Khi chưa có lượt nào, API trả `0`. |
| Cảnh báo vắng | Lấy số buổi vắng đã ghi nhận của sinh viên chia tổng số buổi theo lịch và chỉ cảnh báo khi **lớn hơn** 20%. Khi chưa có lịch, bỏ qua cảnh báo. |

Ví dụ, lớp có lịch 15 buổi, đã chốt 3 phiên và có 30 lượt được tính. Nếu 27 lượt có mặt thì tỷ lệ của lớp là 90%. Một sinh viên vắng 1 buổi được tính `1/15 ≈ 6,7%` để xét cảnh báo, trong khi cách cũ dùng số phiên đủ điều kiện của sinh viên như `1/3 ≈ 33,3%`. Vắng đúng `3/15 = 20%` chưa cảnh báo, vắng `4/15 ≈ 26,7%` thì cảnh báo. [Mã thống kê của PR](https://github.com/NhutQuoc2910/Uni-class-backend/blob/5f8b7559d21067d4330ee3740ed526c4214c8766/src/main/java/vn/edu/uit/edulens/service/ClassService.java#L276-L402)

## 1. Lưu nháp, công bố hàng loạt và request cũ

| Phương án công bố hàng loạt | Đánh đổi |
| --- | --- |
| Kiểm tra phiên bản nhóm bản nháp và trả `409` khi dữ liệu đã đổi. Đề xuất chọn. | Có thể cần tải lại danh sách sau khi mất phản hồi. Lần gửi lại chỉ ghi điểm khi nhóm đã duyệt vẫn còn nguyên. |
| Lưu mã thao tác và kết quả công bố vào DB để phát lại kết quả cũ. | Có thể trả kết quả thành công theo mã thao tác khi phản hồi đầu bị mất. Cần thêm bảng, chính sách lưu giữ và kiểm tra request gửi lại. |

- API lấy danh sách bài nộp bổ sung `submissionVersion` trên từng dòng. Giá trị đại diện cho phiên bản của bài nộp mà dòng đang hiển thị, gồm cả trường hợp chưa có bài nộp. Backend tạo giá trị từ định danh bài tập, sinh viên và dữ liệu ổn định của bài nộp gồm ID, thời điểm nộp và tham chiếu tệp.
- Mỗi dòng có `draftVersion` xác định chính xác bản nháp đang hiển thị, kể cả trạng thái chưa có nháp. `SAVE_DRAFT` và `PUBLISH_ONE` gửi lại giá trị đó. Nếu trạng thái hoặc phiên bản bản nháp hiện tại khác với dòng đã xem, API trả `409` và giữ dữ liệu hiện tại. [Review công bố một sinh viên](https://github.com/NhutQuoc2910/Uni-class-backend/pull/13#pullrequestreview-6322133561) · [Review lưu nháp](https://github.com/NhutQuoc2910/Uni-class-backend/pull/13#pullrequestreview-6322174524)
- API cũng trả `draftBatchVersion` cho nhóm bản nháp đủ điều kiện công bố ở từng dòng. Backend tính giá trị từ định danh bài tập, sinh viên đang được chấm và danh sách các bản nháp đủ điều kiện theo thứ tự cố định. Phạm vi bao gồm nháp của sinh viên đang được chấm nếu có và nháp của sinh viên khác còn trong lớp. Mỗi lần lưu nháp cấp phiên bản UUID mới, kể cả khi điểm và nhận xét giống lần trước.
- Request có `action` dùng `submissionVersion` của dòng đang chấm. `PUBLISH_ALL` cần thêm `draftBatchVersion` và thực sự tiêu thụ ít nhất một nháp. Trường bắt buộc bị thiếu trả `400`. Phiên bản đã đổi, nháp hết hiệu lực hoặc nhóm đã được công bố trả `409` và yêu cầu giảng viên tải lại. Khi request cũ thiếu `action`, backend vẫn công bố cho sinh viên trên URL và bỏ qua thao tác xóa nháp.
- Backend giữ khóa lớp hiện có trong suốt lần kiểm tra và ghi dữ liệu. Toàn bộ nhóm phải qua kiểm tra trước khi ghi điểm, xóa nháp tương ứng và đưa thông báo vào hàng đợi theo cơ chế hiện có. Khi xảy ra xung đột, request không ghi điểm, xóa nháp hay đưa thông báo vào hàng đợi.
- Flyway V12 chỉ thêm cột phiên bản cho nháp. Nháp đã lưu từ V10/V11 cần được xem và lưu lại để lấy phiên bản xác nhận mới. Bản diễn tập triển khai sẽ dùng migration V12 thật và chuyển ca migration lỗi giả lập sang số tiếp theo.

```review-flow
Mở danh sách | Giảng viên nhận phiên bản của bài nộp và nhóm nháp đi kèm dữ liệu hiển thị
Xác nhận | Client gửi lại phiên bản từ lần xem mà giảng viên xác nhận
Kiểm tra dưới khóa lớp | Backend đọc trạng thái hiện tại và đối chiếu toàn bộ nhóm
Công bố hoặc tải lại | Nhóm khớp được công bố trong một giao dịch. Nếu nhóm đã đổi, API trả 409
```

## 2. Thông báo ghi danh, tra người nhận và email chi tiết

- **Thông báo ghi danh theo lần tham gia.** Ghi định danh hàng `class_members` vào trường `legacy_id` với tiền tố riêng. Chỉ lần ghi danh hiện tại mới cho phép tạo thông báo đã lưu, đọc, đánh dấu đã đọc và gửi mail. Sinh viên rời lớp rồi quay lại sẽ có lần ghi danh mới. Sự kiện lịch sử chưa có định danh lần ghi danh vẫn theo chính sách dữ liệu cũ.
- **Đưa cả truy vấn người nhận vào savepoint.** Chọn email sinh viên đang hoạt động trong lớp và ghi hàng đợi bằng một câu SQL dưới savepoint JDBC hiện có. Khi bước này lỗi, rollback phần hàng đợi để thao tác nghiệp vụ còn có thể commit. Khi nghiệp vụ rollback, thông báo đi cùng giao dịch cũng rollback. [PostgreSQL về rollback tới savepoint](https://www.postgresql.org/docs/16/sql-rollback-to.html)
- **Kiểm tra quyền trong lúc bàn giao email chi tiết.** Worker giữ khóa chia sẻ trên hàng lớp và người nhận, rồi đọc lại quyền và nguồn thông báo trước khi dựng nội dung. Cùng giao dịch giữ khóa đến khi hoàn thành bàn giao SMTP. Luồng gỡ thành viên, thu hồi tài liệu và chuyển lớp sang lưu trữ dùng khóa ghi trên lớp, còn cập nhật tài khoản cần khóa ghi trên hàng người nhận. Nếu đang có thay đổi giữ khóa, worker hoãn gửi và xét lại sau. Nếu sự kiện đã hết quyền, worker hủy email. Nội dung chi tiết tiếp tục cần cờ cấu hình riêng. [PostgreSQL về tương thích khóa hàng](https://www.postgresql.org/docs/16/explicit-locking.html#LOCKING-ROWS)

> [!RISK]
> Email chi tiết đang bàn giao có thể làm một thao tác ghi trên cùng lớp chờ theo thời gian của SMTP. Phương án chỉ dùng email chung sẽ bỏ được khóa qua SMTP và giảm thông tin gửi ra ngoài, đồng thời bỏ nội dung chi tiết của tính năng. Thiết kế đề xuất giữ tính năng và kiểm thử cả hai thứ tự khóa. Mail đã bàn giao cho SMTP vẫn có thể tới hộp thư sau khi một thay đổi quyền tiếp theo commit.

## Tiêu chí nghiệm thu

- [ ] Với lịch 15 buổi, số buổi vắng 1 và 3 đều không tạo cảnh báo, số buổi vắng 4 tạo cảnh báo. Lớp chưa có lịch không tạo cảnh báo vắng.
- [ ] Gửi lại nguyên request công bố sau khi lần đầu đã commit và một nháp mới được lưu. API trả `409` và nháp mới vẫn ở trạng thái nháp.
- [ ] Khởi tạo hai yêu cầu công bố cùng phiên bản. Nhiều nhất một yêu cầu ghi điểm. Khi thay đổi nháp trước lần xác nhận đầu, API trả `409`.
- [ ] Tải bài nộp rồi cho sinh viên nộp lại trước khi lưu nháp. Request cũ trả `409`. Tải lại và lưu theo phiên bản mới thành công. Ca mở dòng chưa có bài nộp rồi sinh viên nộp lần đầu cũng được kiểm tra.
- [ ] Công bố theo request cũ hai lần, xen giữa là lần lưu nháp mới. Chỉ điểm sinh viên trên URL được cập nhật, nháp mới còn nguyên.
- [ ] Làm truy vấn người nhận hoặc ghi hàng đợi bị lỗi. Phiên điểm danh và tài liệu vẫn được lưu, theo từng ca riêng. Dữ liệu hàng đợi hợp lệ vẫn đi cùng giao dịch nghiệp vụ.
- [ ] Rời lớp rồi ghi danh lại trước khi worker xử lý. Chỉ thông báo của lần ghi danh hiện tại xuất hiện và đủ điều kiện gửi.
- [ ] Gỡ thành viên hoặc xóa tài liệu trước lúc worker có khóa làm email chi tiết bị hủy. Khi worker có khóa trước, hai thao tác phải được tuần tự hóa cho đến lúc SMTP trả về. Kiểm thử gửi mail dùng SMTP giả lập.
- [ ] Chạy Maven với JDK 21, bộ PostgreSQL 16 IT và diễn tập Flyway từ các phiên bản đã phát hành.

## 3. Tên tệp avatar công khai và lỗi đọc email

> [!DECISION]
> Avatar mới dùng UUID trong đường dẫn công khai. Header khi tải avatar công khai dùng tên trung tính theo định dạng ảnh, kể cả khi metadata còn tên gốc. URL đã lưu vẫn phục vụ ảnh đang gắn. Tệp riêng tiếp tục trả tên gốc.

Đặt truy vấn đọc chi tiết email dưới savepoint hiện có. Nếu PostgreSQL hủy truy vấn, worker rollback về savepoint, giữ các khóa đã lấy trước đó, ghi số lần thử và hẹn lần thử sau. Email hợp lệ kế tiếp tiếp tục được xử lý trong cùng lượt chạy.
