package io.paymentkit.linepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.MissingNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** LINE Pay Offline v4 for TWD merchants using automatic capture. */
public final class LinePayOfflineV4 implements LinePayOffline {
    private static final Set<String> PAYMENT_DECLINES = Set.of("1101", "1102", "1110", "1133", "1142");
    private final LinePayClient client;

    public LinePayOfflineV4(LinePayClient client) { this.client = client; }

    @Override public Result pay(Payment payment) {
        var product = Map.of("name", "PaymentKit", "quantity", 1, "price", payment.amount());
        var pack = Map.of("id", "checkout", "amount", payment.amount(), "products", List.of(product));
        try {
            JsonNode response = client.post("/v4/payments/oneTimeKeys/pay", Map.of(
                    "amount", payment.amount(), "currency", payment.currency(), "orderId", payment.orderId(),
                    "oneTimeKey", payment.oneTimeKey(), "packages", List.of(pack)));
            String code = response.path("returnCode").asText();
            if (PAYMENT_DECLINES.contains(code)) return declined(code);
            if (!"0000".equals(code)) return Result.unknown();
            return completedPayment(response.path("info"), payment.orderId());
        } catch (LinePayClient.TransportException e) { return Result.unknown(); }
    }

    @Override public Result findPayment(String orderId) {
        try {
            JsonNode response = client.get(orderPath(orderId) + "/check");
            JsonNode info = response.path("info");
            if (!success(response) || !orderId.equals(info.path("orderId").textValue())) return Result.unknown();
            String status = info.path("status").asText();
            return switch (status) {
                case "COMPLETE" -> completedPayment(info, orderId);
                case "FAIL", "CANCEL" -> declined(status);
                default -> Result.unknown();
            };
        } catch (LinePayClient.TransportException e) { return Result.unknown(); }
    }

    @Override public Result refund(String transactionId, long amount) {
        validateRefund(transactionId, amount);
        try {
            JsonNode payment = paymentDetails("transactionId=" + transactionId, null, transactionId);
            String orderId = payment.path("orderId").textValue();
            return orderId == null || orderId.isBlank() ? Result.unknown()
                    : sendRefund(orderId, transactionId, amount, Map.of("refundAmount", amount));
        } catch (LinePayClient.TransportException e) { return Result.unknown(); }
    }

    @Override public Result refundFull(String orderId, String transactionId, long amount) {
        validateRefund(transactionId, amount);
        return sendRefund(orderId, transactionId, amount, Map.of());
    }

    private Result sendRefund(String orderId, String transactionId, long amount, Map<String, Long> body) {
        try {
            JsonNode response = client.post(orderPath(orderId) + "/refund", body);
            String code = response.path("returnCode").asText();
            if ("1163".equals(code)) return declined(code);
            if (!"0000".equals(code) && !"1164".equals(code) && !"1165".equals(code)) return Result.unknown();
            String refundId = transactionId(response.path("info").path("refundTransactionId"));
            if ("0000".equals(code) && refundId == null) return Result.unknown();
            return findRefund(orderId, transactionId, amount, refundId);
        } catch (LinePayClient.TransportException e) { return Result.unknown(); }
    }

    @Override public Result findRefund(String orderId, String transactionId, long amount) {
        return findRefund(orderId, transactionId, amount, null);
    }

    @Override public Result findRefund(String orderId, String transactionId, long amount, String refundId) {
        validateRefund(transactionId, amount);
        Result result;
        try {
            result = reconcileRefund(orderId, transactionId, amount, refundId);
        } catch (LinePayClient.TransportException e) { result = Result.unknown(); }
        if (result.outcome() == Outcome.UNKNOWN && refundId != null)
            return new Result(Outcome.UNKNOWN, refundId, null, null, "UNKNOWN");
        return result;
    }

    private Result reconcileRefund(String orderId, String paymentId, long amount, String refundId) {
        JsonNode payment = paymentDetails("orderId=" + encode(orderId), orderId, paymentId);
        JsonNode refunds = payment.path("refundList");
        String currency = payment.path("currency").textValue();
        if (!refunds.isArray() || currency == null) return Result.unknown();
        Result found = null;
        for (JsonNode entry : refunds) {
            String id = transactionId(entry.path("refundTransactionId"));
            JsonNode value = entry.path("refundAmount");
            if (id == null || id.equals(paymentId) || !value.isIntegralNumber() || !value.canConvertToLong()) continue;
            long signedAmount = value.longValue();
            if (signedAmount == 0 || signedAmount == Long.MIN_VALUE) continue;
            long refunded = Math.abs(signedAmount); // Official examples show both signs.
            if (refundId == null ? refunded != amount : !refundId.equals(id)) continue;
            if (found != null) return Result.unknown();
            found = new Result(Outcome.COMPLETED, id, refunded, currency, "0000");
        }
        return found == null ? Result.unknown() : found;
    }

    private JsonNode paymentDetails(String query, String orderId, String paymentId) {
        JsonNode response = client.get("/v4/payments?" + query);
        JsonNode entries = response.path("info");
        if (!success(response) || !entries.isArray()) return MissingNode.getInstance();
        JsonNode found = MissingNode.getInstance();
        for (JsonNode entry : entries) {
            if (!"PAYMENT".equals(entry.path("transactionType").asText())
                    || !paymentId.equals(transactionId(entry.path("transactionId")))
                    || (orderId != null && !orderId.equals(entry.path("orderId").textValue()))) continue;
            if (!found.isMissingNode()) return MissingNode.getInstance();
            found = entry;
        }
        return found;
    }

    private Result completedPayment(JsonNode info, String orderId) {
        String id = transactionId(info.path("transactionId"));
        JsonNode payments = info.path("payInfo");
        if (id == null || info.hasNonNull("authorizationExpireDate") || !orderId.equals(info.path("orderId").textValue()) || !payments.isArray() || payments.isEmpty())
            return Result.unknown();
        long amount = 0;
        try {
            for (JsonNode entry : payments) {
                JsonNode value = entry.path("amount");
                if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) return Result.unknown();
                amount = Math.addExact(amount, value.longValue());
            }
        } catch (ArithmeticException e) { return Result.unknown(); }
        // Offline v4 pay/check examples omit currency. This adapter only submits TWD orders.
        JsonNode currency = info.path("currency");
        if (!currency.isMissingNode() && !currency.isTextual()) return Result.unknown();
        return new Result(Outcome.COMPLETED, id, amount, currency.asText("TWD"), "0000");
    }

    private static boolean success(JsonNode response) { return "0000".equals(response.path("returnCode").asText()); }
    private static Result declined(String code) { return new Result(Outcome.DECLINED, null, null, null, code); }
    private static String transactionId(JsonNode value) {
        if (!value.isIntegralNumber() && !value.isTextual()) return null;
        String id = value.asText();
        return id.matches("[1-9][0-9]{0,18}") ? id : null;
    }
    private static void validateRefund(String transactionId, long amount) {
        if (transactionId == null || !transactionId.matches("[1-9][0-9]{0,18}") || amount <= 0)
            throw new IllegalArgumentException("Invalid refund input");
    }
    private static String orderPath(String orderId) { return "/v4/payments/orders/" + encode(orderId); }
    private static String encode(String value) {
        if (value == null || value.isBlank() || value.length() > 100)
            throw new IllegalArgumentException("Invalid order ID");
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
