# Uni-Class - Spring Boot Backend Core

> Hệ thống máy chủ phụ trách xử lý logic nghiệp vụ, quản lý lớp học, xác thực phân quyền và lõi thuật toán **Điểm danh Dynamic QR chống gian lận thời gian thực**.

---

## 1. Giới thiệu tổng quan

**Uni-Class Backend** là dịch vụ trung tâm xử lý dữ liệu cho hệ sinh thái Uni-Class. Hệ thống phục vụ các yêu cầu API RESTful từ Mobile App (Java Android) và Web Admin (React Vite), đồng thời duy trì kênh WebSocket tương tác hai chiều để trình chiếu mã QR xoay vòng 30 giây và cập nhật Live Dashboard điểm danh tức thì.

---

## 2. Tech Stack

- **Ngôn ngữ & Nền tảng:** Java 21, Spring Boot 3.x.
- **Bảo mật:** Spring Security 6, JWT Authentication, Role-based Access Control (`ROLE_STUDENT`, `ROLE_LECTURER`, `ROLE_ADMIN`).
- **Thời gian thực:** Spring WebSocket, STOMP protocol.
- **Cơ sở dữ liệu và lưu tệp.** PostgreSQL 16 chạy cùng backend trên VPS. Flyway quản lý schema. Spring Boot kiểm tra quyền tải tệp và lưu nội dung trong volume tại `/app/uploads`.
- **Push Notification:** Firebase Admin SDK (FCM Topic & Direct Message).
- **Triển khai & Vận hành:** Docker, Docker Compose, Nginx, Certbot SSL.

---

## 3. Cấu trúc thư mục nguồn

```
backend/src/main/
├── java/vn/edu/uit/Uni-Class/
│   ├── config/              # SecurityConfig, WebSocketConfig, FirebaseConfig
│   ├── controller/          # REST Controllers (Auth, Class, Attendance, Assignment)
│   ├── dto/                 # Request & Response Data Transfer Objects
│   │   ├── request/
│   │   └── response/
│   ├── entity/              # JPA Entities (PostgreSQL)
│   ├── exception/           # Custom Exceptions & Global Exception Handler
│   ├── repository/          # Spring Data JPA Repositories
│   ├── security/            # JwtAuthenticationFilter, CustomUserDetailsService
│   ├── service/             # Business Logic Layer
│   │   ├── AttendanceService.java
│   │   ├── AssignmentService.java
│   │   ├── ClassService.java
│   │   └── NotificationService.java
│   └── websocket/           # WebSocket Handlers, STOMP Channels
└── resources/
    ├── application.yml      # Cấu hình Spring Boot mặc định
    ├── application-dev.yml  # Môi trường Development cục bộ
    ├── application-prod.yml # Môi trường Production VPS
    └── firebase-service-account.json (chứa credentials FCM)
```

## Chạy backend thử với Docker Compose

Nếu volume đã chứa dữ liệu từ bản điểm danh QR, thực hiện mục **Chuyển từ QR sang điểm danh theo lịch** bên dưới trước khi chạy khối lệnh.

Từ thư mục backend, tạo `$HOME/.config/uniclass/backend-demo.env` với quyền `0600`. Dùng giá trị riêng cho `POSTGRES_ADMIN_PASSWORD`, `DB_MIGRATION_PASSWORD`, `DB_PASSWORD`, `JWT_SECRET`, `OTP_HMAC_SECRET` và `DEMO_ADMIN_PASSWORD`. Chạy cả khối Bash dưới đây. Nó dùng project, database, volume, mạng và container riêng cho demo. Flyway phải chạy thành công thì backend demo mới được khởi động.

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

## Triển khai lên VPS

CD dùng project `uni-class-backend` và tệp `$HOME/.config/uniclass/backend-self-hosted.env`. [Workflow CI/CD](.github/workflows/ci-cd.yml) xác minh cấu hình, volume, Flyway và HTTPS. CI bổ sung `compose.postgres-test.yml` để Maven truy cập PostgreSQL thử qua localhost.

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
