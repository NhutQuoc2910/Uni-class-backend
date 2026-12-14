# Xóa dữ liệu trên Web Admin Uni-Class

Ngày 14/12/2026 · Đã được chủ dự án duyệt

## Quyền và cách thao tác

> [!DECISION]
> Admin được xóa học kỳ, lớp, tài khoản sinh viên và giảng viên, bài tập, học liệu và thông báo lớp. Không cần lưu trữ trước, chốt phiên điểm danh hoặc dọn dữ liệu phụ thuộc. Khi xóa giảng viên, giữ các lớp và chuyển sang **Chưa phân công**.

Nút **Xóa** có trên màn hình quản lý hoặc chi tiết hiện có của từng loại dữ liệu, kể cả bản ghi đã lưu trữ. Dùng hộp xác nhận hiện có, ghi tên đối tượng và dữ liệu sẽ mất. Bấm **Hủy** không gửi yêu cầu. Khi thành công, đóng hộp xác nhận, rời trang chi tiết đã xóa và làm mới danh sách, kết quả tìm nhanh, báo cáo và nhật ký liên quan. Các tài khoản quản trị tiếp tục thuộc phạm vi vận hành. Thông báo được xóa trong mục học vụ gồm thông báo thường và thông báo khẩn của lớp.

```review-flow
Chọn đối tượng | Admin mở thao tác Xóa ngay trên màn hình đang quản lý.
Xác nhận | Web hiển thị tên đối tượng và cho biết dữ liệu nào sẽ mất.
Ghi giao dịch | Backend kiểm tra quyền admin, khóa dữ liệu liên quan, xử lý liên kết và ghi nhật ký.
Cập nhật màn hình | Web tải lại dữ liệu. Nếu mất phản hồi, kiểm tra lại trạng thái trước khi báo kết quả.
```

## Dữ liệu bị ảnh hưởng

| Đối tượng | Dữ liệu bị xóa | Kết quả cần kiểm tra |
|---|---|---|
| Học kỳ | Học kỳ và toàn bộ lớp thuộc kỳ đó, theo quy tắc xóa lớp bên dưới. | Học kỳ và các lớp biến mất khỏi danh sách và báo cáo. Các kỳ khác giữ nguyên dữ liệu. |
| Lớp | Lớp, thành viên, lịch định kỳ và ngoại lệ, phiên và bản ghi điểm danh, bài tập kèm bài nộp và điểm, học liệu, thông báo lớp và thông báo phát sinh từ lớp. | Tài khoản của sinh viên và giảng viên vẫn dùng được ở các lớp khác. Xóa được cả lớp có phiên điểm danh đang mở. |
| Tài khoản giảng viên | Tài khoản, dữ liệu xác thực và thông báo cá nhân của tài khoản. | Lớp, thành viên, lịch, bài tập, bài nộp, điểm, học liệu, thông báo lớp và kết quả điểm danh được giữ. Lớp hiển thị **Chưa phân công** ngay sau khi xóa. |
| Tài khoản sinh viên | Tài khoản, dữ liệu xác thực, thông báo cá nhân, bản ghi thành viên, bài nộp, điểm và kết quả điểm danh của sinh viên đó. | Lớp và dữ liệu của các sinh viên khác vẫn còn. Sĩ số và báo cáo phản ánh dữ liệu còn lại. |
| Bài tập | Bài tập, bài nộp, điểm nháp, điểm đã công bố và thông báo liên quan. | Các bài tập khác và dữ liệu khác của lớp vẫn còn. |
| Học liệu hoặc thông báo lớp | Bản ghi được chọn và thông báo phát sinh từ bản ghi đó. | Các học liệu và thông báo khác vẫn còn. |

| Cách xử lý lớp của giảng viên bị xóa | Đánh đổi |
|---|---|
| **Giữ lớp, bỏ phân công** | Sinh viên tiếp tục xem dữ liệu học tập. Backend và Web Admin hỗ trợ trường hợp lớp chưa có giảng viên. Admin có thể phân công người mới. |
| Xóa các lớp đang phụ trách | Giữ quy tắc mỗi lớp phải có giảng viên, đồng thời làm mất dữ liệu của cả lớp khi xóa một tài khoản. |

Lớp chưa phân công giữ trạng thái hoạt động hoặc lưu trữ trước đó. Quyền của sinh viên và các mốc thời gian đang có tiếp tục được áp dụng. Phiên điểm danh đang mở kết thúc theo quy tắc hiện hành. Admin có thể phân công giảng viên đang hoạt động bằng luồng sửa lớp. Nếu lớp đã lưu trữ, dùng luồng khôi phục có chọn giảng viên. API dùng chung với Android giữ định dạng hiện tại của tên giảng viên và trả tên hiển thị phù hợp với trạng thái chưa phân công.

## API và tính nhất quán

| Route sau `/api/v1/admin` | Cách xử lý |
|---|---|
| `DELETE /classes/{id}` | Mở rộng endpoint hiện có. Giữ mã yêu cầu và cơ chế kiểm tra lại kết quả của thao tác xóa lớp. |
| `DELETE /semesters/{id}` | Mở rộng endpoint hiện có để xóa các lớp thuộc kỳ. |
| `DELETE /users/{id}` | Xóa tài khoản sinh viên hoặc giảng viên theo bảng trên. |
| `DELETE /academics/assignments/{id}` | Xóa bài tập của lớp bất kể trạng thái lớp hoặc bài nộp. |
| `DELETE /academics/materials/{id}` | Xóa học liệu, thông báo thường hoặc thông báo khẩn dựa trên loại của bản ghi. |

Mọi route dùng kiểm tra `ROLE_ADMIN` hiện có. Dùng định dạng phản hồi hiện hành và mã tài nguyên tương ứng khi trả `404`. Gọi lại một thao tác đã thành công không tạo thêm nhật ký hoặc xóa nhầm tài nguyên khác.

- Cập nhật khóa ngoại để lớp có thể có `lecturer_id = NULL`. Rà truy vấn, phản hồi API, báo cáo, tìm kiếm nhanh và form phân công để lớp chưa phân công vẫn được tìm thấy và mở bình thường. Khi cần giữ tệp đính kèm của lớp, thông tin chủ tải lên có thể để trống sau khi xóa tài khoản. Quyền tải tệp theo bản ghi đang tham chiếu.
- Dùng xóa dây chuyền cho dữ liệu thuộc riêng một đối tượng và xử lý các tham chiếu còn lại trong cùng giao dịch. Khóa bản ghi theo thứ tự nhất quán với luồng tạo lớp, phân công, ghi danh, nộp bài và điểm danh. Kiểm tra cuộc đua giữa thao tác xóa và thao tác ghi dữ liệu mới.
- Dọn thông báo đang hiển thị hoặc chờ gửi theo lớp, nguồn hoặc người nhận được xóa. Nếu tạo lại tài khoản bằng cùng email, tài khoản mới không nhận thông báo của tài khoản cũ. Tệp vẫn được tham chiếu phải tiếp tục tải được. Với tệp mất tham chiếu cuối cùng, API tải phải thu hồi quyền qua tài nguyên đã xóa. Việc thu gom dung lượng trên đĩa dùng quy trình kho tệp riêng.
- Ghi audit trong cùng giao dịch với thao tác xóa. Giữ ID tác nhân, ID tài nguyên, loại thao tác và thời điểm. Nếu sang trạng thái chưa phân công, ghi nhận thay đổi phân công phục vụ tra cứu. Thao tác rollback và thao tác lặp không tạo thêm audit thành công.

> [!RISK]
> Xóa một học kỳ hoặc lớp có thể làm mất cả dữ liệu đã công bố. Hộp xác nhận nêu rõ phạm vi. Nếu lỗi xảy ra giữa chừng, giao dịch phải giữ nguyên dữ liệu và nhật ký như trước khi xóa.

## Tiêu chí nghiệm thu

- [ ] Xóa được kỳ có cả lớp đang hoạt động và lớp đã lưu trữ. Xóa được lớp chứa phiên đang mở, thành viên, lịch, bài tập đã chấm, học liệu và hai loại thông báo.
- [ ] Xóa giảng viên đang phụ trách nhiều lớp. Các lớp còn nguyên dữ liệu, mở được từ Web Admin và Android và phân công được người mới. Token của tài khoản cũ mất quyền truy cập.
- [ ] Xóa sinh viên đang thuộc nhiều lớp và có bài nộp, điểm hoặc điểm danh. Chỉ phần dữ liệu của sinh viên đó biến mất.
- [ ] Xóa riêng bài tập, học liệu, thông báo thường và thông báo khẩn. Kiểm tra dữ liệu phụ thuộc, thông báo chờ gửi, quyền tải tệp và tệp dùng chung còn tham chiếu.
- [ ] Từ chối tài khoản ngoài admin. Kiểm tra xóa lặp, mất phản hồi, rollback, thao tác đồng thời và nhật ký quản trị.
- [ ] Các hộp xác nhận trên Web Admin nêu đúng hậu quả. Kiểm tra trạng thái **Chưa phân công**, tải lại danh sách và báo cáo, backend trên PostgreSQL 16 và build Web Admin.
