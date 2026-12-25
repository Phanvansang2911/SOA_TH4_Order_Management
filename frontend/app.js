import {API} from "./config.js";

const byId = id => document.getElementById(id);
const money = new Intl.NumberFormat("vi-VN", {style: "currency", currency: "VND", maximumFractionDigits: 2});
const date = new Intl.DateTimeFormat("vi-VN", {dateStyle: "short", timeStyle: "short"});
const sections = ["products", "cart", "checkout", "orders", "reports"];
const statuses = {
  pending: "Chờ thanh toán", paid: "Đã thanh toán", shipping: "Đang vận chuyển",
  completed: "Hoàn thành", cancelled: "Đã hủy"
};
const next = {pending: ["paid", "Giả lập thanh toán"], paid: ["shipping", "Giả lập vận chuyển"],
  shipping: ["completed", "Hoàn thành đơn"]};
const cart = new Map();
let bearer = sessionStorage.getItem("soa.token");
let products = [];
let orders = [];
let selectedOrder;
let registration = false;
let checkoutAttempt;
let loading = 0;
let viewVersion = 0;

function escape(value) {
  return String(value ?? "").replace(/[&<>"']/g, character =>
    ({"&":"&amp;", "<":"&lt;", ">":"&gt;", '"':"&quot;", "'":"&#39;"})[character]);
}

function notice(message, kind = "success") {
  const target = byId("notice");
  target.textContent = message;
  target.dataset.kind = kind;
  target.hidden = !message;
}

async function api(service, path, {method = "GET", data, token = true, key} = {}) {
  const headers = {};
  if (token && bearer) headers.Authorization = `Bearer ${bearer}`;
  if (data) headers["Content-Type"] = "application/json";
  if (key) headers["Idempotency-Key"] = key;
  let response;
  try {
    response = await fetch(API[service] + path, {
      method, headers, cache: "no-store", body: data ? JSON.stringify(data) : undefined,
      signal: AbortSignal.timeout(25000)
    });
  } catch {
    throw new Error("Không kết nối được dịch vụ. Vui lòng thử lại.");
  }
  const result = response.status === 204 ? null : await response.json().catch(() => null);
  if (!response.ok) {
    if (response.status === 401 && token) logout();
    const detail = result?.error ?? result?.message ?? result?.detail ?? `HTTP ${response.status}`;
    throw new Error(Array.isArray(detail) ? detail.join(" · ") : detail);
  }
  return result;
}

async function busy(action, controls = []) {
  const previouslyDisabled = controls.map(control => control.disabled);
  controls.forEach(control => control.disabled = true);
  byId("loading").hidden = ++loading === 0;
  try {
    await action();
  } catch (failure) {
    notice(failure.message, "error");
  } finally {
    byId("loading").hidden = --loading === 0;
    controls.forEach((control, index) => control.disabled = previouslyDisabled[index]);
  }
}

function logout() {
  bearer = null;
  sessionStorage.removeItem("soa.token");
  sessionStorage.removeItem("soa.email");
  cart.clear();
  products = [];
  orders = [];
  selectedOrder = null;
  checkoutAttempt = null;
  byId("checkout-form").reset();
  byId("auth-form").reset();
  notice("");
  updateCartCount();
  void route();
}

function updateCartCount() {
  byId("cart-count").textContent = [...cart.values()].reduce((total, line) => total + line.quantity, 0);
}

function table(headings, rows, empty = "Chưa có dữ liệu.") {
  if (!rows.length) return `<p class="empty">${escape(empty)}</p>`;
  return `<div class="table-wrap"><table><thead><tr>${headings.map(title =>
    `<th scope="col">${escape(title)}</th>`).join("")}</tr></thead><tbody>${rows.map(row =>
    `<tr>${row.map(cell => `<td>${cell}</td>`).join("")}</tr>`).join("")}</tbody></table></div>`;
}

function productCards() {
  const query = byId("search").value.normalize().toLocaleLowerCase("vi").trim();
  const filtered = products.filter(product => product.name.normalize().toLocaleLowerCase("vi").includes(query));
  byId("product-count").textContent = `${filtered.length} sản phẩm`;
  byId("catalog").innerHTML = filtered.map(product => {
    const stock = product.quantity ?? 0;
    const remaining = Math.max(0, stock - (cart.get(product.id)?.quantity ?? 0));
    return `<article class="product-card">
      <h3>${escape(product.name)}</h3><p>${escape(product.description)}</p>
      <div class="price"><strong>${money.format(product.price)}</strong>
        <span class="badge ${stock ? "" : "sold-out"}">${stock ? `Còn ${stock}` : "Hết hàng"}</span></div>
      <form data-product="${product.id}">
        <label>Số lượng <input type="number" min="1" max="${remaining}" value="1" required ${remaining ? "" : "disabled"}></label>
        <button ${remaining ? "" : "disabled"}>${remaining ? "Thêm vào giỏ" : stock ? "Đã chọn hết" : "Hết hàng"}</button>
      </form></article>`;
  }).join("") || '<p class="empty">Không tìm thấy sản phẩm.</p>';
}

function cartRows(editable) {
  return [...cart.values()].map(({product, quantity}) => {
    const stock = product.quantity ?? 0;
    const count = editable
      ? `<input type="number" min="1" max="${stock}" value="${quantity}" data-quantity="${product.id}" aria-label="Số lượng ${escape(product.name)}">`
      : quantity;
    return [escape(product.name), money.format(product.price), count, money.format(product.price * quantity),
      ...(editable ? [`<button type="button" class="text-button danger" data-remove="${product.id}">Xóa</button>`] : [])];
  });
}

function cartTotal() {
  return money.format([...cart.values()].reduce((total, line) => total + line.product.price * line.quantity, 0));
}

function renderCart() {
  const rows = cartRows(true);
  byId("cart-content").innerHTML = `<div class="panel">
    ${table(["Sản phẩm", "Đơn giá", "Số lượng", "Thành tiền", "Thao tác"], rows, "Giỏ hàng đang trống.")}
    ${rows.length ? `<div class="total"><strong>Tổng tiền ${cartTotal()}</strong><a href="#checkout" class="button">Đặt hàng</a></div>` : ""}
    </div>`;
}

function renderCheckout() {
  byId("checkout-content").innerHTML = `<h2>Đơn hàng của bạn</h2>
    ${table(["Sản phẩm", "Giá bán", "SL", "Thành tiền"], cartRows(false))}
    <div class="total"><strong>Tổng thanh toán</strong><strong>${cartTotal()}</strong></div>`;
  const form = byId("checkout-form");
  form.elements.customerEmail.value ||= sessionStorage.getItem("soa.email") ?? "";
}

function orderStatus(status) {
  return `<span class="badge" data-status="${escape(status)}">${escape(statuses[status] ?? status)}</span>`;
}

function renderOrders() {
  byId("order-list").innerHTML = `<div class="panel">${table(
    ["Mã đơn", "Khách hàng", "Tổng tiền", "Ngày tạo", "Trạng thái", "Chi tiết"],
    orders.map(order => [`#${order.id}`, `${escape(order.customerName)}<small>${escape(order.customerEmail)}</small>`,
      money.format(order.totalAmount), order.createdAt ? date.format(new Date(order.createdAt)) : "—",
      orderStatus(order.status), `<button class="secondary" data-open="${order.id}">Xem</button>`]),
    "Chưa có đơn hàng.")}</div>`;
}

function renderOrder(order) {
  const target = byId("order-detail");
  const missingCost = order.items.some(item => item.unitCost == null);
  const transition = order.status === "completed"
    ? ["report", missingCost ? "Tạo báo cáo TH5" : "Đồng bộ báo cáo"]
    : next[order.status];
  const cancellable = ["pending", "paid"].includes(order.status);
  target.innerHTML = `<h2>Đơn #${order.id} · ${orderStatus(order.status)}</h2>
    <p>${escape(order.customerName)} · ${escape(order.customerEmail)}</p>
    ${missingCost ? "<p>Đơn thiếu giá vốn lịch sử. Các khoản ước tính không được tính vào dashboard.</p>" : ""}
    ${table(["Sản phẩm", "Số lượng", "Đơn giá", "Thành tiền"], order.items.map(item =>
      [escape(item.productName), item.quantity, money.format(item.unitPrice), money.format(item.totalPrice)]))}
    <div class="total"><strong>Tổng tiền</strong><strong>${money.format(order.totalAmount)}</strong></div>
    <div class="actions">
      ${transition ? `<button data-status="${transition[0]}">${transition[1]}</button>` : ""}
      ${cancellable ? '<button class="secondary danger" data-status="cancelled">Hủy đơn</button>' : ""}
    </div>`;
  target.hidden = false;
}

function chart(target, rows, formatter) {
  const max = Math.max(1, ...rows.map(row => row.value));
  target.innerHTML = rows.map(row => `<div class="bar-row">
    <span>${escape(row.label)}</span>
    <div class="bar-track" aria-hidden="true"><div class="bar" style="width:${Math.max(0, row.value / max * 100)}%"></div></div>
    <strong>${formatter(row.value)}</strong></div>`).join("") || '<p class="empty">Chưa có số liệu.</p>';
}

function renderReports(allOrders, allReports, sales) {
  const reports = allReports.filter(report => report.historicalPrices);
  const completed = allOrders.filter(order => order.status === "completed");
  const sum = (rows, property) => rows.reduce((total, row) => total + row[property], 0);
  const metrics = [["Tổng số đơn", allOrders.length], ["Đơn hoàn thành", completed.length],
    ["Sản phẩm đã bán", sum(sales, "totalSold")], ["Doanh thu", money.format(sum(reports, "totalRevenue"))],
    ["Giá vốn", money.format(sum(reports, "totalCost"))], ["Lợi nhuận gộp", money.format(sum(reports, "totalProfit"))]];
  byId("metrics").innerHTML = metrics.map(([label, value]) =>
    `<div class="metric"><span>${label}</span><strong>${value}</strong></div>`).join("");
  const reportOrderIds = new Set(allReports.map(report => report.orderId));
  const waiting = completed.filter(order => !reportOrderIds.has(order.id));
  const legacy = allReports.length - reports.length;
  const messages = [];
  if (waiting.length) messages.push(`${waiting.length} đơn hoàn thành còn chờ báo cáo. Mở chi tiết đơn để tạo hoặc đồng bộ báo cáo.`);
  if (legacy) messages.push(`${legacy} báo cáo TH5 thiếu xác minh giá vốn lịch sử được loại khỏi thống kê.`);
  if (messages.length) notice(messages.join(" "), "error");
  byId("order-report").innerHTML = table(["Đơn", "Báo cáo", "Doanh thu", "Giá vốn", "Lợi nhuận"],
    reports.map(report => [`#${report.orderId}`, `#${report.id}`, money.format(report.totalRevenue),
      money.format(report.totalCost), money.format(report.totalProfit)]));
  byId("product-report").innerHTML = table(["Sản phẩm", "Đã bán", "Doanh thu", "Giá vốn", "Lợi nhuận"],
    sales.map(row => [escape(row.productName ?? `#${row.productId}`), row.totalSold, money.format(row.revenue),
      money.format(row.cost), money.format(row.profit)]));
  chart(byId("revenue-chart"), [...reports].sort((a, b) => b.id - a.id).slice(0, 6).reverse()
    .map(report => ({label: `Đơn #${report.orderId}`, value: report.totalRevenue})), value => money.format(value));
  chart(byId("sales-chart"), sales.slice(0, 6)
    .map(row => ({label: row.productName ?? `#${row.productId}`, value: row.totalSold})), value => value);
}

async function route() {
  const version = ++viewVersion;
  const hash = location.hash.slice(1);
  let section = sections.includes(hash) ? hash : "products";
  if (section === "checkout" && !cart.size) section = "cart";
  byId("navigation").hidden = !bearer;
  byId("logout").hidden = !bearer;
  byId("auth").hidden = Boolean(bearer);
  for (const name of sections) byId(name).hidden = !bearer || section !== name;
  document.querySelectorAll("nav a").forEach(link => {
    if (link.hash === `#${section}` || section === "checkout" && link.hash === "#cart") {
      link.setAttribute("aria-current", "page");
    } else link.removeAttribute("aria-current");
  });
  if (!bearer) return;
  if (section === "cart") renderCart();
  if (section === "checkout") renderCheckout();
  if (section === "products") await busy(async () => {
    const current = await api("product", "/products");
    if (version !== viewVersion) return;
    products = current;
    const currentById = new Map(current.map(product => [product.id, product]));
    for (const [id, line] of cart) {
      if (currentById.has(id)) line.product = currentById.get(id);
    }
    productCards();
  });
  if (section === "orders") await refreshOrders(version);
  if (section === "reports") await busy(async () => {
    const result = await Promise.all([
      api("order", "/orders"), api("reporting", "/reports/orders"),
      api("reporting", "/reports/products/summary")
    ]);
    if (version === viewVersion) renderReports(...result);
  }, [byId("reload-report")]);
}

async function refreshOrders(version = viewVersion) {
  await busy(async () => {
    const current = await api("order", "/orders");
    if (version !== viewVersion) return;
    orders = [...current].sort((a, b) => b.id - a.id);
    renderOrders();
    const order = orders.find(order => order.id === selectedOrder);
    if (order) renderOrder(order);
    else byId("order-detail").hidden = true;
  });
}

function setRegistration(enabled) {
  registration = enabled;
  byId("auth-title").textContent = byId("auth-submit").textContent = registration ? "Đăng ký" : "Đăng nhập";
  byId("auth-toggle").textContent = registration ? "Đã có tài khoản? Đăng nhập" : "Tạo tài khoản mới";
  byId("auth-form").elements.password.autocomplete = registration ? "new-password" : "current-password";
  notice("");
}
byId("auth-toggle").addEventListener("click", () => setRegistration(!registration));
byId("auth-form").addEventListener("submit", event => {
  event.preventDefault();
  const data = Object.fromEntries(new FormData(event.currentTarget));
  void busy(async () => {
    if (registration) {
      await api("auth", "/register", {method: "POST", data, token: false});
      setRegistration(false);
      notice("Đăng ký thành công. Bạn có thể đăng nhập.");
      return;
    }
    const result = await api("auth", "/login", {method: "POST", data, token: false});
    bearer = result.access_token;
    sessionStorage.setItem("soa.token", bearer);
    sessionStorage.setItem("soa.email", data.email);
    byId("auth-form").reset();
    notice("Đăng nhập thành công.");
    if (location.hash === "#products") await route();
    else location.hash = "products";
  }, [byId("auth-submit"), byId("auth-toggle")]);
});
byId("logout").addEventListener("click", logout);
byId("search").addEventListener("input", productCards);

byId("catalog").addEventListener("submit", event => {
  const form = event.target.closest("form[data-product]");
  if (!form) return;
  event.preventDefault();
  const product = products.find(product => product.id === Number(form.dataset.product));
  const units = Number(form.querySelector("input").value);
  const quantity = (cart.get(product.id)?.quantity ?? 0) + units;
  if (!Number.isInteger(units) || units <= 0 || quantity > product.quantity) {
    notice("Số lượng vượt tồn kho.", "error");
    return;
  }
  cart.set(product.id, {product, quantity});
  updateCartCount();
  productCards();
  notice(`Đã thêm ${units} × ${product.name} vào giỏ.`);
});
byId("cart-content").addEventListener("change", event => {
  const input = event.target.closest("[data-quantity]");
  if (!input) return;
  const line = cart.get(Number(input.dataset.quantity));
  const quantity = Number(input.value);
  if (!Number.isInteger(quantity) || quantity < 1 || quantity > line.product.quantity) {
    input.value = line.quantity;
    notice("Số lượng không hợp lệ hoặc vượt tồn kho.", "error");
    return;
  }
  line.quantity = quantity;
  updateCartCount();
  renderCart();
});
byId("cart-content").addEventListener("click", event => {
  const button = event.target.closest("[data-remove]");
  if (!button) return;
  cart.delete(Number(button.dataset.remove));
  updateCartCount();
  renderCart();
});

byId("checkout-form").addEventListener("submit", event => {
  event.preventDefault();
  if (!cart.size) return;
  const data = Object.fromEntries(new FormData(event.currentTarget));
  data.items = [...cart.values()].map(({product, quantity}) => ({productId: product.id, quantity}));
  const body = JSON.stringify(data);
  if (checkoutAttempt?.body !== body) checkoutAttempt = {body, key: crypto.randomUUID()};
  const attempt = checkoutAttempt;
  void busy(async () => {
    const order = await api("order", "/orders", {method: "POST", data, key: attempt.key});
    cart.clear();
    checkoutAttempt = null;
    updateCartCount();
    selectedOrder = order.id;
    notice(`Đã đặt đơn #${order.id}. Tổng tiền ${money.format(order.totalAmount)}.`);
    if (location.hash === "#orders") await route();
    else location.hash = "orders";
  }, [...event.currentTarget.querySelectorAll("button")]);
});

byId("order-list").addEventListener("click", event => {
  const button = event.target.closest("[data-open]");
  if (!button) return;
  const version = viewVersion;
  void busy(async () => {
    const order = await api("order", `/orders/${button.dataset.open}`);
    if (version !== viewVersion) return;
    selectedOrder = order.id;
    renderOrder(order);
    byId("order-detail").scrollIntoView({block: "nearest", behavior: "smooth"});
  }, [button]);
});
byId("order-detail").addEventListener("click", event => {
  const button = event.target.closest("button[data-status]");
  if (!button) return;
  const id = selectedOrder;
  const version = viewVersion;
  void busy(async () => {
    try {
      if (button.dataset.status === "report") {
        const report = await api("reporting", "/reports/orders", {method: "POST", data: {orderId: id}});
        notice(report.historicalPrices ? `Đã đồng bộ báo cáo đơn #${id}.`
          : `Đã lưu báo cáo ước tính TH5 cho đơn #${id}. Xem chi tiết qua API Reporting.`);
        return;
      }
      const order = await api("order", `/orders/${id}`, {method: "PUT", data: {status: button.dataset.status}});
      notice(order.status === "completed" && order.items.every(item => item.unitCost != null) ? `Đã đồng bộ báo cáo đơn #${id}.`
        : `Đơn #${id} · ${statuses[order.status]}.`);
    } finally {
      if (bearer && version === viewVersion) await refreshOrders(version);
    }
  }, [...byId("order-detail").querySelectorAll("button")]);
});
byId("reload-report").addEventListener("click", () => void route());
window.addEventListener("hashchange", () => void route());
void route();
