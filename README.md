# SOA · Bài thực hành số 6

Đăng nhập, mua hàng, theo dõi tồn kho và xem báo cáo bán hàng qua bốn Spring Boot services độc lập. Frontend tiếng Việt chạy tại [Quầy hàng](http://127.0.0.1:3004).

| Dịch vụ | Cổng | Database |
| --- | ---: | --- |
| Auth | 3000 | `auth_db` |
| Product | 3001 | `product_db` |
| Order | 3002 | `order_db` |
| Reporting | 3003 | `report_db` |

## Chạy trên Windows

1. Cài Java 17+, Maven, MySQL 8 và Python 3. Chạy [script tạo schema](database/create_databases.sql) trong MySQL Workbench.
2. Từ thư mục gốc chạy `$env:DB_USERNAME = 'root'` rồi `.\start-all.ps1`. Script hỏi mật khẩu MySQL nếu chưa có trong môi trường.
3. Sau khi Product chạy, thực thi [SQL dữ liệu demo](database/th6_demo.sql). Mở [frontend](http://127.0.0.1:3004) để đăng ký và mua hàng.
4. Dùng [Postman Collection](postman/SOA_TH6_Integration.postman_collection.json) cùng [Environment](postman/SOA_TH6_Local.postman_environment.json) để kiểm thử. Swagger UI ở `/swagger-ui.html` trên mỗi backend.

[Hướng dẫn TH6](docs/TH6_GUIDE.md) có sơ đồ kiến trúc, hợp đồng API, cách nâng cấp schema TH5, hướng dẫn demo và kết quả kiểm thử.
