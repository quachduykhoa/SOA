const state = {
  token: "",
  products: [],
  cart: new Map()
};

const byId = (id) => document.getElementById(id);
const money = (value) => new Intl.NumberFormat("vi-VN", {
  style: "currency",
  currency: "VND",
  maximumFractionDigits: 0
}).format(Number(value || 0));

function showNotice(message, type = "success") {
  const notice = byId("notice");
  notice.textContent = message;
  notice.className = `notice ${type === "success" ? "" : type}`;
  notice.scrollIntoView({ behavior: "smooth", block: "nearest" });
}

async function api(path, options = {}) {
  if (!state.token) throw new Error("Hãy nhập JWT token trước.");
  const response = await fetch(path, {
    ...options,
    headers: {
      Authorization: `Bearer ${state.token}`,
      ...(options.body ? { "Content-Type": "application/json" } : {}),
      ...options.headers
    }
  });
  const text = await response.text();
  let payload;
  try { payload = text ? JSON.parse(text) : null; } catch { payload = text; }
  if (!response.ok) {
    const message = payload?.detail || payload?.message || payload || `HTTP ${response.status}`;
    throw new Error(message);
  }
  return payload;
}

function renderProducts() {
  const container = byId("products");
  container.replaceChildren();
  if (!state.products.length) {
    container.innerHTML = '<p class="muted">Chưa có sản phẩm để hiển thị.</p>';
    return;
  }
  state.products.forEach((product) => {
    const card = document.createElement("article");
    card.className = "product-card";
    const title = document.createElement("h3");
    title.textContent = product.name || `Sản phẩm #${product.id}`;
    const description = document.createElement("p");
    description.textContent = product.description || "Chưa có mô tả.";
    const meta = document.createElement("div");
    meta.className = "product-meta";
    const price = document.createElement("span");
    price.className = "price";
    price.textContent = money(product.price);
    const stock = document.createElement("span");
    stock.className = "stock";
    stock.textContent = `Còn ${product.quantity ?? 0}`;
    meta.append(price, stock);
    const form = document.createElement("form");
    form.className = "add-row";
    const quantity = document.createElement("input");
    quantity.type = "number";
    quantity.min = "1";
    quantity.max = String(product.quantity || 1);
    quantity.value = "1";
    quantity.setAttribute("aria-label", `Số lượng ${product.name}`);
    const button = document.createElement("button");
    button.className = "button primary";
    button.type = "submit";
    button.textContent = "Thêm";
    button.disabled = Number(product.quantity) <= 0;
    form.append(quantity, button);
    form.addEventListener("submit", (event) => {
      event.preventDefault();
      const amount = Number(quantity.value);
      if (!Number.isInteger(amount) || amount < 1 || amount > Number(product.quantity)) {
        showNotice("Số lượng phải lớn hơn 0 và không vượt tồn kho.", "error");
        return;
      }
      const current = state.cart.get(product.id)?.quantity || 0;
      if (current + amount > Number(product.quantity)) {
        showNotice("Số lượng trong giỏ vượt quá tồn kho.", "error");
        return;
      }
      state.cart.set(product.id, { product, quantity: current + amount });
      renderCart();
      showNotice("Đã thêm sản phẩm vào giỏ.");
    });
    card.append(title, description, meta, form);
    container.append(card);
  });
}

function renderCart() {
  const container = byId("cart");
  container.replaceChildren();
  const lines = [...state.cart.values()];
  if (!lines.length) {
    const empty = document.createElement("p");
    empty.className = "muted";
    empty.textContent = "Chưa có sản phẩm nào.";
    container.append(empty);
  }
  let total = 0;
  lines.forEach(({ product, quantity }) => {
    total += Number(product.price || 0) * quantity;
    const line = document.createElement("div");
    line.className = "cart-line";
    const name = document.createElement("span");
    name.textContent = product.name || `Sản phẩm #${product.id}`;
    const amount = document.createElement("input");
    amount.className = "cart-qty";
    amount.type = "number";
    amount.min = "1";
    amount.max = String(product.quantity);
    amount.value = String(quantity);
    amount.setAttribute("aria-label", `Số lượng ${product.name}`);
    amount.addEventListener("change", () => {
      const next = Number(amount.value);
      if (!Number.isInteger(next) || next < 1 || next > Number(product.quantity)) {
        amount.value = String(quantity);
        showNotice("Số lượng phải lớn hơn 0 và không vượt tồn kho.", "error");
        return;
      }
      state.cart.set(product.id, { product, quantity: next });
      renderCart();
    });
    const remove = document.createElement("button");
    remove.type = "button";
    remove.className = "remove-item";
    remove.setAttribute("aria-label", `Xóa ${product.name} khỏi giỏ`);
    remove.textContent = "×";
    remove.addEventListener("click", () => {
      state.cart.delete(product.id);
      renderCart();
    });
    line.append(name, amount, remove);
    container.append(line);
  });
  byId("cart-total").textContent = money(total);
}

async function loadProducts() {
  state.products = await api("/api/products");
  renderProducts();
}

async function loadReports() {
  const [orders, products] = await Promise.all([
    api("/api/reports/orders"),
    api("/api/reports/products")
  ]);
  renderReports(byId("order-reports"), orders, "orderId", ["totalRevenue", "totalCost", "totalProfit"]);
  renderReports(byId("product-reports"), products, "productId", ["totalSold", "revenue", "cost", "profit"]);
}

function renderReports(container, rows, key, fields) {
  container.replaceChildren();
  if (!rows.length) {
    container.textContent = "Chưa có dữ liệu báo cáo.";
    container.className = "report-list muted";
    return;
  }
  container.className = "report-list";
  rows.forEach((row) => {
    const item = document.createElement("div");
    item.className = "report-row";
    item.textContent = `${key}: ${row[key] ?? "—"} · ${fields.map((field) => {
      const value = row[field];
      return `${field}: ${value == null ? "—" : /revenue|cost|profit/i.test(field) ? money(value) : value}`;
    }).join(" · ")}`;
    container.append(item);
  });
}

byId("auth-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  state.token = byId("token").value.trim();
  try {
    await loadProducts();
    showNotice("Đã kết nối dịch vụ sản phẩm.");
  } catch (error) {
    showNotice(error.message, "error");
  }
});

byId("refresh-products").addEventListener("click", async () => {
  try {
    await loadProducts();
    showNotice("Đã tải lại danh sách sản phẩm.");
  } catch (error) {
    showNotice(error.message, "error");
  }
});

byId("clear-cart").addEventListener("click", () => {
  state.cart.clear();
  renderCart();
});

byId("customer-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const button = event.currentTarget.querySelector('button[type="submit"]');
  if (!state.cart.size) {
    showNotice("Vui lòng thêm ít nhất một sản phẩm vào giỏ.", "error");
    return;
  }
  button.disabled = true;
  button.textContent = "Đang xử lý…";
  try {
    const result = await api("/api/checkout", {
      method: "POST",
      body: JSON.stringify({
        customerName: byId("customer-name").value,
        customerEmail: byId("customer-email").value,
        items: [...state.cart.values()].map(({ product, quantity }) => ({
          productId: product.id,
          quantity
        }))
      })
    });
    state.cart.clear();
    event.currentTarget.reset();
    renderCart();
    await loadProducts();
    const orderId = result.order?.id;
    if (orderId) byId("status-order-id").value = orderId;
    if (result.reportMessage) {
      showNotice(`Đơn hàng #${orderId} đã tạo thành công. ${result.reportMessage}`, "warning");
    } else {
      showNotice(`Đặt hàng thành công! Mã đơn #${orderId}. Tồn kho và báo cáo đã cập nhật.`);
    }
    await loadReports();
  } catch (error) {
    showNotice(error.message, "error");
  } finally {
    button.disabled = false;
    button.textContent = "Đặt hàng";
  }
});

byId("load-reports").addEventListener("click", async () => {
  try {
    await loadReports();
    showNotice("Đã tải báo cáo bán hàng.");
  } catch (error) {
    showNotice(error.message, "error");
  }
});

byId("status-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  try {
    const id = Number(byId("status-order-id").value);
    const status = byId("order-status").value;
    await api(`/api/orders/${id}`, {
      method: "PUT",
      body: JSON.stringify({ status })
    });
    showNotice(`Đã cập nhật đơn hàng #${id} sang trạng thái ${status}.`);
  } catch (error) {
    showNotice(error.message, "error");
  }
});

byId("order-report-search").addEventListener("submit", async (event) => {
  event.preventDefault();
  try {
    const id = Number(byId("order-report-id").value);
    const report = await api(`/api/reports/orders/${id}`);
    renderReports(byId("order-reports"), [report], "orderId", ["totalRevenue", "totalCost", "totalProfit"]);
    showNotice(`Đã tải báo cáo đơn hàng #${id}.`);
  } catch (error) {
    showNotice(error.message, "error");
  }
});

byId("product-report-search").addEventListener("submit", async (event) => {
  event.preventDefault();
  try {
    const id = Number(byId("product-report-id").value);
    const report = await api(`/api/reports/products/${id}`);
    renderReports(byId("product-reports"), [report], "productId", ["totalSold", "revenue", "cost", "profit"]);
    showNotice(`Đã tải báo cáo sản phẩm #${id}.`);
  } catch (error) {
    showNotice(error.message, "error");
  }
});
