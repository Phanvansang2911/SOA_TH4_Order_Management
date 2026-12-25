# Hướng dẫn Bài thực hành số 6

## Luồng mua hàng và kiến trúc

TH6 nối luồng đăng nhập, danh mục, giỏ hàng, tạo đơn, trừ tồn kho, thanh toán và vận chuyển giả lập, rồi ghi nhận doanh thu khi hoàn thành. Các ứng dụng Spring Boot dùng Java 17, Maven, MySQL 8 và Springdoc OpenAPI 3.2.1. Mỗi dịch vụ chỉ truy cập schema của mình.

| Thành phần | URL mặc định | Schema | Swagger UI |
| --- | --- | --- | --- |
| Auth | `http://localhost:3000` | `auth_db` | [Mở Swagger Auth](http://localhost:3000/swagger-ui.html) |
| Product | `http://localhost:3001` | `product_db` | [Mở Swagger Product](http://localhost:3001/swagger-ui.html) |
| Order | `http://localhost:3002` | `order_db` | [Mở Swagger Order](http://localhost:3002/swagger-ui.html) |
| Reporting | `http://localhost:3003` | `report_db` | [Mở Swagger Reporting](http://localhost:3003/swagger-ui.html) |
| Frontend | [Mở Quầy hàng](http://127.0.0.1:3004) | | |

```mermaid
flowchart LR
    UI[Frontend 3004] --> A[Auth 3000]
    UI --> P[Product 3001]
    UI --> O[Order 3002]
    UI --> R[Reporting 3003]
    P -->|Kiểm tra Bearer| A
    O -->|Kiểm tra Bearer| A
    R -->|Kiểm tra Bearer| A
    O -->|Điều chỉnh tồn kho| P
    O -->|Đồng bộ sau khi hoàn thành| R
    R -->|Đọc đơn đã chốt giá| O
    A --- AD[(auth_db)]
    P --- PD[(product_db)]
    O --- OD[(order_db)]
    R --- RD[(report_db)]
```

```mermaid
sequenceDiagram
    actor K as Khách hàng
    participant F as Frontend
    participant A as Auth
    participant P as Product
    participant O as Order
    participant R as Reporting
    K->>F: Đăng nhập
    F->>A: POST /login
    A-->>F: access_token
    F->>P: GET /products
    P-->>F: Danh mục và tồn kho
    K->>F: Thêm giỏ, nhập tên và email
    F->>O: POST /orders + Idempotency-Key
    O->>P: PUT /products/stock-operations/{uuid}
    P->>P: Khóa sản phẩm, kiểm tra và trừ cả giỏ
    P-->>O: Giá bán, giá vốn và tồn còn lại
    alt Lưu đơn thành công
        O-->>F: 201, mã đơn và chi tiết
        K->>F: Giả lập thanh toán, vận chuyển và hoàn thành
        F->>O: PUT /orders/{id} lần lượt paid, shipping, completed
        O->>O: Commit trạng thái completed
        O->>R: POST /reports/orders
        R->>O: GET /orders/{id}
        O-->>R: Đơn completed và các giá đã chốt
        R-->>O: Báo cáo đơn kèm các dòng sản phẩm
        O-->>F: 200 completed
        F->>R: GET /reports/orders và /reports/products/summary
        R-->>F: Doanh thu, giá vốn, lợi nhuận và số bán
    else Ghi đơn bị rollback sau khi trừ kho
        O->>P: DELETE /products/stock-operations/{uuid}
        O-->>F: Báo lỗi
    end
```

## Cơ sở dữ liệu và khởi chạy trên Windows

1. Cài Java 17+, Maven, MySQL 8 và Python 3 để phục vụ file frontend. Dùng MySQL Workbench mở và chạy `database/create_databases.sql`. Ở lần chạy đầu, Hibernate tạo bảng trong từng schema qua `ddl-auto=update`.
2. Với database TH5 cần kiểm soát DDL, có thể chạy `database/migrations/V6_from_th5.sql` một lần trước lần khởi động TH6 đầu tiên. Script thêm bảng, cột và mở rộng trường tiền, giữ nguyên dữ liệu. Các dòng cũ giữ giá bán đã lưu và để trống giá vốn lịch sử, cờ đã trừ kho và mã checkout. Dùng schema thử nghiệm hoặc bản sao dữ liệu khi trình bày.
3. Tại thư mục gốc chạy PowerShell dưới đây. Script hỏi mật khẩu MySQL nếu biến môi trường chưa có, build JAR, đợi Swagger sẵn sàng và in PID cùng đường dẫn log. Tùy chọn `-SkipBuild` dùng JAR đã build và `-NoFrontend` chạy riêng backend.

```powershell
$env:DB_USERNAME = 'root'
.\start-all.ps1
```

4. Khi Product đã khởi động, chạy `database/th6_demo.sql` trong MySQL Workbench để tạo ba sản phẩm demo. Catalog và báo cáo trên trình duyệt đọc dữ liệu từ API. Đăng ký tài khoản riêng trên giao diện.

Có thể đặt `AUTH_DB_URL`, `PRODUCT_DB_URL`, `ORDER_DB_URL`, `REPORTING_DB_URL` cho từng kết nối JDBC. Địa chỉ gọi chéo lấy từ `AUTH_SERVICE_URL` (gồm hậu tố `/auth`), `PRODUCT_SERVICE_URL`, `ORDER_SERVICE_URL`, `REPORTING_SERVICE_URL`. CORS mặc định chấp nhận frontend ở `localhost:3004` và `127.0.0.1:3004`. Biến `FRONTEND_ORIGINS` nhận danh sách origin phân cách bằng dấu phẩy. Khi đổi cổng API, sửa base URL trong `frontend/config.js`.

Chạy thủ công từ năm terminal tại thư mục gốc. Đặt `DB_USERNAME` và `DB_PASSWORD` trong từng terminal backend. `start-all.ps1` hỏi mật khẩu qua lời nhắc ẩn nếu chưa có biến môi trường.

```powershell
mvn -f auth-service/pom.xml spring-boot:run
mvn -f product-service/pom.xml spring-boot:run
mvn -f order-service/pom.xml spring-boot:run
mvn -f reporting-service/pom.xml spring-boot:run
python -m http.server 3004 --bind 127.0.0.1 --directory frontend
```

## API

Đăng ký hoặc đăng nhập trên Swagger Auth. Sao chép `access_token` vào **Authorize** ở từng Swagger UI để gọi API bảo vệ. Có thể xem schema JSON ở `/v3/api-docs` của từng dịch vụ.

| Dịch vụ | Phương thức và đường dẫn | Kết quả chính |
| --- | --- | --- |
| Auth | `POST /register`, `POST /login`, `GET /auth` | Tạo tài khoản `201`, nhận và xác thực token `200`, token sai hoặc hết hạn `401` |
| Product | `GET /products`, `GET /products/{id}` | Danh mục và tồn kho, `404` nếu mã không tồn tại |
| Product | `POST /products`, `PUT /products/{id}`, `DELETE /products/{id}` | Tạo `201`, sửa `200`, ẩn sản phẩm `204` |
| Product | `PUT /products/stock-operations/{uuid}`, `DELETE /products/stock-operations/{uuid}` | Điều chỉnh và hoàn tác theo UUID, thiếu kho `409`, thiếu giá vốn `422` |
| Order | `POST /orders`, `GET /orders`, `GET /orders/{id}` | Tạo kèm chi tiết `201`, gửi lại cùng khóa và dữ liệu `200`, thiếu kho `409` |
| Order | `PUT /orders/{id}`, `DELETE /orders/{id}` | Cập nhật trạng thái hoặc hủy, xóa đơn thủ công hợp lệ `204` |
| Order | `POST /order_items`, `GET /order_items`, `GET /order_items/{id}`, `PUT /order_items/{id}`, `DELETE /order_items/{id}` | Tạo, đọc, sửa hoặc xóa chi tiết. Sửa đơn khi `pending`. |
| Reporting | `POST /reports/orders`, `GET /reports/orders`, `GET /reports/orders/{id}` | Tạo `201`, lấy bản ghi đã có `200` |
| Reporting | `POST /reports/products`, `GET /reports/products`, `GET /reports/products/{id}` | Tạo hoặc truy vấn dòng sản phẩm trong báo cáo đơn |
| Reporting | `GET /reports/products/summary` | Tổng số bán, doanh thu, giá vốn và lợi nhuận theo sản phẩm qua nhiều đơn |
| Reporting | `DELETE /reports/orders/{id}`, `DELETE /reports/products/{id}` | Xóa bản ghi báo cáo `204` |

Ví dụ `POST /orders` dưới đây chấp nhận cả camelCase lẫn snake_case. Những dòng có cùng `product_id` được gộp. Order nhận giá bán và giá vốn từ lần gọi trừ kho. `unit_price` gửi từ client được bỏ qua. Khi có UUID ở header `Idempotency-Key`, dùng lại cùng UUID và nội dung để nhận lại đơn đã đặt. Khóa được lưu với đơn và một nội dung khác dùng lại khóa cũ sẽ nhận `409`.

```json
{
  "customer_name": "Nguyen Van A",
  "customer_email": "buyer@example.com",
  "items": [{"product_id": 1, "quantity": 2, "unit_price": 1}]
}
```

`POST /order_items` nhận `orderId`, `productId`, `quantity`. Với sản phẩm đã có trong đơn, dùng `PUT /order_items/{id}` để sửa số lượng. Các dòng được tạo cùng `POST /orders` đã nằm trong đơn.

Trạng thái thường đi theo `pending → paid → shipping → completed`. Có thể hủy khi `pending` hoặc `paid`, tồn kho được hoàn một lần. Gọi lại trạng thái hiện tại an toàn. Đơn có khóa checkout giữ lịch sử qua thao tác hủy. Phần tương thích TH4 bên dưới mô tả cách xóa đơn không có khóa checkout.

`POST /reports/orders` nhận `orderId`. `POST /reports/products` nhận `orderId` và `productId`. Trường `{id}` trong các URL GET là khóa chính của bản ghi báo cáo. `revenue` và `cost` là **tổng** của dòng sản phẩm. Ví dụ bán 2 sản phẩm với `unitPrice = 150000` và `unitCost = 100000` thì `revenue = 300000`, `cost = 200000` và `profit = 100000`. `stockQuantity` ghi tồn kho sau thao tác đặt hoặc cập nhật dòng đơn. Dashboard cộng theo báo cáo TH6 có `historicalPrices = true` và hiển thị cảnh báo nếu có đơn `completed` còn thiếu báo cáo hoặc báo cáo TH5 chưa xác minh.

## Demo và kiểm thử

1. Mở frontend và đăng ký, đăng nhập. Tìm **Bàn phím · TH6** rồi thêm 2 sản phẩm. Từ giỏ hàng chọn **Đặt hàng**, nhập thông tin và xác nhận. Tổng đơn là 300.000 ₫. Tồn kho giảm từ 100 còn 98 nếu đây là lần chạy đầu.
2. Mở chi tiết đơn, bấm **Giả lập thanh toán**, **Giả lập vận chuyển**, rồi **Hoàn thành đơn**. Mở **Báo cáo** để xem doanh thu 300.000 ₫, giá vốn 200.000 ₫ và lợi nhuận 100.000 ₫ của đơn. Nếu đã có đơn khác, xem số tiền ở dòng tương ứng.
3. Import [Collection TH6](../postman/SOA_TH6_Integration.postman_collection.json) và [môi trường TH6 Local](../postman/SOA_TH6_Local.postman_environment.json). Chọn môi trường, mở Collection Runner và chạy 1 iteration theo thứ tự. Script đăng ký tạo thông tin đăng nhập riêng mỗi lượt. Sau khi đăng nhập, mật khẩu tạo tạm được xóa khỏi biến Postman. Token và ID được truyền qua biến của lượt chạy. Mẫu environment trong Git giữ giá trị token trống. Git bỏ qua các bản export environment cục bộ có đuôi `.postman_environment.json`.
4. Dừng Product để kiểm tra tạo đơn trả `503`. Với Reporting, dừng dịch vụ trước khi gọi `completed`. Sau `503`, kiểm tra đơn đã `completed`, bật Reporting và gửi lại `PUT /orders/{id}` với `completed` hoặc bấm **Đồng bộ báo cáo**. Một đơn chỉ sinh một báo cáo.

```powershell
foreach ($name in 'auth-service','product-service','order-service','reporting-service') {
    mvn -B -f "$name/pom.xml" verify
    if ($LASTEXITCODE) { throw "Build failed for $name" }
}

python -u scripts/th6_e2e.py --mysql-bin "C:/Program Files/MySQL/MySQL Server 8.0/bin"
```

Script HTTP tạo MySQL riêng theo mặc định ở cổng 13306 và dùng cổng 13000–13003 cho backend. Script kiểm tra thư mục dữ liệu của MySQL trước khi chạy SQL hoặc dừng tiến trình và cố định JDBC của bốn dịch vụ vào instance kiểm thử. Các test Maven cần database dùng H2 trong bộ nhớ. Log và thư mục dữ liệu thử nghiệm nằm dưới `target/th6-e2e-*`. Có thể thêm `--newman` trỏ tới `bin/newman.js` để chạy collection. Thêm `--browser` trỏ tới Chrome hoặc Edge cùng `--playwright` trỏ tới gói `playwright-core` để kiểm tra giao diện, khi đó các cổng 3000–3004 phải còn trống.

### Kết quả chạy

**Final Verification: PASS**

Kết quả chạy trực tiếp từ PowerShell ngoài sandbox do người kiểm thử cung cấp. Log cục bộ của TH4 nằm tại `target/th6-e2e-iefep0gv` và của TH6 tại `target/th6-e2e-l2o3tlp0`. Database MySQL hiện hữu được giữ nguyên.

| Kiểm thử | Kết quả |
| --- | --- |
| Maven `verify` | 4/4 dịch vụ thành công |
| Unit Test | 14/14 PASS |
| HTTP trên MySQL cô lập | 20/20 PASS, gồm hồi quy nghiệp vụ TH4 và TH5 |
| Newman TH4 qua API thật | 16 request, 16 test script, 16 assertion, 0 thất bại |
| Newman TH6 qua API thật | 50 request, 47 test script, 79 assertion, 0 thất bại |
| Tổng Newman | 66 request, 95 assertion, 0 thất bại |
| Chrome E2E | PASS đăng ký, đăng nhập, giỏ hàng, đặt đơn, hoàn thành, báo cáo thực, giao diện di động và đăng xuất |

### Newman TH4 trên MySQL cô lập

Để chạy lại collection TH4, dùng JAR đã build và chạy PowerShell ngoài sandbox nếu localhost bị chặn. Sửa hai đường dẫn dưới đây nếu máy dùng vị trí cài đặt khác.

```powershell
python -u scripts/th6_e2e.py `
  --mysql-bin "C:/Program Files/MySQL/MySQL Server 8.0/bin" `
  --mysql-port 21306 --base-port 24000 `
  --newman target/th6-tools/node_modules/newman/bin/newman.js `
  --newman-th4-only
```

Chế độ này khởi động MySQL và dịch vụ riêng, tạo bản sao collection TH4 trỏ tới cổng của lần chạy, rồi dừng các tiến trình thử nghiệm. Nó bỏ qua bộ HTTP TH6 và Chrome để chỉ kiểm tra phần còn lại.

## Tương thích TH4 và TH5

- TH4 có thể gửi payload camelCase cũ mà không có `Idempotency-Key`. Có thể đặt hàng với sản phẩm thiếu giá vốn và gọi trực tiếp `PUT /orders/{id}` với `completed` từ `pending`. Product vẫn kiểm tra và trừ kho cho đơn mới. Với đơn tồn từ trước khi triển khai, bước hoàn thành trực tiếp chỉ trừ phần chưa từng được giữ kho.
- Khi đơn còn `pending`, client TH4 có thể thêm một dòng riêng cho sản phẩm đã xuất hiện, sửa dòng hoặc xóa dòng theo ID. Có thể xóa đơn không có khóa checkout theo API cũ. Xóa đơn chờ hoặc đã thanh toán chưa giao hoàn kho. Xóa đơn đã hoàn thành giữ nguyên lượng hàng đã bán. Báo cáo đã tạo được quản lý qua API Reporting.
- Đường đi hoàn thành trực tiếp vẫn cho phép client TH5 chủ động tạo báo cáo bằng `POST /reports/orders` hoặc `POST /reports/products`. Nếu thiếu giá vốn lúc đặt hàng, API báo cáo TH5 dùng giá vốn danh mục làm ước tính và trả `historicalPrices=false` trong báo cáo đơn lẫn dòng sản phẩm. Thiếu cả hai nguồn giá vốn trả `422`. Các báo cáo này vẫn đọc và xóa được qua API TH5. Tổng hợp và dashboard TH6 chỉ dùng báo cáo có `historicalPrices=true`.
- Chạy collection TH4 theo thứ tự trong Runner trên database demo. Collection tạo thông tin xác thực và bản ghi riêng, lấy ID từ phản hồi và chạy các thao tác sửa chi tiết trước khi hoàn thành đơn. Script HTTP chạy lại các request TH4/TH5 tương ứng trên schema thử nghiệm.

## Thay đổi so với TH5 và giới hạn

- Đơn TH6 có `Idempotency-Key` cần giá vốn hợp lệ, kể cả giá vốn 0 do người quản lý nhập. TH6 lưu giá bán và giá vốn trên `order_items`. Dashboard và tổng hợp sản phẩm chỉ tính bản ghi có giá vốn lịch sử.
- Product dùng giao dịch cục bộ, khóa hàng theo ID và nhật ký UUID để tránh bán vượt tồn. Order gọi hoàn tác qua REST nếu giao dịch lưu đơn rollback. Nếu mất kết nối khi hoàn tác hoặc tiến trình dừng giữa hai dịch vụ, cần đối soát mã UUID trong log rồi gọi lại thao tác hoàn tác khi đã xác minh kết quả ghi đơn. Việc hoàn tác cũng có thể xung đột nếu số lượng vừa hoàn được người khác mua trước.
- Reporting dùng khóa duy nhất theo đơn và trả cùng bản ghi khi gọi lại. Đồng bộ báo cáo diễn ra sau commit đơn. Lỗi đồng bộ cần gửi lại yêu cầu với một token còn hiệu lực.
- Xác thực opaque token TH4 giữ nguyên. Đăng xuất xóa token từ frontend. Các tài khoản demo hiện dùng cùng tập quyền API. Token vẫn hiệu lực ở server đến khi hết hạn. Thanh toán và vận chuyển được giả lập qua chuyển trạng thái.
- Swagger chạy trên môi trường local. Phiên bản Springdoc dùng trong dự án nằm trong dải tương thích với Spring Boot 4.1. [Ma trận tương thích Springdoc](https://springdoc.org/#what-is-the-compatibility-matrix-of-springdoc-openapi-with-spring-boot)

## Tệp bàn giao

### Thêm mới

- `auth-service/src/main/java/com/soa/auth/ApiConfiguration.java`
- `auth-service/src/test/java/com/soa/auth/AuthControllerTest.java`
- `database/migrations/V6_from_th5.sql`
- `database/th6_demo.sql`
- `docs/TH6_GUIDE.md`
- `frontend/app.js`
- `frontend/config.js`
- `frontend/index.html`
- `frontend/styles.css`
- `order-service/src/main/java/com/soa/order/ApiConfiguration.java`
- `order-service/src/main/java/com/soa/order/ReportingClient.java`
- `order-service/src/test/java/com/soa/order/OrderServiceTest.java`
- `postman/SOA_TH6_Integration.postman_collection.json`
- `postman/SOA_TH6_Local.postman_environment.json`
- `product-service/src/main/java/com/example/product_service/ApiConfiguration.java`
- `product-service/src/main/java/com/example/product_service/controller/StockController.java`
- `product-service/src/main/java/com/example/product_service/model/StockLine.java`
- `product-service/src/main/java/com/example/product_service/model/StockOperation.java`
- `product-service/src/main/java/com/example/product_service/repository/StockOperationRepository.java`
- `product-service/src/main/java/com/example/product_service/service/StockService.java`
- `reporting-service/src/main/java/com/soa/reporting/ApiConfiguration.java`
- `reporting-service/src/test/java/com/soa/reporting/ReportServiceTest.java`
- `scripts/th6_browser.cjs`
- `scripts/th6_e2e.py`
- `start-all.ps1`

### Chỉnh sửa

- `.gitignore`
- `README.md`
- `auth-service/pom.xml`
- `auth-service/src/main/resources/application.properties`
- `database/create_databases.sql`
- `order-service/pom.xml`
- `order-service/src/main/java/com/soa/order/AuthInterceptor.java`
- `order-service/src/main/java/com/soa/order/ItemRepository.java`
- `order-service/src/main/java/com/soa/order/OrderController.java`
- `order-service/src/main/java/com/soa/order/OrderEntity.java`
- `order-service/src/main/java/com/soa/order/OrderItem.java`
- `order-service/src/main/java/com/soa/order/OrderRepository.java`
- `order-service/src/main/java/com/soa/order/OrderService.java`
- `order-service/src/main/java/com/soa/order/ProductClient.java`
- `order-service/src/main/resources/application.properties`
- `postman_collection.json`
- `product-service/pom.xml`
- `product-service/src/main/java/com/example/product_service/controller/ProductController.java`
- `product-service/src/main/java/com/example/product_service/interceptor/AuthInterceptor.java`
- `product-service/src/main/java/com/example/product_service/model/Product.java`
- `product-service/src/main/java/com/example/product_service/repository/ProductRepository.java`
- `product-service/src/main/resources/application.properties`
- `product-service/src/test/java/com/example/product_service/ProductServiceApplicationTests.java`
- `reporting-service/pom.xml`
- `reporting-service/src/main/java/com/soa/reporting/AuthInterceptor.java`
- `reporting-service/src/main/java/com/soa/reporting/OrderReport.java`
- `reporting-service/src/main/java/com/soa/reporting/OrderReportRepository.java`
- `reporting-service/src/main/java/com/soa/reporting/ProductReport.java`
- `reporting-service/src/main/java/com/soa/reporting/ProductReportRepository.java`
- `reporting-service/src/main/java/com/soa/reporting/ReportController.java`
- `reporting-service/src/main/java/com/soa/reporting/ReportService.java`
- `reporting-service/src/main/java/com/soa/reporting/UpstreamClient.java`
- `reporting-service/src/main/resources/application.properties`
