# UniClass — Build, Azure và rollback (Backend V4.2 + Android V2)

## 1. Kiểm thử trên máy tính Windows
Backend: giải nén vào thư mục riêng, JDK 21. Chạy `.\mvnw.cmd -B clean test` và `.\mvnw.cmd -B package`. Không dùng database thật để test. Android: mở ZIP V2 riêng bằng Android Studio, dùng SDK/Gradle theo repository (compileSdk 37, Gradle 9.5.0, JDK 21 theo CI); thiết lập SDK trong local.properties, không commit. Chạy `.\gradlew.bat testDebugUnitTest` và `.\gradlew.bat assembleDebug`. APK tại app/build/outputs/apk/debug/app-debug.apk. `gradlew.bat` trong ZIP dùng CRLF; .gitattributes quy định checkout CRLF.

## 2. Nhánh Git và CI
Backend V4.2 patch dựa trên V4.1 đã bàn giao; trên repo sạch nhánh fix/uniclass-full-bugfix-v2 chạy `git status`, `git log -1 --oneline`, `git apply --check <đường dẫn patch>`, rồi `git apply <patch>` nếu thành công. Xem diff, chạy test, stage có chọn lọc, commit, push lên nhánh đó. Không stage file .pem, .env, local.properties, keystore hoặc secret. Nếu patch conflict, dừng; không force. Android dùng ZIP V2 hoặc patch phù hợp với nguồn (xem README patch); tạo nhánh từ main mới nhất, kiểm tra xung đột, chạy CI Pull Request. Không merge main khi chưa có phê duyệt.

## 3. Test PostgreSQL và Admin
Dùng cấu hình PostgreSQL CI có sẵn của V4.1 (database dùng một lần, scheduler bị delay trong test). Xác nhận Flyway V1–V11 gồm 15 file; V4.2 không bổ sung migration, nhưng nếu máy chủ vẫn ở bản cũ thì V10/V11 vẫn chưa áp dụng. Không sửa checksum hoặc repair/baseline/clean. Kiểm thử quyền Admin, export và bảng điểm chính thức; kiểm tra nháp không xuất hiện.

## 4. Azure (không merge main, chỉ chuẩn bị source/image)
Trên VM hiện có thư mục ~/Uni-class-backend và worktree ~/UniClass-Backend-V4 tại commit cũ 5f8b755 theo log người dùng. Sau CI pass và commit được xác nhận, chỉ fetch và tạo worktree mới, không thay đổi production checkout:
```bash
cd ~/Uni-class-backend
git fetch origin
git log -1 --oneline origin/fix/uniclass-full-bugfix-v2
git worktree add --detach ~/UniClass-Backend-V4-2 origin/fix/uniclass-full-bugfix-v2
cd ~/UniClass-Backend-V4-2
free -h; df -h /; nproc
docker build --build-arg GIT_REVISION="$(git rev-parse HEAD)" -t "uniclass-backend:$(git rev-parse --short HEAD)" .
```
Build image không tự thay container, nhưng tiêu tốn tài nguyên. Không chạy `docker compose up` bằng file production ngay. VPS thực tế dùng project uni-class-backend với nhiều compose file và Web Admin proxy 80/443; phải đối chiếu compose config đang chạy và env riêng trước khi thay container. Ưu tiên staging với PostgreSQL, volume, JWT, SMTP test riêng, không dùng secret/DB Production. Ghi lại image ID đang chạy, commit, backup DB/volume, thử restore riêng. Nếu sau đó được phép cập nhật Production, dùng đúng quy trình preflight, backup, Flyway validate/migrate và health/revision check trong workflow hiện hành; cần operator xác nhận V10/V11 nếu chưa áp dụng. Không merge main để test vì CD có thể tự chạy migrate.

SMTP chi tiết: `NOTIFICATION_EMAIL_ENABLED=true` và `NOTIFICATION_DETAILED_EMAIL_ENABLED=true` chỉ với môi trường/tài khoản thử nghiệm được duyệt. Không tự bật cho Production; có thể áp dụng cho backlog đủ điều kiện.

## 5. Test Android USB
Dùng endpoint của Backend V4.2 đã chạy thật (staging ưu tiên). Chạy PowerShell trong Android V2:
```powershell
adb devices
.\gradlew.bat "-PUNICLASS_API_BASE_URL=https://<staging-host>/api/v1/" installDebug
adb shell monkey -p com.ppquang06.uniclassapp -c android.intent.category.LAUNCHER 1
```
Nếu chỉ tải code/image lên Azure mà chưa khởi động container mới, app vẫn kết nối Backend cũ. Khi thiếu `draftActionsSupported`, Android V2 khóa lưu nháp/công bố để bảo vệ điểm. Không bỏ guard để ép thử trên server cũ.

## 6. Rollback
Lưu image digest/ID, compose project và config, SHA, backup DB+uploads trước khi thay runtime. Rollback image/container theo runbook đã kiểm chứng; giữ nguyên migration additive nếu bản cũ tương thích. Android V2 khóa thao tác ghi điểm khi Backend rollback không còn capability, nhưng APK cũ không có guard; phải kiểm soát app cũ và khóa nghiệp vụ chấm khi cần. Không xóa V10/V11 hoặc restore đè DB có dữ liệu mới, không down -v. Nếu bắt buộc khôi phục database, dừng ghi, xác nhận mất dữ liệu, restore vào DB riêng rồi đối soát trước khi đổi kết nối. Kiểm thử lại login, Admin, điểm và thông báo. Không có thao tác Azure/Production nào đã thực hiện bởi mình.
