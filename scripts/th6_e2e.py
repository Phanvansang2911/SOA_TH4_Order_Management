"""Run HTTP checks on a new local MySQL instance and four packaged services."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import Request, urlopen
from uuid import uuid4

ROOT = Path(__file__).resolve().parents[1]
MODULES = {
    "auth": ("auth-service", "auth_db"),
    "product": ("product-service", "product_db"),
    "order": ("order-service", "order_db"),
    "reporting": ("reporting-service", "report_db"),
}


def check_port(port):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", port))


def wait_for(probe, process, description):
    deadline = time.monotonic() + 100
    while time.monotonic() < deadline and process.poll() is None:
        if probe():
            return
        time.sleep(0.5)
    raise RuntimeError(f"{description} did not start; inspect logs")


class System:
    def __init__(self, args):
        self.mysql_bin = args.mysql_bin
        self.mysql_port = args.mysql_port
        self.service_ports = {name: args.base_port + index for index, name in enumerate(MODULES)}
        self.java = args.java
        self.processes = {}
        self.mysql_admin = None
        self.mysql_client = None
        self.token = None
        self.passed = 0
        for port in [self.mysql_port, *self.service_ports.values()]:
            check_port(port)
        (ROOT / "target").mkdir(exist_ok=True)
        self.output = Path(tempfile.mkdtemp(prefix="th6-e2e-", dir=ROOT / "target"))
        print(f"Logs and isolated MySQL data: {self.output}", flush=True)

    def launch(self, name, command, env=None):
        with (self.output / f"{name}.log").open("ab") as log:
            process = subprocess.Popen(command, cwd=self.output, stdout=log, stderr=subprocess.STDOUT, env=env)
        self.processes[name] = process
        return process

    def stop(self, name):
        process = self.processes.pop(name)
        if process.poll() is None:
            process.terminate()
            try:
                process.wait(timeout=10)
            except subprocess.TimeoutExpired:
                process.kill()
                process.wait(timeout=10)

    def close(self):
        for name in reversed(list(self.processes)):
            try:
                if name == "mysql" and self.mysql_client and self.owns_mysql(self.mysql_client):
                    subprocess.run(self.mysql_admin, capture_output=True, timeout=15)
            finally:
                self.stop(name)

    def owns_mysql(self, client):
        try:
            result = subprocess.run([*client, "-N", "-e", "SELECT @@datadir"], capture_output=True, timeout=6)
        except subprocess.TimeoutExpired:
            return False
        if result.returncode != 0:
            return False
        return Path(os.fsdecode(result.stdout).strip()).resolve() == (self.output / "data").resolve()

    def start_mysql(self):
        mysqld = str(self.mysql_bin / "mysqld.exe")
        data = self.output / "data"
        common = [mysqld, "--no-defaults", f"--datadir={data}"]
        with (self.output / "mysql-init.log").open("wb") as log:
            subprocess.run([*common, "--initialize-insecure"], stdout=log, stderr=subprocess.STDOUT, check=True)
        process = self.launch("mysql", [*common, "--console", "--bind-address=127.0.0.1",
                              f"--port={self.mysql_port}", "--mysqlx=0", "--innodb-buffer-pool-size=64M"])
        self.mysql_admin = [str(self.mysql_bin / "mysqladmin.exe"), "--no-defaults", "--host=127.0.0.1",
                            "--user=root", "--password=", f"--port={self.mysql_port}", "--connect-timeout=4", "shutdown"]
        client = [str(self.mysql_bin / "mysql.exe"), "--no-defaults", "--host=127.0.0.1", "--user=root",
                  "--password=", f"--port={self.mysql_port}", "--connect-timeout=4",
                  "--default-character-set=utf8mb4"]
        wait_for(lambda: self.owns_mysql(client), process, "the isolated MySQL instance")
        self.mysql_client = client
        subprocess.run(client, input=(ROOT / "database/create_databases.sql").read_bytes(), check=True)

    def seed_demo(self):
        demo = (ROOT / "database/th6_demo.sql").read_bytes()
        for _ in range(2):
            subprocess.run(self.mysql_client, input=demo, check=True)
        count = subprocess.check_output([*self.mysql_client, "-N", "-e", "SELECT COUNT(*) FROM product_db.products"])
        assert count.strip() == b"3"
        self.pass_case("demo SQL inserts three products and can be rerun")

    def start_service(self, name, wait=True):
        folder, database = MODULES[name]
        jar = next((ROOT / folder / "target").glob(f"{folder}-*.jar"))
        # The test JVMs use only this run's database, even if the parent shell has Spring overrides.
        inherited_overrides = {
            "JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "DB_USERNAME", "DB_PASSWORD",
            *(f"{service.upper()}_DB_URL" for service in MODULES),
        }
        env = {
            key: value for key, value in os.environ.items()
            if not key.upper().startswith(("SPRING_", "SPRING.")) and key.upper() not in inherited_overrides
        }
        command = [
            self.java, "-Xms64m", "-Xmx256m", "-XX:ActiveProcessorCount=2", "-jar", str(jar),
            "--server.address=127.0.0.1", f"--server.port={self.service_ports[name]}",
            f"--spring.datasource.url=jdbc:mysql://127.0.0.1:{self.mysql_port}/{database}",
            "--spring.datasource.username=root", "--spring.datasource.password=",
            "--spring.jpa.hibernate.ddl-auto=update",
            f"--auth.service.url={self.url('auth')}/auth", f"--product.service.url={self.url('product')}",
            f"--order.service.url={self.url('order')}", f"--reporting.service.url={self.url('reporting')}",
            "--frontend.origins=http://localhost:3004,http://127.0.0.1:3004",
        ]
        self.launch(name, command, env)
        if wait:
            self.wait_service(name)

    def wait_service(self, name):
        def probe():
            try:
                return self.request(name, "/v3/api-docs", expected=None)[0] == 200
            except (OSError, URLError):
                return False
        wait_for(probe, self.processes[name], name)

    def url(self, name):
        return f"http://127.0.0.1:{self.service_ports[name]}"

    def request(self, service, path, method="GET", body=None, expected=200, headers=None):
        request = Request(self.url(service) + path, method=method,
                          data=None if body is None else json.dumps(body).encode())
        if body is not None:
            request.add_header("Content-Type", "application/json")
        if self.token and method != "OPTIONS":
            request.add_header("Authorization", f"Bearer {self.token}")
        for key, value in (headers or {}).items():
            request.add_header(key, value)
        try:
            with urlopen(request, timeout=35) as response:
                raw = response.read()
                code = response.status
                response_headers = response.headers
        except HTTPError as response:
            raw = response.read()
            code = response.code
            response_headers = response.headers
        try:
            parsed = json.loads(raw) if raw else None
        except json.JSONDecodeError:
            parsed = raw.decode("utf-8", errors="replace")
        if expected is None:
            return code, parsed, response_headers
        assert code == expected, f"{method} {service}{path}: expected {expected}, got {code}: {parsed}"
        return parsed

    def pass_case(self, name):
        self.passed += 1
        print(f"PASS {name}", flush=True)

    def order(self, *lines, expected=201, key=None):
        headers = {"Idempotency-Key": str(key)} if key else None
        return self.request("order", "/orders", "POST", {
            "customer_name": "Nguyen Van A", "customer_email": "customer@example.com",
            "items": [{"product_id": id, "quantity": quantity, "unit_price": 1} for id, quantity in lines],
        }, expected, headers)

    def product(self, quantity, sale=150000, cost=100000):
        return self.request("product", "/products", "POST", {
            "name": "TH6 shop " + uuid4().hex[:8], "price": sale, "cost_price": cost, "quantity": quantity,
        }, 201)["id"]

    def stock(self, id):
        return self.request("product", f"/products/{id}")["quantity"]

    def transition(self, id, status, expected=200):
        return self.request("order", f"/orders/{id}", "PUT", {"status": status}, expected)

    def run(self):
        creds = {"email": f"{uuid4().hex}@example.com", "password": uuid4().hex}
        self.request("auth", "/register", "POST", creds, 201)
        self.token = self.request("auth", "/login", "POST", creds)["access_token"]
        assert self.request("auth", "/auth")["valid"]
        self.pass_case("register, login, verify bearer")
        invalid = {"Authorization": f"Bearer {uuid4()}"}
        self.request("product", "/products", expected=401, headers=invalid)
        self.request("order", "/orders", expected=401, headers=invalid)
        self.request("reporting", "/reports/orders", expected=401, headers=invalid)
        self.pass_case("invalid token on protected services")

        for name in MODULES:
            spec = self.request(name, "/v3/api-docs")
            assert spec["components"]["securitySchemes"]["bearerAuth"]["scheme"] == "bearer"
            assert "Swagger UI" in self.request(name, "/swagger-ui.html")
        for service, path, method in [
            ("product", "/products", "GET"), ("order", "/orders", "POST"),
            ("reporting", "/reports/orders", "GET"),
        ]:
            response = self.request(service, path, "OPTIONS", expected=None, headers={
                "Origin": "http://localhost:3004", "Access-Control-Request-Method": method,
                "Access-Control-Request-Headers": "authorization,content-type,idempotency-key",
            })
            assert response[0] == 200 and response[2]["Access-Control-Allow-Origin"] == "http://localhost:3004"
        self.pass_case("Swagger UI, OpenAPI bearer and browser preflight")

        a, b, c = self.product(100), self.product(20, 200000, 90000), self.product(2)
        assert {a, b, c} <= {product["id"] for product in self.request("product", "/products")}
        self.pass_case("list products with inventory")
        self.order((2147483647, 1), expected=400)
        self.order((a, 0), expected=400)
        self.order((a, -1), expected=400)
        self.order((a, 101), expected=409)
        assert self.stock(a) == 100
        self.pass_case("reject missing product, nonpositive quantity and excess demand")

        self.order((a, 2), (b, 21), expected=409)
        assert self.stock(a) == 100
        self.pass_case("multi-product failure does not decrement any stock")
        missing_cost = self.product(4, cost=None)
        self.order((missing_cost, 1), expected=422, key=uuid4())
        assert self.stock(missing_cost) == 4
        self.pass_case("missing legacy cost is not inferred from sale price")

        high = self.product(2147483647, sale=99999999, cost=99999999)
        count_before = len(self.request("order", "/orders"))
        self.order((high, 200000000), expected=400)
        assert self.stock(high) == 2147483647
        assert len(self.request("order", "/orders")) == count_before
        self.pass_case("local order failure after stock update triggers REST compensation")

        key = uuid4()
        order = self.order((a, 1), (a, 1), (b, 1), key=key)
        id = order["id"]
        assert order["totalAmount"] == 500000 and len(order["items"]) == 2
        assert (self.stock(a), self.stock(b)) == (98, 19)
        assert self.order((a, 2), (b, 1), key=key, expected=200)["id"] == id
        self.order((a, 3), (b, 1), key=key, expected=409)
        assert (self.stock(a), self.stock(b)) == (98, 19)
        assert self.request("order", f"/orders/{id}")["items"] == order["items"]
        self.pass_case("multi-line order, client price ignored, accurate detail and idempotent checkout")

        line = self.request("order", "/order_items", "POST",
                            {"order_id": id, "product_id": c, "quantity": 1}, 201)
        line_path = f"/order_items/{line['id']}"
        assert self.request("order", line_path)["unitCost"] == 100000 and self.stock(c) == 1
        self.request("order", "/order_items", "POST", {"orderId": id, "productId": c, "quantity": 1}, 409)
        self.request("order", line_path, "PUT", {"productId": c, "quantity": 2})
        assert self.stock(c) == 0
        self.request("order", line_path, "DELETE", expected=204)
        assert self.stock(c) == 2
        self.pass_case("standalone order item CRUD and stock deltas")

        self.request("product", f"/products/{a}", "PUT", {"name": "Updated product", "price": 190000,
                                                          "costPrice": 130000})
        assert self.request("order", f"/orders/{id}")["totalAmount"] == 500000
        self.request("reporting", "/reports/orders", "POST", {"orderId": id}, 409)
        self.transition(id, "completed", 409)
        self.transition(id, "paid")
        self.transition(id, "shipping")
        assert self.transition(id, "completed")["status"] == "completed"
        self.pass_case("strict states and completed report after changing catalog prices")

        report = self.request("reporting", "/reports/orders", "POST", {"order_id": id})
        detail = self.request("reporting", f"/reports/orders/{report['id']}")
        assert (detail["totalRevenue"], detail["totalCost"], detail["totalProfit"]) == (500000, 290000, 210000)
        row = self.request("reporting", "/reports/products", "POST", {"order_id": id, "product_id": a})
        assert self.request("reporting", f"/reports/products/{row['id']}")["cost"] == 200000
        assert (row["totalSold"], row["revenue"]) == (2, 300000)
        self.transition(id, "completed")
        assert self.stock(a) == 98 and len(self.request("reporting", "/reports/orders")) == 1
        self.pass_case("order/product report details, historic costs and repeated completion")

        with ThreadPoolExecutor(max_workers=2) as pool:
            race = list(pool.map(lambda _: self.request("order", "/orders", "POST", {
                "customerName": "Race", "customerEmail": "race@example.com",
                "items": [{"productId": c, "quantity": 2}],
            }, expected=None)[0], range(2)))
        assert sorted(race) == [201, 409] and self.stock(c) == 0
        self.pass_case("concurrent HTTP checkout prevents overselling")

        cancelled = self.order((a, 3))["id"]
        assert self.stock(a) == 95
        self.transition(cancelled, "cancelled")
        self.transition(cancelled, "cancelled")
        self.transition(cancelled, "completed", 409)
        self.request("reporting", "/reports/orders", "POST", {"orderId": cancelled}, 409)
        assert self.stock(a) == 98
        self.pass_case("cancel twice restores once and excludes revenue")

        retry = self.order((a, 1))["id"]
        self.transition(retry, "paid")
        self.transition(retry, "shipping")
        self.stop("reporting")
        self.transition(retry, "completed", 503)
        assert self.request("order", f"/orders/{retry}")["status"] == "completed"
        self.start_service("reporting")
        with ThreadPoolExecutor(max_workers=2) as pool:
            list(pool.map(lambda _: self.transition(retry, "completed"), range(2)))
        summary = next(row for row in self.request("reporting", "/reports/products/summary") if row["productId"] == a)
        assert (summary["totalSold"], summary["revenue"], summary["cost"]) == (3, 490000, 330000)
        assert len(self.request("reporting", "/reports/orders")) == 2
        self.pass_case("report outage, concurrent safe retry and cross-order aggregation")

        count = len(self.request("order", "/orders"))
        self.stop("product")
        self.order((a, 1), expected=503)
        assert len(self.request("order", "/orders")) == count
        self.start_service("product")
        assert self.stock(a) == 97
        self.pass_case("product outage rolls back order without a stock change")
        self.run_legacy()

    def run_legacy(self):
        product = self.request("product", "/products", "POST", {
            "name": "TH4 legacy product", "description": "TH4 payload without costPrice",
            "price": 150000, "quantity": 10,
        }, 201)
        product_id = product["id"]
        order = self.request("order", "/orders", "POST", {
            "customerName": "TH4 customer", "customerEmail": "th4@example.com",
            "items": [{"productId": product_id, "quantity": 2}],
        }, 201)
        order_id = order["id"]
        assert order["items"][0]["unitCost"] is None and self.stock(product_id) == 8
        item = self.request("order", "/order_items", "POST",
                            {"orderId": order_id, "productId": product_id, "quantity": 1}, 201)
        path = f"/order_items/{item['id']}"
        assert self.stock(product_id) == 7
        assert self.request("order", path, "PUT", {"productId": product_id, "quantity": 2})["totalPrice"] == 300000
        assert self.stock(product_id) == 6
        self.request("order", path, "DELETE", expected=204)
        assert self.stock(product_id) == 8
        assert self.transition(order_id, "completed")["status"] == "completed"
        assert self.transition(order_id, "completed")["status"] == "completed"
        self.pass_case("TH4 requests without cost or checkout key, separate item CRUD, and direct completion")

        self.request("reporting", "/reports/orders", "POST", {"orderId": order_id}, 422)
        self.request("product", f"/products/{product_id}", "PUT",
                     {"name": product["name"], "price": 190000, "costPrice": 100000})
        report = self.request("reporting", "/reports/orders", "POST", {"orderId": order_id}, 201)
        assert not report["historicalPrices"]
        assert (report["totalRevenue"], report["totalCost"], report["totalProfit"]) == (300000, 200000, 100000)
        row = self.request("reporting", "/reports/products", "POST", {"orderId": order_id, "productId": product_id})
        assert self.request("reporting", f"/reports/products/{row['id']}") == row
        assert not row["historicalPrices"]
        assert all(row["productId"] != product_id for row in self.request("reporting", "/reports/products/summary"))
        self.request("reporting", f"/reports/products/{row['id']}", "DELETE", expected=204)
        self.request("reporting", f"/reports/orders/{report['id']}", expected=404)
        row = self.request("reporting", "/reports/products", "POST",
                           {"orderId": order_id, "productId": product_id}, 201)
        self.request("reporting", f"/reports/orders/{row['orderReportId']}", "DELETE", expected=204)
        self.request("reporting", f"/reports/products/{row['id']}", expected=404)
        self.pass_case("TH5 report creation, read and deletion; legacy estimates stay outside TH6 totals")

        self.request("order", f"/orders/{order_id}", "DELETE", expected=204)
        self.request("order", f"/orders/{order_id}", expected=404)
        self.request("order", f"/order_items/{order['items'][0]['id']}", expected=404)
        assert self.stock(product_id) == 8
        sql = f"""
            USE order_db;
            INSERT INTO orders (customer_name, customer_email, total_amount, status, created_at, updated_at)
            VALUES ('TH4 before upgrade', 'before@example.com', 145000, 'pending', NOW(), NOW());
            SET @old_order = LAST_INSERT_ID();
            INSERT INTO order_items (order_id, product_id, product_name, quantity, unit_price, total_price)
            VALUES (@old_order, {product_id}, 'Original product name', 1, 145000, 145000);
            SELECT @old_order;
        """
        old_id = int(subprocess.check_output([*self.mysql_client, "-N", "-e", sql]).strip())
        older = self.transition(old_id, "completed")
        assert older["items"][0]["unitCost"] is None and older["items"][0]["unitPrice"] == 145000
        self.transition(old_id, "completed")
        assert self.stock(product_id) == 7
        self.request("order", f"/orders/{old_id}", "DELETE", expected=204)
        direct = self.order((product_id, 1))
        assert direct["items"][0]["unitCost"] == 100000
        self.transition(direct["id"], "completed")
        self.transition(direct["id"], "completed")
        assert all(report["orderId"] != direct["id"] for report in self.request("reporting", "/reports/orders"))
        self.request("order", f"/orders/{direct['id']}", "DELETE", expected=204)
        assert self.stock(product_id) == 6
        self.request("product", f"/products/{product_id}", "DELETE", expected=204)
        self.request("product", f"/products/{product_id}", expected=404)
        self.pass_case("TH4 pre-upgrade rows, completed order deletion, item cleanup and product deletion")



def run_th4_newman(system, newman):
    collection = json.loads((ROOT / "postman_collection.json").read_text(encoding="utf-8"))
    services = {3000: "auth", 3001: "product", 3002: "order"}
    for item in collection["item"]:
        request = item["request"]
        url = urlsplit(request["url"])
        if url.scheme != "http" or url.hostname != "localhost" or url.port not in services:
            raise ValueError(f"Unexpected TH4 request URL: {item['name']}")
        request["url"] = system.url(services[url.port]) + url.path
        if url.query:
            request["url"] += "?" + url.query
    isolated_collection = system.output / "th4-isolated.postman_collection.json"
    isolated_collection.write_text(json.dumps(collection, ensure_ascii=False), encoding="utf-8")
    subprocess.run(["node", str(newman.resolve()), "run", str(isolated_collection)], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--mysql-bin", required=True, type=Path)
    parser.add_argument("--mysql-port", default=13306, type=int)
    parser.add_argument("--base-port", default=13000, type=int)
    parser.add_argument("--java", default="java")
    parser.add_argument("--newman", type=Path, help="Optional path to Newman bin/newman.js")
    parser.add_argument("--newman-th4-only", action="store_true",
                        help="Run only Newman TH4 on fresh isolated services; requires --newman")
    parser.add_argument("--browser", type=Path, help="Optional Chromium executable; requires --base-port 3000")
    parser.add_argument("--playwright", type=Path, help="Optional path to the playwright-core package")
    if "--browser" in sys.argv and "--base-port" not in sys.argv:
        parser.set_defaults(base_port=3000)
    args = parser.parse_args()
    if args.newman_th4_only and (not args.newman or args.browser):
        parser.error("--newman-th4-only requires --newman and cannot be combined with --browser")
    if args.browser and args.base_port != 3000:
        parser.error("--browser requires service ports 3000–3003")
    if args.browser:
        check_port(3004)
    system = System(args)
    try:
        system.start_mysql()
        for name in MODULES:
            system.start_service(name, wait=False)
        for name in MODULES:
            system.wait_service(name)
        if args.newman_th4_only:
            run_th4_newman(system, args.newman)
            return
        system.seed_demo()
        system.run()
        if args.newman:
            postman = ROOT / "postman"
            command = ["node", str(args.newman.resolve()), "run", str(postman / "SOA_TH6_Integration.postman_collection.json"),
                       "-e", str(postman / "SOA_TH6_Local.postman_environment.json")]
            for name in MODULES:
                command.extend(["--env-var", f"{name}_base_url={system.url(name)}"])
            subprocess.run(command, check=True)
        if args.browser:
            frontend = system.launch("frontend", [sys.executable, "-m", "http.server", "3004", "--bind",
                                     "127.0.0.1", "--directory", str(ROOT / "frontend")])
            def frontend_ready():
                try:
                    with urlopen("http://127.0.0.1:3004", timeout=1) as response:
                        return response.status == 200
                except OSError:
                    return False
            wait_for(frontend_ready, frontend, "frontend")
            env = os.environ.copy()
            env["TH6_BROWSER_EXECUTABLE"] = str(args.browser.resolve())
            if args.playwright:
                env["TH6_PLAYWRIGHT_MODULE"] = str(args.playwright.resolve())
            subprocess.run(["node", str(ROOT / "scripts/th6_browser.cjs")], env=env, check=True)
        print(f"HTTP checks: {system.passed} passed, 0 failed", flush=True)
    finally:
        system.close()


if __name__ == "__main__":
    main()
