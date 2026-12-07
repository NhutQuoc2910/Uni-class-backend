# Triển khai Uni-Class với PostgreSQL và lưu tệp trên VPS

## Cấu hình riêng

Tạo tệp môi trường riêng cho hệ thống, quyền đọc `0600`. Trên VPS dùng `$HOME/.config/uniclass/backend-self-hosted.env` để workflow chọn Compose tự quản. Dùng `--env-file` để Compose nhận biến. Overlay chỉ đưa các biến ứng dụng cần vào Spring Boot, còn thông tin quản trị DB và Flyway chỉ vào các container tương ứng.

| Tên biến | Mục đích |
| --- | --- |
| `POSTGRES_DB` | Tên database mới. Mặc định là `uniclass`. |
| `POSTGRES_ADMIN_PASSWORD` | Mật khẩu tài khoản quản trị PostgreSQL dùng khi tạo cụm dữ liệu. |
| `DB_PASSWORD` | Mật khẩu role ứng dụng `uniclass_app`. |
| `DB_MIGRATION_PASSWORD` | Mật khẩu role Flyway `uniclass_migrator`. |
| `JWT_SECRET`, `OTP_HMAC_SECRET` | Bí mật JWT và OTP cho backend. |
| `SEED_DEMO_DATA` | VPS dùng `false`. Chỉ bật trên cơ sở dữ liệu thử riêng khi cần tạo lớp và tài khoản mẫu. |
| `DEMO_ADMIN_PASSWORD`, `DEMO_ACCOUNT_PASSWORD` | Khi dựng DB tự quản trống, ứng dụng hiện yêu cầu biến thứ nhất để tạo admin ban đầu. Biến thứ hai dành cho dữ liệu mẫu. VPS hiện có admin nên để trống cả hai. |
| `STORAGE_TRUSTED_ORIGINS` | Danh sách origin API được tin cậy, cách nhau bằng dấu phẩy. Đặt hostname HTTPS của API để chuẩn hóa URL nội bộ tuyệt đối. |

Giữ các biến SMTP đang dùng nếu kiểm thử OTP. Giữ cấu hình thông báo của bản đang chạy. PostgreSQL có volume riêng và chỉ mở cổng nội bộ giữa PostgreSQL, Spring Boot và Flyway. Tệp tải lên nằm trong volume `uni-class-backend_uniclass-uploads` gắn tại `/app/uploads`. PostgreSQL dùng `uni-class-backend_uniclass-postgres`. Web Admin dùng tệp riêng `$HOME/.config/uniclass/admin-vps.env` quyền `0600` (gồm `ADMIN_HOSTNAME`, `ADMIN_TLS_FULLCHAIN`, `ADMIN_TLS_KEY`) trong project `uni-class-admin`, nối với backend qua mạng `uniclass-edge`.

## Dựng và cập nhật schema

Chạy từ thư mục backend. Giữ tên project `uni-class-backend` trên VPS để mạng và volume được nhận lại qua các lần phát hành. Dùng tên project và `UNICLASS_EDGE_NETWORK` riêng khi diễn tập cục bộ.

```bash
export UNICLASS_ENV_FILE="$HOME/.config/uniclass/backend-self-hosted.env"
compose_uniclass() {
  docker compose --env-file "$UNICLASS_ENV_FILE" -p uni-class-backend \
    -f docker-compose.yml -f compose.self-hosted.yml "$@"
}

compose_uniclass config --quiet
compose_uniclass up -d --wait postgres
compose_uniclass run --rm -T --no-deps migrate </dev/null
compose_uniclass run --rm -T --no-deps migrate </dev/null
```

Lần thứ hai Flyway phải báo schema đã cập nhật. Role ứng dụng có quyền đọc/ghi bảng nghiệp vụ và Hibernate kiểm tra schema khi khởi động. Role migration sở hữu các bảng. Các mật khẩu bootstrap được dùng khi volume PostgreSQL còn trống. Xoay mật khẩu trên một volume đã tồn tại bằng quy trình đổi role PostgreSQL cùng lúc cập nhật cấu hình client.

## Kiểm thử PostgreSQL cục bộ

Dùng env riêng có `POSTGRES_DB=uniclass_admin_test`, thêm overlay `compose.postgres-test.yml` cuối cùng và tên project thử. Overlay này chỉ bind PostgreSQL tại loopback để Maven chạy test. Điền `ADMIN_TEST_DB_PASSWORD` bằng mật khẩu role ứng dụng trong env thử.

```bash
export ADMIN_TEST_DB_URL=jdbc:postgresql://127.0.0.1:15433/uniclass_admin_test
export ADMIN_TEST_DB_USERNAME=uniclass_app
./mvnw -B '-Dtest=*PostgresIT' test
./mvnw -B test
```

## Phát hành và xác nhận

1. Ghi commit, image, tên volume và tệp Compose của backend/Web Admin hiện tại. Chuẩn bị trước cấu hình HTTPS đã có chứng chỉ và giữ bí mật hiện hành. Điều phối các lượt deploy tự động trên `main` trong cửa sổ phát hành.
2. Kiểm tra RAM và đĩa. Build tuần tự các image. Dựng và migrate PostgreSQL trước khi thay backend. Khi sẵn sàng, chạy `compose_uniclass up -d --no-deps --no-build edulens-backend`, triển khai Web Admin mới rồi xác minh HTTPS.
3. Trên VPS, xác minh tài khoản hiện có qua đăng nhập và truy vấn đúng vai trò. Chạy các bước nghiệm thu có tạo dữ liệu sau đây trên môi trường thử. Từ Android Studio cài APK trỏ về môi trường thử. Đăng nhập bằng tài khoản giảng viên và sinh viên, tạo tài liệu, đề bài, bài nộp và avatar qua API của backend mới. Thử tải tệp đúng quyền, người khác lớp, một phiên hết hạn, tệp sát giới hạn 25 MB và tệp giả ảnh.
4. Mở lớp bằng tài khoản sinh viên, giữ một URL tệp rồi xóa tư cách thành viên. Sau khi đồng bộ, danh sách lớp và màn đang mở không còn dữ liệu lớp đó. Gọi lại URL cũ phải bị từ chối. Kiểm tra giảng viên vẫn xem được bài nộp, lớp lưu trữ vẫn đọc được theo vai trò và điểm danh trực tiếp kết nối qua `/ws`.
5. Tạo lại container, kiểm tra dữ liệu và tệp còn mở được. Ghi mức dùng RAM/đĩa và kết quả trên emulator hoặc thiết bị thật đã kết nối.

## Sao lưu và quay lui

Tạm dừng thao tác ghi trước khi lấy cặp backup. Xuất DB bằng `pg_dump -Fc` từ container PostgreSQL và sao lưu volume upload ra cùng một mốc. Ghi số bản ghi chính và hash của tệp nghiệm thu. Thử `pg_restore` vào database thử với role đã dựng, khôi phục tệp vào volume thử, khớp UID/GID của `edulens` rồi kiểm tra lại quyền tải.

Khi quay lui, đối chiếu image ID, Compose, env và đúng cặp database/volume đã ghi ở bước 1. Với kho tệp riêng tư đang dùng, kiểm tra quyền tải theo hướng dẫn dưới đây trước khi chuyển lưu lượng. Khi hệ thống đã có lượt ghi mới, sao lưu đồng thời PostgreSQL và tệp tải lên trước khi chuyển lại. Dùng `docker compose down` khi cần dừng môi trường thử mà vẫn giữ volume.

### Diễn tập CI/CD và câu lệnh quay lui từng dịch vụ đã kiểm chứng

Chạy kiểm thử hồi quy cho các cổng chặn preflight, SHA, Flyway (chế độ `validate-only` ở đợt 1 và `migrate` từ đợt 2), `nginx -t`/`nginx -T` và kiểm tra HTTPS API `401` (`code == 40100`) trên project/volume/mạng/cổng tách biệt:

```bash
# Từ thư mục Uni-class-backend
./docker/deploy/check-backend.test.sh

# Từ thư mục Uni-class-admin
./docker/deploy/check-admin.test.sh
```

Khi diễn tập toàn luồng trên máy cục bộ, đặt tên project riêng (ví dụ `uniclass-reh-be`, `uniclass-reh-adm`), mạng `UNICLASS_EDGE_NETWORK` riêng và override cổng loopback (`127.0.0.1:28088:8080`, `127.0.0.1:28443:443`) để không chạm tài nguyên chính. Tạo bản ghi lớp và tải lên một tệp PDF, ghi lại UUID người dùng, UUID lớp, `storage_key` trong `stored_files` và mã băm SHA-256 trước khi thay container hoặc diễn tập ngắt upstream.

Trước mỗi lượt build trên VPS, CD gắn tag quay lui từ image ID thực tế của container đang phục vụ (`uniclass-backend-prev:<id-rút-gọn>` và `uniclass-admin-prev:<id-rút-gọn>`). Nếu backend mới đã thoát, lần chạy lại giữ các tag đã có. Chọn image ID của lần phục vụ tốt đã ghi nhận trước đó; image của container vừa thoát có thể chính là bản lỗi.

**Trước khi gắn lại volume upload đang dùng**, xác minh đúng image ID tương thích với schema và với quyền đọc tệp. Dùng stack thử tách khỏi mạng public, DB và volume thử có cùng schema và ít nhất một tệp học vụ riêng tư đã gắn với lớp. Qua API của image ứng viên quay lui, kiểm tra cả ba trường hợp trên cùng tệp:

- Người có quyền tải nhận đúng nội dung và SHA-256.
- Yêu cầu không đăng nhập nhận HTTP 401.
- Người đã đăng nhập nhưng ngoài lớp nhận HTTP 403.

Ghi kết quả kèm image ID trước khi chuyển lưu lượng. Kiểm tra 401 của `/home/summary` chỉ chứng minh API yêu cầu đăng nhập. Nếu một phép thử tệp thất bại hoặc chưa xác minh được image, dừng quy trình quay lui tại đây. Image từ trước khi có phân quyền tệp chỉ được dùng với cấu hình, database và kho tệp riêng tương ứng của bản cũ; tuyệt đối tránh gắn volume tệp riêng tư hiện hành. Khi các phép kiểm tra đạt, khôi phục riêng dịch vụ bằng `--no-deps --no-build`:

```bash
# 1. Quay lui riêng edulens-backend (giữ nguyên container postgres và admin-web)
cd "$HOME/Uni-class-backend"
ROLLBACK_TAG="uniclass-backend-prev:<id-rút-gọn>"
umask 077
rollback_yml="$(mktemp)"
cat > "$rollback_yml" <<EOF
services:
  edulens-backend:
    image: ${ROLLBACK_TAG}
    build: !reset null
EOF
UNICLASS_ENV_FILE="$HOME/.config/uniclass/backend-self-hosted.env" \
  docker compose --env-file "$HOME/.config/uniclass/backend-self-hosted.env" \
  -p uni-class-backend \
  -f docker-compose.yml -f compose.self-hosted.yml -f "$rollback_yml" \
  up -d --no-deps --no-build edulens-backend
rm -f "$rollback_yml"
./docker/deploy/check-backend.sh verify-https-api \
  https://uniclass.indonesiacentral.cloudapp.azure.com/api/v1/home/summary

# 2. Quay lui riêng admin-web (giữ nguyên container postgres và edulens-backend)
cd "$HOME/Uni-class-admin"
ROLLBACK_TAG="uniclass-admin-prev:<id-rút-gọn>"
umask 077
rollback_yml="$(mktemp)"
cat > "$rollback_yml" <<EOF
services:
  admin-web:
    image: ${ROLLBACK_TAG}
    build: !reset null
EOF
docker compose --env-file "$HOME/.config/uniclass/admin-vps.env" \
  -p uni-class-admin \
  -f compose.yml -f compose.vps.yml -f "$rollback_yml" \
  up -d --no-deps --no-build admin-web
rm -f "$rollback_yml"
./docker/deploy/check-admin.sh verify-https-web \
  https://uniclass.indonesiacentral.cloudapp.azure.com/academics
./docker/deploy/check-admin.sh verify-https-api \
  https://uniclass.indonesiacentral.cloudapp.azure.com/api/v1/home/summary
```

Sau khi quay lui, đăng nhập lại qua HTTPS, tải lại tệp đối chiếu để xác nhận khớp SHA-256 và kiểm tra người ngoài lớp vẫn nhận HTTP `403`.

Xuất báo cáo tệp mồ côi từ thư mục backend. Báo cáo chỉ đọc và phân biệt tệp chưa từng được gắn (`never_attached`) với tệp đã mất liên kết (`detached`).

```bash
umask 077
compose_uniclass exec -T postgres psql -X -v ON_ERROR_STOP=1 -U uniclass_app -d uniclass --csv \
  < docker/postgres/report-orphan-files.sql > orphan-files.csv
```

Đối chiếu thêm danh sách tệp trong volume với `stored_files` để nhận diện tệp thiếu metadata. Trước khi dọn thủ công, kiểm tra lại cả hoạt động upload, tham chiếu và backup.
