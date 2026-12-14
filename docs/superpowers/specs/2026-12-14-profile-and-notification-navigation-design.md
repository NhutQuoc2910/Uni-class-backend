# Hồ sơ cá nhân và điều hướng thông báo trên Android

> [!DECISION]
> Bỏ header “THÔNG TIN ĐỊNH DANH & HỌC VỤ” trong form chỉnh sửa hồ sơ sinh viên. Khoa/Bộ môn của giảng viên do luồng đăng ký gán và API tự sửa hồ sơ coi đây là dữ liệu chỉ đọc. Bỏ thao tác mở chi tiết thẻ giảng viên.

## Hồ sơ cá nhân

- **Sinh viên.** Trong tab Cá nhân, “Chỉnh sửa hồ sơ” hiển thị tiêu đề hộp thoại và các ô họ tên, số điện thoại. Bỏ header phụ đang đứng sau hai ô này.
- **Giảng viên.** Bỏ trường chọn Khoa/Bộ môn trong form và bỏ trường tương ứng khỏi dữ liệu Android gửi khi lưu. Tab Cá nhân hiển thị đơn vị đã gán. Họ tên, số điện thoại, học vị, học hàm và chức vụ được cập nhật qua form hiện có.
- **API.** `PUT /api/v1/users/me` bỏ qua giá trị `faculty` do client cũ gửi và xử lý các trường có thể sửa trong cùng yêu cầu. Luồng đăng ký tiếp tục lấy Khoa/Bộ môn từ danh mục và gán trên server.
- **Thẻ giảng viên.** Bỏ dòng mời xem chi tiết và hành động mở hộp thoại khi bấm thẻ. Thông tin tóm tắt và nút đổi ảnh đại diện nằm trên tab Cá nhân.

## Điều hướng theo nội dung thông báo

| Phương án | Ưu điểm | Đánh đổi |
|---|---|---|
| Điều hướng theo nhóm hiển thị | Ít thay đổi ở Android | Nhóm khẩn gồm điểm danh, bài sắp hết hạn và thông báo lớp. Nhóm này chưa đủ để xác định màn hình hoặc đối tượng cụ thể. |
| Điều hướng theo loại đối tượng và ID từ backend | Mở đúng bài, phiên hay lớp. Hai cách mở trên Android dùng cùng một quy tắc. | Cần bổ sung hợp đồng phản hồi trên Spring và Retrofit, đồng thời xử lý dữ liệu cũ thiếu ID. |

> [!DECISION]
> Dùng phương án thứ hai. `GET /api/v1/notifications` bổ sung `target` tùy chọn gồm `type`, `classId` và `itemId` khi màn hình đích cần ID đối tượng. `id` của thông báo tiếp tục phục vụ nhận diện và trạng thái đọc. `category` tiếp tục phục vụ bộ lọc và cách hiển thị.

| Nội dung | Màn hình đích |
|---|---|
| Bài tập mới hoặc nhắc hạn | Sinh viên mở chi tiết đúng bài. Giảng viên mở danh sách bài nộp của đúng bài. |
| Điểm đã công bố | Sinh viên mở chi tiết bài tập chứa điểm và nhận xét. Backend gửi ID bài tập. Quy tắc hiển thị điểm đã công bố áp dụng như hiện tại. |
| Bài nộp mới | Giảng viên mở danh sách bài nộp của bài tập liên quan. |
| Phiên điểm danh đang mở | Mở màn hình điểm danh đúng vai trò theo ID phiên. Sinh viên thấy phiên GPS tương ứng và tự quyết định điểm danh. |
| Tài liệu hoặc thông báo lớp, kể cả thông báo khẩn | Mở chi tiết đúng lớp, chọn mục Tài liệu hoặc Thông báo và đưa mục tương ứng vào vùng hiển thị khi dữ liệu tải xong. |
| Đổi lịch hoặc nghỉ học | Mở lịch học theo vai trò và đưa thay đổi lịch tương ứng vào vùng hiển thị khi tìm thấy bản ghi. |
| Thêm sinh viên vào lớp | Mở chi tiết lớp được ghi trong thông báo. |
| Mục cũ thiếu ID đối tượng, mục đã bị gỡ hoặc loại chưa hỗ trợ | Dùng màn hình cùng loại hoặc chi tiết lớp khi còn đủ ID và quyền. Nếu thiếu thông tin để điều hướng, giữ người dùng ở tab Thông báo và báo nội dung hiện không mở được. |

```review-flow
Tạo thông báo | Backend dùng ID lớp và tham chiếu sẵn có để dựng đích đến.
Mở thông báo | Android nhận mục từ danh sách hoặc tra lại ID của thông báo hệ thống theo phiên hiện tại.
Kiểm tra đích | Kiểm tra loại, ID và vai trò. API đích tiếp tục kiểm tra quyền truy cập lớp và tài nguyên.
Hiển thị | Dùng màn hình và ViewModel hiện có để tải đúng nội dung, sau đó quay lại được danh sách thông báo.
Thiếu dữ liệu | Dùng đích dự phòng xác định được hoặc hiển thị trạng thái nội dung không còn khả dụng.
```

Backend dùng `class_id` và tham chiếu nghiệp vụ trong `legacy_id` để dựng đích cho các bản ghi hiện có. Với sự kiện mới về lịch và bài nộp, ghi thêm tham chiếu có tiền tố riêng vào trường hiện có. Các thông báo tổng hợp trực tiếp nhận đích từ đối tượng nguồn. Khi hợp nhất sự kiện lưu trữ với dữ liệu trực tiếp cho điểm, điểm danh và nhắc hạn, dùng đích từ đối tượng nguồn cùng ID thông báo lưu trữ.

> [!RISK]
> Một số thông báo lịch và bài nộp đã lưu thiếu tham chiếu đối tượng. Những mục này chỉ mở được màn hình gần nhất có thể xác định, thường là chi tiết lớp. Hành động từ thanh hệ thống tra lại thông báo bằng phiên hiện tại để tránh mở nhầm nội dung khi đổi tài khoản hoặc khi quyền đã thay đổi.

## Tiêu chí nghiệm thu

- [ ] Mở form sinh viên từ tab Cá nhân và xác nhận header phụ đã được bỏ. Lưu họ tên, số điện thoại thành công.
- [ ] Mở form giảng viên và xác nhận Khoa/Bộ môn chỉ xuất hiện dưới dạng thông tin trên tab Cá nhân. Gửi `faculty` bằng payload client cũ cùng một trường hợp lệ và xác nhận server giữ Khoa/Bộ môn đã gán, đồng thời lưu trường hợp lệ.
- [ ] Bấm phần tóm tắt của thẻ giảng viên và xác nhận hộp thoại chi tiết đã được bỏ. Bấm ảnh đại diện để xác nhận mở được trình chọn ảnh.
- [ ] Với cả sinh viên và giảng viên, bấm từng loại thông báo trong bảng và xác nhận ứng dụng mở đúng màn hình, đúng ID và quay lại được tab Thông báo. Kiểm tra bài tập/nhắc hạn, điểm, bài nộp, điểm danh, tài liệu và thông báo lớp, lịch học, ghi danh.
- [ ] Kiểm tra dữ liệu thông báo tổng hợp trực tiếp, sự kiện đã lưu và sự kiện đã hợp nhất. Xác nhận trạng thái đọc và quy tắc giới hạn nội dung điểm hoạt động khi payload có thêm đích đến.
- [ ] Bấm thông báo trên thanh hệ thống khi app đang mở và khi app cần khởi động lại. Xác nhận điều hướng đúng vai trò và chỉ xử lý một lần. Thử thông báo cũ, ID sai, tài nguyên đã bị gỡ và đổi tài khoản.
- [ ] Chạy bộ kiểm thử Spring bằng Maven Wrapper và bộ kiểm thử cùng build Android debug bằng Gradle trên JDK 21. Kiểm tra hai luồng bấm thông báo trên thiết bị hoặc emulator khi có môi trường.
