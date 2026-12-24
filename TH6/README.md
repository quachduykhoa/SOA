# TH6 - Kết nối quy trình và kiểm thử các dịch vụ

Ứng dụng cung cấp giao diện mua hàng và báo cáo, kết nối các dịch vụ trong các bài trước:

- Product service (TH3): `http://localhost:8081`
- Order service (TH4): `http://localhost:8082`
- Reporting service (TH5): `http://localhost:8083`
- Giao diện TH6: `http://localhost:8084`

## Chạy ứng dụng

Khởi động TH3, TH4 và TH5 trước. Trong thư mục `TH6`, chạy:

```bash
bash ../TH5/mvnw -f pom.xml spring-boot:run
```

Truy cập `http://localhost:8084`, dán JWT token hợp lệ, tải sản phẩm, thêm vào giỏ và điền thông tin khách hàng để đặt hàng. Token chỉ nằm trong bộ nhớ của trang trong phiên hiện tại.

Có thể đổi địa chỉ dịch vụ bằng biến môi trường `PRODUCT_SERVICE_URL`, `ORDER_SERVICE_URL`, `REPORT_SERVICE_URL`; cổng TH6 có thể đổi bằng `SERVER_PORT`.

## Quy trình được kết nối

1. Tải danh sách sản phẩm và kiểm tra tồn kho.
2. Tạo đơn hàng bằng `POST /orders`. TH4 hiện tạo các `order_items` trong cùng lời gọi để lưu đơn hàng nguyên tử.
3. Cập nhật tồn kho bằng `PUT /products/{id}` cho từng sản phẩm.
4. Tạo báo cáo bằng `POST /reports/orders`. TH5 lấy chi tiết đơn và tự tạo các báo cáo sản phẩm liên quan.
5. Đọc danh sách báo cáo qua `GET /reports/orders` và `GET /reports/products`.
6. Giao diện cho phép cập nhật trạng thái đơn, tra cứu báo cáo đơn hàng/sản phẩm theo mã.

Nếu bước cập nhật tồn kho lỗi, TH6 thử khôi phục những cập nhật đã xác nhận và xóa đơn vừa tạo. Nếu khôi phục không thành công, thông báo trả về các bước cần kiểm tra thủ công. Lỗi tạo báo cáo được thông báo riêng vì đơn hàng và tồn kho đã được lưu thành công.

## Cập nhật trạng thái và xem báo cáo

Giao diện trang chủ hiển thị báo cáo tổng hợp. API proxy của TH6 cũng cung cấp:

- `PUT /api/orders/{id}` với JSON `{"status":"completed"}`
- `GET /api/reports/orders`, `GET /api/reports/orders/{id}`
- `GET /api/reports/products`, `GET /api/reports/products/{id}`

Các lời gọi được chuyển tiếp tới API TH4/TH5 tương ứng. Các endpoint báo cáo chi tiết có thể dùng trực tiếp bằng Postman hoặc Swagger của từng dịch vụ.

TH5 hiện tính `cost` dựa trên giá sản phẩm đang lưu trong TH3; nếu cần giá vốn riêng và cố định theo thời điểm bán, cần bổ sung trường giá vốn vào dịch vụ sản phẩm.
