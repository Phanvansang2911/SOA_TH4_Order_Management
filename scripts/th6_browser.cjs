// Optional browser smoke test. Run through th6_e2e.py on the default service ports.
const assert = require("node:assert/strict");
const { chromium } = require(process.env.TH6_PLAYWRIGHT_MODULE || "playwright-core");
const { randomUUID } = require("node:crypto");

(async () => {
    const browser = await chromium.launch({
        executablePath: process.env.TH6_BROWSER_EXECUTABLE,
        headless: true
    });
    const page = await browser.newPage({viewport: {width: 1120, height: 800}});
    try {
        page.on("pageerror", error => console.error(error));
        await page.goto("http://127.0.0.1:3004");
        const login = page.locator("#auth-form");
        const email = randomUUID() + "@example.com";
        const password = randomUUID();
        await login.getByRole("button", {name: "Tạo tài khoản mới"}).click();
        await login.getByLabel("Email").fill(email);
        await login.getByLabel("Mật khẩu").fill(password);
        await login.getByRole("button", {name: "Đăng ký", exact: true}).click();
        await page.getByText("Đăng ký thành công.").waitFor();
        await login.getByRole("button", {name: "Đăng nhập", exact: true}).click();
        await page.getByRole("heading", {name: "Sản phẩm", exact: true}).waitFor();

        const token = await page.evaluate(() => sessionStorage.getItem("soa.token"));
        assert.ok(token);
        const productName = "Bàn phím trình duyệt " + randomUUID().slice(0, 8);
        const product = await page.request.post("http://127.0.0.1:3001/products", {
            headers: {Authorization: "Bearer " + token},
            data: {name: productName, price: 150000, costPrice: 100000, quantity: 100}
        });
        assert.equal(product.status(), 201);
        const fixture = await product.json();
        assert.equal(fixture.name, productName);

        await page.reload();
        await page.getByRole("searchbox").fill(productName);
        const card = page.locator(".product-card").filter({hasText: productName});
        await card.getByRole("spinbutton").fill("2");
        await card.getByRole("button", {name: "Thêm vào giỏ"}).click();
        await page.getByRole("link", {name: "Giỏ hàng 2"}).click();
        await page.getByRole("link", {name: "Đặt hàng", exact: true}).click();

        const checkout = page.locator("#checkout-form");
        await checkout.getByLabel("Họ và tên").fill("Khách kiểm thử giao diện");
        await checkout.getByRole("button", {name: "Xác nhận đặt hàng"}).click();
        const detail = page.locator("#order-detail");
        await detail.getByRole("button", {name: "Giả lập thanh toán"}).click();
        await detail.getByRole("button", {name: "Giả lập vận chuyển"}).click();
        await detail.getByRole("button", {name: "Hoàn thành đơn"}).click();
        await detail.getByText("Hoàn thành", {exact: true}).waitFor();

        await page.getByRole("link", {name: "Báo cáo", exact: true}).click();
        const row = page.locator("#product-report tr").filter({hasText: productName});
        await row.waitFor();
        const cells = await row.getByRole("cell").allTextContents();
        assert.deepEqual(cells.slice(0, 2), [productName, "2"]);
        assert.match(cells[2], /300.000/);
        assert.match(cells[3], /200.000/);
        assert.match(cells[4], /100.000/);
        await page.setViewportSize({width: 390, height: 844});
        assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), 390);
        await page.getByRole("button", {name: "Đăng xuất"}).click();
        await login.getByRole("button", {name: "Đăng nhập", exact: true}).waitFor();
        assert.equal(await page.evaluate(() => sessionStorage.getItem("soa.token")), null);
        console.log("PASS browser: register, login, cart, checkout, completion, live reports, mobile, logout");
    } catch (error) {
        console.error(await page.locator("main").innerText({timeout: 1000}).catch(() => "No visible frontend output"));
        throw error;
    } finally {
        await browser.close();
    }
})().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
