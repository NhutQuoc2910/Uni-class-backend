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

## Chạy backend với Docker Compose

Dùng `docker-compose.yml` cho backend, PostgreSQL và Flyway. Tạo một tệp env riêng ngoài repo với quyền `0600`, rồi cung cấp `POSTGRES_ADMIN_PASSWORD`, `DB_MIGRATION_PASSWORD`, `DB_PASSWORD`, `JWT_SECRET` và `OTP_HMAC_SECRET`. Với database mới, đặt thêm `DEMO_ADMIN_PASSWORD` để tạo admin ban đầu.

```bash
backend_env="$HOME/.config/uniclass/backend-demo.env"
backend_compose() {
  docker compose --env-file "$backend_env" -p uni-class-backend -f docker-compose.yml "$@"
}
backend_compose config --quiet
backend_compose up -d --wait postgres
backend_compose run --rm -T --no-deps migrate migrate </dev/null
backend_compose up -d --no-deps --build edulens-backend
```

VPS dùng tệp `$HOME/.config/uniclass/backend-self-hosted.env`. CI bổ sung `compose.postgres-test.yml` để Maven truy cập PostgreSQL thử qua localhost. Xem [workflow](.github/workflows/ci-cd.yml) để đối chiếu lệnh triển khai.
