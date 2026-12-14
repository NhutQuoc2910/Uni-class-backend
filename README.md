# Uni-Class Backend

Spring Boot phục vụ Android và Web Admin. Dịch vụ xử lý đăng nhập JWT, phân quyền sinh viên/giảng viên/admin, OTP email, lớp và lịch học, tài liệu, bài tập, thông báo trong ứng dụng và điểm danh. REST dùng tiền tố `/api/v1`. STOMP qua WebSocket tại `/ws` cập nhật kết quả điểm danh.

## Công nghệ và cấu hình

- JDK 21, Spring Boot 3.3.4, Maven Wrapper, Spring Security và JPA.
- PostgreSQL 16 tự quản. Flyway dùng `uniclass_migrator` để áp dụng SQL trong [db/migration](src/main/resources/db/migration). Spring kết nối bằng `uniclass_app` và kiểm tra schema với `ddl-auto: validate` trong profile `self-hosted`.
- Spring nhận tệp qua `POST /api/v1/storage/upload`, lưu metadata vào PostgreSQL và ghi nội dung vào volume tại `/app/uploads`. Tệp riêng tư tải qua API theo quyền trên tài nguyên liên quan.
- SMTP phục vụ OTP email. Danh sách thông báo tải qua API `GET /api/v1/notifications`. Khi app đang kết nối, Spring gửi sự kiện mới tới đích STOMP riêng `/user/queue/notifications`. App tải lại danh sách qua API khi mở lại. Các bước dựng demo dùng PostgreSQL và kho tệp cục bộ.

## Dựng trên máy sạch

Chuẩn bị Docker với Compose v2. Nếu cần chạy Maven trực tiếp, cài JDK 21. Chạy các lệnh từ thư mục backend với cổng 18088 còn trống.

Tạo tệp môi trường riêng với quyền đọc `0600`, ví dụ `~/.config/uniclass/backend-demo.env`. Đặt bí mật riêng cho lần dựng. Trong bảng, tên biến là khóa trong tệp môi trường.

| Biến | Giá trị cần đặt |
|---|---|
| `POSTGRES_ADMIN_PASSWORD`, `DB_MIGRATION_PASSWORD`, `DB_PASSWORD` | Ba mật khẩu riêng cho quản trị DB, Flyway và ứng dụng. |
| `JWT_SECRET`, `OTP_HMAC_SECRET` | Hai chuỗi ngẫu nhiên độc lập. Có thể tạo mỗi chuỗi bằng `openssl rand -hex 32`. |
| `DEMO_ADMIN_PASSWORD` | Mật khẩu khởi tạo `admin@uit.edu.vn` khi DB trống. |
| `SEED_DEMO_DATA`, `DEMO_ACCOUNT_PASSWORD` | Đặt `SEED_DEMO_DATA=true` để tạo lớp và tài khoản mẫu trên DB thử mới. Đặt mật khẩu cho `lecturer@uit.edu.vn` và `student1@uit.edu.vn` đến `student3@uit.edu.vn`. |
| `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD` | Cấu hình khi cần gửi OTP qua email. |
| `STORAGE_TRUSTED_ORIGINS` | Origin HTTPS được backend tin cậy khi chuẩn hóa URL tệp tuyệt đối trên môi trường triển khai. |


Nếu volume đã chứa dữ liệu từ bản điểm danh QR, thực hiện mục **Chuyển từ QR sang điểm danh theo lịch** bên dưới trước khi chạy khối lệnh.

Chạy khối Bash dưới đây sau khi tạo tệp môi trường. Nó dùng project, database, volume, mạng và container riêng cho demo. Flyway phải chạy thành công thì backend demo mới được khởi động.

```bash
bash <<'DEMO'
set -euo pipefail
demo_env="$HOME/.config/uniclass/backend-demo.env"
export POSTGRES_DB=uniclass_demo
export UNICLASS_EDGE_NETWORK=uniclass-backend-demo-edge
export PORT=8080

demo_override=$(mktemp)
trap 'rm -f "$demo_override"' EXIT
cat > "$demo_override" <<'COMPOSE'
services:
  edulens-backend:
    container_name: uniclass-backend-demo-api
    ports: !override
      - "127.0.0.1:18088:8080"
COMPOSE

demo_compose() {
  docker compose --env-file "$demo_env" -p uni-class-backend-demo \
    -f docker-compose.yml -f "$demo_override" "$@"
}
demo_compose config --quiet
demo_compose up -d --wait postgres
demo_compose run --rm -T --no-deps migrate migrate </dev/null
demo_compose up -d --no-deps --build edulens-backend
DEMO
```

Mở API ở `http://127.0.0.1:18088/v3/api-docs`. Để dừng demo, chạy lại khối trên với bốn dòng gọi `demo_compose` được thay bằng `demo_compose down`. Volume demo được giữ để dùng lại.

Kiểm tra tài liệu API tại `http://127.0.0.1:18088/swagger-ui.html` hoặc `http://127.0.0.1:18088/v3/api-docs`. Đăng nhập bằng Postman với `POST /api/v1/auth/login`, JSON có trường `identifier` và `password`. Dùng `data.accessToken` làm Bearer Token cho các API cần xác thực. Có thể minh họa `GET /api/v1/classes` bằng tài khoản sinh viên và `GET /api/v1/admin/overview` bằng tài khoản admin.

Chạy Web Admin hoặc build Android trỏ về backend này theo README của từng repo. Khi Web Admin chạy Nginx trong Docker, cấu hình Web Admin vào mạng demo `uniclass-backend-demo-edge`.

## Phát triển

- `./mvnw -B test` chạy test thông thường. Job PostgreSQL trong [workflow CI/CD](.github/workflows/ci-cd.yml) dùng thêm `compose.postgres-test.yml` và `./mvnw -B '-Dtest=*PostgresIT' test` trên database thử.
- `./mvnw spring-boot:run` chạy trực tiếp bằng JDK 21, mặc định ở cổng 8081. Dùng profile `self-hosted` và trỏ datasource vào PostgreSQL đã chạy Flyway. Migration V5 tạo danh mục ngành/khoa và bộ đếm dùng khi đăng ký.
- Controller, service, repository và entity nằm dưới [src/main/java/vn/edu/uit/edulens](src/main/java/vn/edu/uit/edulens). Cấu hình ứng dụng nằm trong [src/main/resources](src/main/resources).

## Triển khai lên VPS

CD dùng project `uni-class-backend` và tệp `$HOME/.config/uniclass/backend-self-hosted.env`. [Workflow CI/CD](.github/workflows/ci-cd.yml) xác minh cấu hình, volume, Flyway và HTTPS. CI bổ sung `compose.postgres-test.yml` để Maven truy cập PostgreSQL thử qua localhost.

### Phát hành quản trị dữ liệu nghiệp vụ (V13)

Trong cửa sổ phát hành đã duyệt, áp dụng V13 bằng Flyway, xác nhận `validate` và `info`, rồi cập nhật Backend trước Web Admin. Web Admin mới dùng V13 để cấp và lưu trữ tài khoản, quản lý danh mục và đọc nhật ký. Tài khoản do admin cấp có thể đăng nhập Android bằng Gmail và mật khẩu đã cấp. Tự đăng ký và đặt lại mật khẩu tiếp tục dùng OTP.

Kiểm tra một trang quản trị và APK sau khi cập nhật. Backend mới trả `403` cho thao tác chốt phiên điểm danh từ tab Admin cũ. Giảng viên phụ trách vẫn chốt sớm được và job tiếp tục tự chốt phiên đến hạn.

Khi cần quay lui riêng giao diện, giữ Backend và V13 đang chạy rồi chuyển Web Admin về bản trước. Đối chiếu dữ liệu mới tạo và nhật ký trước khi mở lại thao tác ghi. Nếu Backend đã ghi dữ liệu mới, sửa tiếp trên bản hiểu V13 để giữ các thay đổi. Chỉ khôi phục đồng bộ PostgreSQL, uploads và image khi cần phục hồi từ bản sao lưu.

### Phát hành học kỳ và ghi danh công khai (V9–V9.2)

Đối chiếu SHA Backend, Web Admin và APK đã nghiệm thu trước khi mở cửa sổ bảo trì. Giữ nguyên `V7` và `V8` của thông báo đã được ghi nhận trên VPS. Triển khai Backend thông báo với `V8.1` trước, sau đó là Backend học kỳ với `V9–V9.2`, rồi cập nhật Web Admin và APK. Bản `main` dùng cho đợt học kỳ phải chứa cả tiến trình xử lý thông báo từ PR #11. Workflow của bản phát hành dùng `FLYWAY_DEPLOY_MODE=migrate` trước khi thay container Backend. Kỳ được backfill có trạng thái cần xác nhận lịch. Admin xem lại các kỳ này trước khi bật tự lưu trữ.

1. Chặn các thao tác ghi và đợi yêu cầu đang xử lý hoàn tất. Sao lưu PostgreSQL và volume uploads ở cùng một mốc, ghi lại SHA và image đang chạy, rồi xác minh bản sao có thể khôi phục.
2. Hợp nhất Backend trong cửa sổ đã duyệt. Theo dõi bước Flyway và readiness của [workflow Backend](.github/workflows/ci-cd.yml). Khi cần chạy lại, dùng `workflow_dispatch` trên `main` sau khi xác nhận HEAD là SHA đã duyệt. Đối chiếu Flyway history và log khởi động trước khi chạy lại nếu lần trước hỏng sau migration.
3. Xác nhận `V9–V9.2` đã áp dụng và `/v3/api-docs` trả HTTP 200. Dùng Web Admin ứng viên tạo lớp thử và APK đồng bộ ghi danh trên môi trường đã duyệt. Khi hai luồng đạt, đưa Web Admin và APK vào sử dụng cùng hợp đồng Backend mới.
4. Nếu lỗi sau khi migration chạy, duy trì bảo trì, sao lưu trạng thái hiện tại và ưu tiên sửa tiếp trên bản có đủ các migration đã áp dụng. Nếu phải quay lui trước khi mở ghi, khôi phục đồng bộ DB, uploads và ba phiên bản đã ghi ở bước 1. Nếu đã có ghi mới, đối soát các thay đổi phát sinh trước khi chuyển lưu lượng về bản cũ.

### Nâng cấp từ V4 lên V5 cho mã học vụ

Trong cửa sổ bảo trì, xác nhận database V4 không còn tài khoản sinh viên hoặc giảng viên trước khi chạy V5. Migration này không bổ sung năm cấp và ngành/khoa cho dữ liệu cũ, kể cả khi tài khoản đã có mã đúng định dạng. Tài khoản admin được giữ nguyên. Dừng toàn bộ instance backend cũ trước khi chạy Flyway `migrate` và `validate`, sau đó khởi động backend tương thích V5 và xác nhận đúng commit trước khi mở lại lưu lượng. Triển khai backend cùng bản Android có bước chọn ngành/khoa. Với đăng ký đang chờ OTP từ bản cũ, người dùng mở lại đăng ký, chọn ngành/khoa và yêu cầu OTP. Workflow deploy dùng `validate-only` nên V5 phải được áp dụng trước khi workflow thay container.

### Chuyển từ QR sang điểm danh theo lịch

Hai API mở phiên và check-in đổi định dạng ngay trên các route hiện tại. Hẹn một cửa sổ chuyển đổi giữa hai buổi học. Chuẩn bị sẵn APK cùng đợt cho cả giảng viên và sinh viên, image backend đã kiểm thử và bản backend/APK QR tương ứng để phục hồi.

1. Ngừng mở phiên QR mới. Để giảng viên và sinh viên hoàn tất các lượt đang diễn ra bằng ứng dụng cũ, đối chiếu danh sách và chốt qua API cũ. Trên V2, truy vấn sau phải trả về **0 dòng** trước khi chuyển. Nếu môi trường đã ở V3, thêm điều kiện `AND occurrence_key IS NULL` để tìm riêng phiên QR.

   ```sql
   SELECT class_id, id, created_at FROM public.attendance_sessions WHERE status = 'OPEN';
   ```

2. Chặn lưu lượng vào API, đợi các yêu cầu đang xử lý kết thúc và dừng tất cả instance backend cũ. Chạy lại truy vấn, lưu mốc SHA/image, sao lưu DB bằng `pg_dump -Fc` và volume uploads ở cùng mốc sau khi đã ngừng ghi. Kiểm tra khả năng khôi phục trước khi tiếp tục.
3. Chạy Flyway `migrate`, `validate`, `info` bằng Compose của môi trường đích. V4 kiểm tra mọi phiên `OPEN` có khóa buổi học, V3 yêu cầu khóa và hạn đóng cùng có giá trị. Nếu V4 báo `attendance_sessions_open_requires_occurrence`, giữ API ở chế độ bảo trì và kiểm tra phiên cụ thể. Nếu cần cho sinh viên hoàn tất bằng QR, khôi phục bộ DB/volume và backend cũ tại mốc ngừng ghi, hoàn tất bước 1 rồi thử lại. CD ở chế độ `validate-only` sẽ dừng khi còn migration Pending.
4. Khởi động riêng backend mới. Trong cửa sổ bảo trì, dùng APK mới và một lớp thử có buổi học đang diễn ra. Giảng viên lấy `occurrenceKey` từ lịch, gửi khóa và `location` khi mở phiên. Sinh viên gửi `sessionId`, `deviceId` và `location` tới `POST /api/v1/attendance/check-in`. Chốt qua backend mới, kiểm tra danh sách có mặt/vắng, thời điểm đóng, lịch sử QR ở Web Admin rồi mở lưu lượng cho hai nhóm người dùng đã cập nhật APK.

**Quay lui.** Khi chưa mở lại lưu lượng, dừng backend mới, khôi phục DB và uploads từ cùng bản sao tại bước 2, khởi động đúng image QR và dùng lại APK QR. Nếu đã có dữ liệu mới, ngừng ghi và sao lưu thêm trạng thái hiện tại. Ưu tiên sửa tiếp trên backend hỗ trợ phiên theo lịch. Nếu bắt buộc quay về QR, khôi phục bộ cũ trong môi trường cô lập, đối soát và chuyển các thay đổi phát sinh trước khi chuyển lưu lượng. Các phiên theo lịch cần được chốt bằng backend mới và đối soát danh sách trước khi xuất kết quả. Bật image QR trực tiếp trên DB đã nâng cấp có thể ghi lượt quá hạn hoặc chốt thiếu sinh viên. Giữ các bản sao đến khi đối soát xong.

### Kiểm kê kho tệp khi chuyển từ bản Compose cũ

Trước khi đổi cấu hình, xác định volume đang gắn tại `/app/uploads` và tìm volume tên cũ trên đúng Docker host.

```bash
docker inspect edulens-backend --format \
  '{{range .Mounts}}{{if eq .Type "volume"}}{{if eq .Destination "/app/uploads"}}{{.Name}}{{end}}{{end}}{{end}}'
docker volume ls --filter label=com.docker.compose.volume=edulens-uploads
```

Bản VPS hiện hành đã dùng `uni-class-backend_uniclass-uploads`. Nếu một môi trường vẫn dùng volume cũ `<project>_edulens-uploads`, kiểm kê tệp và đối chiếu với tham chiếu trong database. Nếu còn tệp cần giữ, dừng ghi để sao lưu database và kho tệp cùng một mốc. Chuyển những tệp đã đối chiếu sang volume đích, giữ quyền sở hữu và kiểm chứng đường dẫn, nội dung và quyền tải qua API bằng tài khoản phù hợp. Giữ volume cũ đến khi xác minh xong. CD dùng preflight để phát hiện mount sai và dừng trước khi thay container.
