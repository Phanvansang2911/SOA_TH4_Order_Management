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

## Final Verification · PASS

Lần chạy PowerShell ngoài sandbox ghi nhận Maven `verify` thành công cho 4/4 dịch vụ, 14/14 test PASS và 20/20 nhóm HTTP PASS trên MySQL cô lập, gồm hồi quy TH4 và TH5. Newman qua API thật đạt 16 request và 16 assertion cho TH4, 50 request và 79 assertion cho TH6. Tổng cộng 66 request, 95 assertion và 0 thất bại. Chrome E2E đã qua luồng mua hàng, xem báo cáo thực, kiểm tra giao diện di động và đăng xuất.

Log cục bộ của TH4 nằm tại `target/th6-e2e-iefep0gv` và của TH6 tại `target/th6-e2e-l2o3tlp0`. Database MySQL hiện hữu được giữ nguyên. [Kết quả và lệnh PowerShell cho Newman TH4](docs/TH6_GUIDE.md#kết-quả-chạy)
