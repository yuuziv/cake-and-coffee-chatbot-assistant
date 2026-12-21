# Cake & Coffee

Cake & Coffee là đồ án mô phỏng hoạt động của một cửa hàng cà phê và bánh. Khách có thể xem menu, đặt món nhận tại quán hoặc gửi yêu cầu báo giá giao hàng. Nhân viên dùng cùng hệ thống để bán tại quầy, phục vụ tại bàn và theo dõi đơn từ lúc tiếp nhận đến lúc bàn giao.

## Chức năng chính

- **Đặt món** — Xem menu, thêm món vào giỏ, đặt nhận tại quán hoặc yêu cầu báo giá giao hàng.
- **Vận hành cửa hàng** — Tiếp nhận đơn, cập nhật tiến độ pha chế, ghi nhận bàn giao, theo dõi tồn kho nguyên liệu và xem báo cáo.
- **Trợ lý AI** — Gợi ý món dựa trên menu và hỗ trợ soạn đơn nháp để khách kiểm tra trước khi gửi.
- **Phân quyền** — Tài khoản khách hàng, nhân viên và chủ cửa hàng có quyền truy cập riêng.

## Thiết kế backend

- **Giá và trạng thái đơn** — Server tính giá từ dữ liệu menu và kiểm tra các bước chuyển trạng thái của đơn.
- **Xác thực và phân quyền** — Dùng Spring Security và phiên đăng nhập để kiểm soát quyền truy cập API.
- **Giao dịch và dữ liệu** — Dùng transaction cho các thao tác liên quan đến đơn, tồn kho và thanh toán. Flyway quản lý các thay đổi schema PostgreSQL.

## Công nghệ

- **Backend** — Java 21, Spring Boot, Spring Security, Spring Data JPA, REST.
- **Cơ sở dữ liệu** — PostgreSQL 17, Flyway.
- **Frontend** — React, TypeScript, Vite.

## Chạy trên máy

Cần JDK 21, Node.js 24.19.0 trở lên, npm và Docker Compose. Trong terminal Bash tại thư mục gốc, chạy PostgreSQL và backend như sau.

```bash
read -r -s -p "Nhập mật khẩu PostgreSQL local: " DB_PASSWORD
printf '\n'
export DB_PASSWORD
export DB_NAME=doancnpm
export DB_URL=jdbc:postgresql://127.0.0.1:5432/doancnpm
export DB_USER=doancnpm

docker compose up -d --wait postgres
cd backend
./mvnw spring-boot:run
```

Backend chạy tại `http://127.0.0.1:8080`. Flyway tạo schema khi chạy với cơ sở dữ liệu mới. Nếu đã có PostgreSQL local, dùng URL, tài khoản và mật khẩu của cơ sở dữ liệu đó.

Mở terminal khác tại thư mục gốc để chạy frontend.

```bash
cd frontend
npm ci
npm run dev
```

Mở [giao diện Cake & Coffee](http://127.0.0.1:5173).

## Cấu trúc repo

- `backend/` chứa ứng dụng Spring Boot và các migration SQL.
- `frontend/` chứa giao diện khách hàng và giao diện vận hành cửa hàng.
- `compose.yaml` cấu hình PostgreSQL để chạy cục bộ.
