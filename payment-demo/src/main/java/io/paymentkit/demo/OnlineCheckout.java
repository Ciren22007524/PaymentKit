package io.paymentkit.demo;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnProperty(name = "ecpay.enabled", havingValue = "true")
class OnlineCheckout {
    private static final Set<String> SUPPORTED = Set.of("Credit", "ATM", "CVS");
    private final JdbcTemplate db;
    private final EcpayGateway gateway;
    private final List<String> methods;

    record Order(String id, long amount, String method, String status, String tradeId,
                 Instant createdAt, String checkoutUrl, boolean checkoutAvailable) {}

    OnlineCheckout(JdbcTemplate db, EcpayGateway gateway, @Value("${ecpay.methods}") String configuredMethods) {
        this.db = db;
        this.gateway = gateway;
        this.methods = Arrays.stream(configuredMethods.split(",", -1)).map(String::strip).distinct().toList();
        if (!SUPPORTED.containsAll(methods)) throw new IllegalArgumentException("Expected ECPay methods Credit, ATM or CVS");
    }

    List<String> methods() { return methods; }

    Order create(long amount, String method) {
        if (method == null || !methods.contains(method) || amount < 1 || amount > 1_000_000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String id = "PK" + UUID.randomUUID().toString().replace("-", "").substring(0, 18);
        db.update("INSERT INTO online_order (id,merchant_id,amount,method,status,created_at) VALUES (?,?,?,?,'PENDING',?)",
                id, gateway.merchantId(), amount, method, OffsetDateTime.now(ZoneOffset.UTC));
        return get(id);
    }

    Order get(String id) {
        return db.query("SELECT * FROM online_order WHERE id=? AND merchant_id=?", this::mapOrder, id, gateway.merchantId())
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    List<Order> list() {
        return db.query("SELECT * FROM online_order WHERE merchant_id=? ORDER BY created_at DESC LIMIT 100",
                this::mapOrder, gateway.merchantId());
    }

    private Order mapOrder(ResultSet row, int index) throws SQLException {
        String id = row.getString("id");
        String method = row.getString("method");
        String status = row.getString("status");
        return new Order(id, row.getLong("amount"), method, status,
                row.getString("trade_id"), row.getObject("created_at", OffsetDateTime.class).toInstant(),
                gateway.link(id), "PENDING".equals(status) && methods.contains(method));
    }

    Map<String, String> form(Order order) {
        return gateway.checkout(order.id(), order.amount(), order.method(), order.createdAt());
    }

    boolean notify(Map<String, String> fields) {
        if (!gateway.authentic(fields)) return false;
        String id = fields.get("MerchantTradeNo");
        if (id == null || !id.matches("PK[0-9a-f]{18}")) return false;
        Order order;
        try {
            order = get(id);
        } catch (ResponseStatusException e) {
            return false;
        }
        if (!matchesOrder(order, fields)) return false;
        // Dashboard simulations and non-success notifications cannot settle an order.
        if (!"1".equals(fields.get("RtnCode")) || !"0".equals(fields.get("SimulatePaid"))) return true;
        return recordPaid(order, fields.get("TradeNo"));
    }

    Order reconcile(String id) {
        Order order = get(id);
        if ("PAID".equals(order.status())) return order;
        Map<String, String> result = gateway.query(id);
        if (gateway.authentic(result) && matchesOrder(order, result) && "1".equals(result.get("TradeStatus")))
            recordPaid(order, result.get("TradeNo"));
        return get(id);
    }

    private boolean matchesOrder(Order order, Map<String, String> fields) {
        String type = fields.getOrDefault("PaymentType", "");
        return order.id().equals(fields.get("MerchantTradeNo"))
                && Long.toString(order.amount()).equals(fields.get("TradeAmt"))
                && (type.equals(order.method()) || type.startsWith(order.method() + "_"));
    }

    private boolean recordPaid(Order order, String tradeId) {
        if (tradeId == null || !tradeId.matches("[A-Za-z0-9]{1,20}")) return false;
        db.update("UPDATE online_order SET status='PAID', trade_id=? WHERE id=? AND merchant_id=? AND status='PENDING'",
                tradeId, order.id(), gateway.merchantId());
        return tradeId.equals(get(order.id()).tradeId());
    }
}
