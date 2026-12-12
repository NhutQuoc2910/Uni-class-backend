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

### Kiểm kê kho tệp khi chuyển từ bản Compose cũ

Trước khi đổi cấu hình, xác định volume đang gắn tại `/app/uploads` và tìm volume tên cũ trên đúng Docker host.

```bash
docker inspect edulens-backend --format \
  '{{range .Mounts}}{{if eq .Type "volume"}}{{if eq .Destination "/app/uploads"}}{{.Name}}{{end}}{{end}}{{end}}'
docker volume ls --filter label=com.docker.compose.volume=edulens-uploads
```

Bản VPS hiện hành đã dùng `uni-class-backend_uniclass-uploads`. Nếu một môi trường vẫn dùng volume cũ `<project>_edulens-uploads`, kiểm kê tệp và đối chiếu với tham chiếu trong database. Nếu còn tệp cần giữ, dừng ghi để sao lưu database và kho tệp cùng một mốc. Chuyển những tệp đã đối chiếu sang volume đích, giữ quyền sở hữu và kiểm chứng đường dẫn, nội dung và quyền tải qua API bằng tài khoản phù hợp. Giữ volume cũ đến khi xác minh xong. CD dùng preflight để phát hiện mount sai và dừng trước khi thay container.
