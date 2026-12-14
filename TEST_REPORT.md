# UniClass — Báo cáo rà soát Backend V4.2 / Android V2

## Nền source và phạm vi
- Android: ZIP UniClass_Android_Merged_Bugfix (main (3) + donor a842737 đã hợp nhất), tích hợp lại gradlew.bat CRLF và RepositoryOfflineCachingTest hotfix; các nhánh học kỳ/đăng ký/điểm danh của Android main được giữ nguyên.
- Backend: ZIP V4 cộng PATCH V4.1 đã áp dụng (nền V3 a0163c0, sửa CodeRabbit và cô lập CI). Không có quyền đọc trực tiếp repository mới hơn commit mà người dùng đã cung cấp. Không ghi đè trên GitHub/Azure.
- Rà soát danh sách lỗi, giữ nguyên các sửa V4.1 liên quan SMTP chi tiết, điểm nháp/snapshot và Flyway.

## Đối chiếu từng yêu cầu
| Hạng mục | Thay đổi trong source | Cần xác nhận |
|---|---|---|
| Đăng ký tài khoản | Ô ngành/khoa đã tồn tại trong XML; làm rõ trạng thái bắt buộc, nút thử lại nếu catalog không tải được, chỉ cho gửi OTP khi có đơn vị hợp lệ. Giữ academicUnitKey trong request và resend OTP. | Chưa tái hiện được trên điện thoại; lỗi cũ có thể do APK cũ hoặc danh mục API. Không bỏ xác thực Backend. |
| Nút sinh viên trước/sau | Bề rộng cố định 64dp, chữ ngắn và icon nhỏ, contentDescription đầy đủ. | Thiết bị nhỏ / font lớn. |
| Điểm 8.5/8,5 | Digits nhận cả dấu chấm/phẩy; chuẩn hoá và parse locale-independent, giới hạn 0–10. | IME thật, request đến Backend. |
| Hai nút lưu nháp/công bố | Hai nút 56dp, chiều cao điều chỉnh cùng công thức fontScale, chữ 12sp, không all-caps, cùng trọng số và inset. | Đo layout ở 320dp, 360dp, font 1–2. |
| ANNOUNCEMENT lẫn tài liệu | Backend loại hai loại thông báo khỏi materials; Android lọc phòng vệ ở cả hai vai trò. Thông báo vẫn ở danh sách announcements. | REST /classes/{id}, UI và Admin. |
| Excel và các loại tệp | Thêm XLS/XLSX, PPT/PPTX, TXT; tách lựa chọn định dạng riêng cho Word/Excel/PPT/nén/ảnh; MIME cụ thể khi gọi OpenDocument, kiểm tra MIME kết quả. Backend V4.1 đã hỗ trợ các định dạng này, không nới chính sách upload. | SAF/Drive có quyền quyết định giao diện; có thể vẫn hiển thị tệp khác bị vô hiệu hóa. Không cam kết ẩn tất cả bằng SAF. |
| Đường dẫn API hiển thị | URL upload lưu trong trường private uploadedUrl, chỉ hiển thị tên; có nút bỏ tệp/nhập liên kết; giữ trạng thái khi xoay. Áp dụng cho tài liệu và đề bài. | Upload thành công/thất bại, thay tệp, xoay màn hình. |
| Tên gốc | Giữ tên chọn trên app; giữ nguyên metadata và Content-Disposition V4.1. | Tệp đã lưu trước migration có thể không khôi phục tên gốc. |
| Đọc/chưa đọc | Sửa nhãn bị đảo; giữ overlay đến lúc feed xác nhận; nối tiếp mutation cùng id, không để fallback summary ghi đè feed đã thành công; trạng thái durable do server quyết định, legacy lưu cục bộ theo tài khoản. | Test 3 mục, mark all, polling, đổi tài khoản, offline, restart; không coi 3 mục tổng đồng nghĩa 3 chưa đọc. |
| Email chi tiết | Giữ V4.1 opt-in riêng NOTIFICATION_EMAIL_ENABLED và NOTIFICATION_DETAILED_EMAIL_ENABLED, nội dung theo sự kiện, không gửi điểm/nhận xét qua SMTP. | Phải bật trên staging và kiểm tra tài khoản thử nghiệm; chưa gửi Gmail thật. |
| Thống kê | Hạ font xuống 16sp; không hiển thị 100% khi chưa có dữ liệu, không mặc định 15 buổi; cảnh báo lấy tổng buổi dự kiến cả khóa, tỷ lệ vắng dùng cùng mẫu số; giữ Backend V4.1 tính lịch định kỳ, nghỉ/bù và số buổi đã đóng. | Lịch 0 buổi, 2 buổi/tuần, nghỉ/bù, nhiều loại môn. |
| Chi tiết lớp | Giữ 5 tab Thông báo mặc định, Bài tập, Tài liệu, Lịch định kỳ, Thay đổi lịch; Thành viên/Thống kê/Điểm danh giữ nguyên. | Test điều hướng, xoay màn hình. |
| Lưu nháp | Giữ V4.1 semantics explicit action, nháp/snapshot ở Backend. Thêm getter draftActionsSupported vào API danh sách bài nộp. Android mới tải API lại và khóa cả hai thao tác ghi điểm nếu thiếu cờ hoặc lỗi tải, tránh Backend cũ công bố nháp. | Cần cặp Backend V4.2 + Android V2. Kiểm thử ghi nháp, công bố, nộp lại, Admin, email, tiến độ. |
| Thông báo giảng viên | Giữ lọc GRADE ở danh sách và badge. | Test tài khoản giảng viên. |

## Kiểm thử thực hiện trong môi trường này
- JDK 21 JavacTask.parse: 199 Java app/src (Java 11), 249 Java Backend src (Java 21), 0 lỗi cú pháp; đây không phải biên dịch type-check đầy đủ.
- GradeScoreParser: biên dịch và chạy harness Java thực tế, 15/15 ca PASS (8.5, 8,5, 0, 10, whitespace, 10.1, âm, NaN, chuỗi không hợp lệ).
- 226 XML Android app/src parse hợp lệ; kiểm tra ID ViewBinding bổ sung đúng layout. Không tương đương Android AAPT/kiểm thử layout.
- 15/15 migration SQL hiện có giữ nguyên nội dung byte-for-byte so với V4.1, không có migration mới. Không kết nối DB Production.
- Mở rộng test hồi quy JUnit Android (parser, lọc tài liệu, cờ grading); mở rộng ClassServiceTest và NotificationDeliveryPostgresIT. Hotfix Unit Test stub đã gộp. Các JUnit mới chưa thực thi đầy đủ.
- Maven bị UnknownHostException repo.maven.apache.org; Gradle bị UnknownHostException services.gradle.org. Vì vậy chưa xác nhận build APK/JAR, PostgreSQL IT, UI runtime, Admin runtime, Azure, SMTP. Không dùng log cũ để khẳng định kết quả mới.

## Tiêu chí nghiệm thu trước release
1. Backend chạy Maven test và PostgreSQL IT trên CI, Docker build, kiểm thử upgrade từ schema đang triển khai. Admin lớp/thành viên/học kỳ/export/điểm danh/bảng điểm: không thấy nháp.
2. Android chạy testDebugUnitTest và assembleDebug, cài USB; login/đăng ký với cả hai vai trò và OTP test.
3. Lớp 30 buổi (2 buổi/tuần x 15 tuần), chưa điểm danh: tiến độ 0%, tỷ lệ —; 1 buổi đã đóng: tiến độ ~3%; nghỉ/học bù điều chỉnh lịch; không dùng ngưỡng cảnh báo để tự kết luận mất quyền thi.
4. Chấm 8.5 hoặc 8,5; lưu nháp, mở lại, sinh viên/Admin không thấy điểm mới; công bố thì điểm và tiến độ thay đổi; thử nộp lại trước khi công bố nháp cũ.
5. Tài liệu PDF/Word/Excel/PPT/TXT/ZIP/ảnh, tên tiếng Việt, file 25MB giới hạn hiện hành, link tách biệt. Không xuất hiện ANNOUNCEMENT trong tab tài liệu.
6. 3 thông báo có trạng thái khác nhau: tổng là 3 và chưa đọc đúng theo dữ liệu; đọc tất cả -> 0 chưa đọc; refresh, mở lại; đọc lại/đánh dấu chưa đọc; lỗi mạng có thông báo đồng bộ thất bại; kiểm tra tài khoản khác.
7. Kiểm tra 5 tab, default Thông báo, các nút quản lý hiện có và màn hình nhỏ; xác nhận SMTP chi tiết từng event bằng người nhận test.

**Kết luận:** bản nguồn đã chỉnh, chưa được xác nhận đủ điều kiện release. Không deploy Azure, không thay đổi Production, không push GitHub.
