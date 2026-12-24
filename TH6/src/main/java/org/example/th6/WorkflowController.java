package org.example.th6;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api")
public class WorkflowController {

    private final RestClient products;
    private final RestClient orders;
    private final RestClient reports;
    private final ObjectMapper objectMapper;

    public WorkflowController(
            @Value("${services.products-url:http://localhost:8081}") String productsUrl,
            @Value("${services.orders-url:http://localhost:8082}") String ordersUrl,
            @Value("${services.reports-url:http://localhost:8083}") String reportsUrl,
            ObjectMapper objectMapper) {
        this.products = RestClient.builder().baseUrl(productsUrl).build();
        this.orders = RestClient.builder().baseUrl(ordersUrl).build();
        this.reports = RestClient.builder().baseUrl(reportsUrl).build();
        this.objectMapper = objectMapper;
    }

    @GetMapping("/products")
    public JsonNode getProducts(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return exchange(() -> products.get()
                .uri("/products")
                .header(HttpHeaders.AUTHORIZATION, bearer(authorization))
                .retrieve()
                .body(JsonNode.class), "Không thể tải danh sách sản phẩm");
    }

    @PostMapping("/checkout")
    public CheckoutResult checkout(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                   @RequestBody CheckoutRequest request) {
        String token = bearer(authorization);
        validateRequest(request);

        List<ProductSnapshot> snapshots = new ArrayList<>();
        for (CartItem item : request.items()) {
            JsonNode product = getProduct(item.productId(), token);
            int available = product.path("quantity").asInt(-1);
            if (available < item.quantity()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Sản phẩm \"" + product.path("name").asText() + "\" chỉ còn "
                                + Math.max(available, 0) + " sản phẩm.");
            }
            snapshots.add(new ProductSnapshot(product, item.quantity()));
        }

        JsonNode order = exchange(() -> orders.post()
                .uri("/orders")
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(new OrderPayload(request.customerName().trim(), request.customerEmail().trim(),
                        request.items().stream()
                                .map(item -> new OrderLine(item.productId(), item.quantity()))
                                .toList()))
                .retrieve()
                .body(JsonNode.class), "Không thể tạo đơn hàng");

        Integer orderId = order.path("id").isNumber() ? order.path("id").asInt() : null;
        List<ProductSnapshot> updated = new ArrayList<>();
        try {
            for (ProductSnapshot snapshot : snapshots) {
                updated.add(snapshot);
                updateInventory(snapshot.product(), snapshot.quantity(), token);
            }
        } catch (RuntimeException inventoryFailure) {
            List<String> compensationFailures = new ArrayList<>();
            for (int i = updated.size() - 1; i >= 0; i--) {
                ProductSnapshot snapshot = updated.get(i);
                try {
                    restoreInventory(snapshot.product(), token);
                } catch (RuntimeException rollbackFailure) {
                    compensationFailures.add(snapshot.product().path("id").asText()
                            + ": " + rollbackFailure.getMessage());
                }
            }
            if (orderId != null) {
                try {
                    orders.delete().uri("/orders/{id}", orderId).retrieve().toBodilessEntity();
                } catch (RuntimeException deleteFailure) {
                    compensationFailures.add("Không xóa được đơn hàng " + orderId
                            + ": " + deleteFailure.getMessage());
                }
            } else {
                compensationFailures.add("Không nhận được mã đơn hàng để xóa đơn vừa tạo.");
            }
            String details = compensationFailures.isEmpty()
                    ? "Đã hoàn tác các thay đổi đã xác nhận."
                    : "Cần kiểm tra thủ công: " + String.join("; ", compensationFailures);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Không cập nhật được tồn kho sau khi tạo đơn. " + details, inventoryFailure);
        }

        JsonNode report = null;
        String reportMessage = null;
        try {
            report = exchange(() -> reports.post()
                    .uri("/reports/orders")
                    .header(HttpHeaders.AUTHORIZATION, token)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new OrderReportPayload(orderId))
                    .retrieve()
                    .body(JsonNode.class), "Không thể tạo báo cáo");
        } catch (RuntimeException reportFailure) {
            reportMessage = "Đơn hàng đã được tạo và trừ kho, nhưng tạo báo cáo thất bại: "
                    + reportFailure.getMessage();
        }
        return new CheckoutResult(order, report, reportMessage);
    }

    @PutMapping("/orders/{id}")
    public JsonNode updateOrderStatus(@PathVariable Integer id,
                                      @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization,
                                      @RequestBody StatusPayload request) {
        if (request.status() == null || !Set.of("pending", "completed", "cancelled")
                .contains(request.status().toLowerCase())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Trạng thái chỉ được là pending, completed hoặc cancelled.");
        }
        return exchange(() -> orders.put()
                .uri("/orders/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, bearer(authorization))
                .contentType(MediaType.APPLICATION_JSON)
                .body(new StatusPayload(request.status().toLowerCase()))
                .retrieve()
                .body(JsonNode.class), "Không thể cập nhật trạng thái đơn hàng");
    }

    @GetMapping("/reports/orders")
    public JsonNode getOrderReports(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return getReport("/reports/orders", authorization);
    }

    @GetMapping("/reports/orders/{id}")
    public JsonNode getOrderReport(@PathVariable Integer id,
                                   @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return getReport("/reports/orders/{id}", authorization, id);
    }

    @GetMapping("/reports/products")
    public JsonNode getProductReports(@RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return getReport("/reports/products", authorization);
    }

    @GetMapping("/reports/products/{id}")
    public JsonNode getProductReport(@PathVariable Integer id,
                                     @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {
        return getReport("/reports/products/{id}", authorization, id);
    }

    private JsonNode getReport(String uri, String authorization, Object... variables) {
        return exchange(() -> reports.get()
                .uri(uri, variables)
                .header(HttpHeaders.AUTHORIZATION, bearer(authorization))
                .retrieve()
                .body(JsonNode.class), "Không thể tải báo cáo");
    }

    private JsonNode getProduct(Integer id, String token) {
        return exchange(() -> products.get()
                .uri("/products/{id}", id)
                .header(HttpHeaders.AUTHORIZATION, token)
                .retrieve()
                .body(JsonNode.class), "Không thể tải sản phẩm " + id);
    }

    private void updateInventory(JsonNode product, int quantity, String token) {
        int remaining = product.path("quantity").asInt() - quantity;
        ProductPayload updated = new ProductPayload(
                product.path("name").asText(),
                product.path("description").isNull() ? null : product.path("description").asText(),
                decimal(product.path("price")),
                remaining);
        exchange(() -> products.put()
                .uri("/products/{id}", product.path("id").asInt())
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(updated)
                .retrieve()
                .toBodilessEntity(), "Không thể cập nhật tồn kho sản phẩm "
                + product.path("id").asText());
    }

    private void restoreInventory(JsonNode product, String token) {
        ProductPayload original = new ProductPayload(
                product.path("name").asText(),
                product.path("description").isNull() ? null : product.path("description").asText(),
                decimal(product.path("price")),
                product.path("quantity").asInt());
        exchange(() -> products.put()
                .uri("/products/{id}", product.path("id").asInt())
                .header(HttpHeaders.AUTHORIZATION, token)
                .contentType(MediaType.APPLICATION_JSON)
                .body(original)
                .retrieve()
                .toBodilessEntity(), "Không thể hoàn tác tồn kho sản phẩm "
                + product.path("id").asText());
    }

    private BigDecimal decimal(JsonNode value) {
        try {
            return value.decimalValue();
        } catch (RuntimeException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    "Dữ liệu giá sản phẩm không hợp lệ.", exception);
        }
    }

    private void validateRequest(CheckoutRequest request) {
        if (request == null || request.customerName() == null || request.customerName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vui lòng nhập tên khách hàng.");
        }
        if (request.customerEmail() == null || request.customerEmail().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vui lòng nhập email khách hàng.");
        }
        if (request.items() == null || request.items().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Giỏ hàng đang trống.");
        }
        Set<Integer> productIds = new HashSet<>();
        for (CartItem item : request.items()) {
            if (item == null || item.productId() == null || item.quantity() == null || item.quantity() <= 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Mỗi sản phẩm phải có mã hợp lệ và số lượng lớn hơn 0.");
            }
            if (!productIds.add(item.productId())) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Không gửi trùng sản phẩm trong giỏ hàng.");
            }
        }
    }

    private String bearer(String authorization) {
        if (authorization == null || authorization.isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Vui lòng nhập JWT token.");
        }
        String token = authorization.trim();
        return token.regionMatches(true, 0, "Bearer ", 0, 7) ? token : "Bearer " + token;
    }

    private <T> T exchange(RequestCall<T> call, String message) {
        try {
            return call.execute();
        } catch (RestClientResponseException exception) {
            HttpStatus status = exception.getStatusCode().is4xxClientError()
                    ? HttpStatus.valueOf(exception.getStatusCode().value())
                    : HttpStatus.BAD_GATEWAY;
            throw new ResponseStatusException(status,
                    message + " (dịch vụ trả về HTTP " + exception.getStatusCode().value() + ").", exception);
        } catch (RestClientException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                    message + " (không kết nối được dịch vụ).", exception);
        }
    }

    @FunctionalInterface
    private interface RequestCall<T> {
        T execute();
    }

    public record CheckoutRequest(String customerName, String customerEmail, List<CartItem> items) {}
    public record CartItem(Integer productId, Integer quantity) {}
    public record OrderPayload(String customerName, String customerEmail, List<OrderLine> items) {}
    public record OrderLine(Integer productId, Integer quantity) {}
    public record ProductPayload(String name, String description, BigDecimal price, Integer quantity) {}
    public record StatusPayload(String status) {}
    public record OrderReportPayload(Integer orderId) {}
    public record CheckoutResult(JsonNode order, JsonNode report, String reportMessage) {}

    private record ProductSnapshot(JsonNode product, int quantity) {}
}
