# Uni-Class Backend

Spring Boot phục vụ Android và Web Admin. Dịch vụ xử lý đăng nhập JWT, phân quyền sinh viên/giảng viên/admin, OTP email, lớp và lịch học, tài liệu, bài tập, thông báo trong ứng dụng và điểm danh. REST dùng tiền tố `/api/v1`. STOMP qua WebSocket tại `/ws` cập nhật kết quả điểm danh.

## Công nghệ và cấu hình

- JDK 21, Spring Boot 3.3.4, Maven Wrapper, Spring Security và JPA.
- PostgreSQL 16 tự quản. Flyway dùng `uniclass_migrator` để áp dụng SQL trong [db/migration](src/main/resources/db/migration). Spring kết nối bằng `uniclass_app` và kiểm tra schema với `ddl-auto: validate` trong profile `self-hosted`.
- Spring nhận tệp qua `POST /api/v1/storage/upload`, lưu metadata vào PostgreSQL và ghi nội dung vào volume tại `/app/uploads`. Tệp riêng tư tải qua API theo quyền trên tài nguyên liên quan.
- SMTP phục vụ OTP email. Thông báo bản demo dùng API `GET /api/v1/notifications`. Mã nguồn còn tích hợp FCM tùy chọn. Các bước dựng demo dùng PostgreSQL và kho tệp cục bộ.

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
- `./mvnw spring-boot:run` chạy trực tiếp bằng JDK 21, mặc định ở cổng 8081. Để giữ cùng hành vi schema với bản demo, dùng profile `self-hosted` và trỏ datasource vào PostgreSQL đã chạy Flyway.
- Controller, service, repository và entity nằm dưới [src/main/java/vn/edu/uit/edulens](src/main/java/vn/edu/uit/edulens). Cấu hình ứng dụng nằm trong [src/main/resources](src/main/resources).

## Triển khai lên VPS

CD dùng project `uni-class-backend` và tệp `$HOME/.config/uniclass/backend-self-hosted.env`. [Workflow CI/CD](.github/workflows/ci-cd.yml) xác minh cấu hình, volume, Flyway và HTTPS. CI bổ sung `compose.postgres-test.yml` để Maven truy cập PostgreSQL thử qua localhost.

### Kiểm kê kho tệp khi chuyển từ bản Compose cũ

Trước khi đổi cấu hình, xác định volume đang gắn tại `/app/uploads` và tìm volume tên cũ trên đúng Docker host.

```bash
docker inspect edulens-backend --format \
  '{{range .Mounts}}{{if eq .Type "volume"}}{{if eq .Destination "/app/uploads"}}{{.Name}}{{end}}{{end}}{{end}}'
docker volume ls --filter label=com.docker.compose.volume=edulens-uploads
```

Bản VPS hiện hành đã dùng `uni-class-backend_uniclass-uploads`. Nếu một môi trường vẫn dùng volume cũ `<project>_edulens-uploads`, kiểm kê tệp và đối chiếu với tham chiếu trong database. Nếu còn tệp cần giữ, dừng ghi để sao lưu database và kho tệp cùng một mốc. Chuyển những tệp đã đối chiếu sang volume đích, giữ quyền sở hữu và kiểm chứng đường dẫn, nội dung và quyền tải qua API bằng tài khoản phù hợp. Giữ volume cũ đến khi xác minh xong. CD dùng preflight để phát hiện mount sai và dừng trước khi thay container.
