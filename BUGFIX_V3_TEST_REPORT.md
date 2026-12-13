# UniClass Backend V3 — báo cáo hợp nhất và kiểm thử

**Nền:** ZIP `UniClass_Backend_Latest_a0163c0.zip` (main a0163c0). Bản V2 đã BUILD SUCCESS trên máy người dùng nhưng không phải kết quả test V3.

## Hợp nhất
- So sánh nội dung ba phiên bản, chuẩn hóa CRLF/LF chỉ khi đối chiếu; giữ line endings gốc của main trong các tệp hiện có.
- ClassController, AddClassStudentRequest và UserRepository dùng nguyên bản main. Thông báo ghi danh đặt trong ClassRosterService; giữ quy trình yêu cầu Admin, phân quyền, sĩ số, roster lock và các API mới.
- AssignmentService giữ class-level lock và tích hợp grade_drafts. ClassService giữ constructor, overload getClasses theo học kỳ; ghép thống kê và thông báo tài liệu. LecturerFlowServiceTest giữ các test mới của main, điều chỉnh fixture thống kê. AttendanceService, ScheduleService, StorageAccessPostgresIT hợp nhất phần thay đổi không xung đột.
- Các route `/api/v1/semesters`, `/api/v1/classes/open`, `/api/v1/classes/{classId}/enroll`, `/api/v1/classes/{classId}/leave`, `/api/v1/classes/leave-requests/{id}/cancel` có trong source main và được giữ nguyên. Chưa kiểm thử runtime Android/Admin. Không đổi source Android lần này.

## Kết quả thực tế
| Hạng mục | Kết quả |
|---|---|
| JDK parser Java 21, toàn bộ src/main + src/test (248 file) | PASS, 0 lỗi cú pháp |
| Bash syntax deployment regression | PASS |
| Git diff whitespace (CRLF được coi là EOL) | PASS |
| 13 migration gốc | So sánh byte PASS |
| Kiểm tra PATCH trên ZIP nền sạch, so sánh nội dung sau apply | PASS |
| Maven clean test | BLOCKED: UnknownHostException repo.maven.apache.org trước compile |
| Deployment regression | 10 ca PASS; dừng do thiếu Docker |
| PostgreSQL 16 integration / Flyway V10 rehearsal / Docker build | Chưa chạy |
| Android / Web Admin / SMTP thực | Chưa chạy |

Test được giữ/bổ sung: StorageControllerTest ASCII/Unicode, LecturerFlowServiceTest thống kê lịch (nghỉ/bù, chưa điểm danh), NotificationDeliveryPostgresIT lưu nháp tách điểm thật và email điểm có tên sinh viên/lớp/bài tập nhưng không lộ điểm/nhận xét. Rehearsal nâng cấp từ V1–V6 qua V7–V9_2 rồi V10 thật, kiểm tra validate-only không thay đổi schema, migrate idempotent và quyền uniclass_app. Chỉ xác minh cú pháp tại môi trường này, không tuyên bố test mới PASS.

## Lệnh Windows (repository UniClass-Backend-Work, nhánh fix/uniclass-full-bugfix-v2)
Đảm bảo HEAD là a0163c0 và working tree sạch. Đặt PATCH cạnh thư mục repo.
```powershell
$patch = Join-Path (Split-Path (Get-Location).Path -Parent) 'UniClass_Backend_Bugfix_v3.patch'
git status
git log -1 --oneline
git -c core.whitespace=cr-at-eol apply --check "$patch"
# Chỉ chạy khi lệnh trên không báo lỗi:
git -c core.whitespace=cr-at-eol apply "$patch"
git status --short
git -c core.whitespace=cr-at-eol diff --check
.\mvnw.cmd -B clean test
.\mvnw.cmd -B package
```
Nếu lỗi apply, dừng và gửi log; không dùng force, reject hay ghi đè ZIP. Chỉ sau BUILD SUCCESS mới stage source và commit/push nhánh mới. Xem lại staged diff và chắc chắn không có secret. Tạo Draft Pull Request vào main để chạy CI; không merge.

## Azure và migration
CI hiện chạy Maven, regression script, PostgreSQL 16 IT trên database disposable và Docker build. Deploy job chỉ chạy trên main push/workflow_dispatch. **Workflow a0163c0 sử dụng `FLYWAY_DEPLOY_MODE="migrate"`, không còn validate-only như bản nền cũ.** Merge main có thể tự áp dụng V10 lên Production nếu CI pass. Không merge main hoặc chạy workflow thủ công trên main để test. Staging cần project/container/port/volume/database/credentials tách biệt và SMTP test/disabled. Không đổi database Production. Cần backup, xác minh lịch sử Flyway, kiểm thử restore, migration và rollback trước release. V10 là migration cộng thêm bảng/cột; rollback image không đồng nghĩa rollback schema; không xóa bảng nháp hay chạy Flyway clean/repair để lùi phiên bản.
