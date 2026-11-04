package io.paymentkit.linepay;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Conservative Offline v4 adapter. Enable only after validating the merchant's API contract.
 * Unknown/error responses are never interpreted as proof that a debit did not occur.
 */
public final class LinePayOfflineV4 implements LinePayOffline {
    private final LinePayClient client;
    public LinePayOfflineV4(LinePayClient client) { this.client = client; }

    @Override public Result pay(Payment payment) {
        try {
            return paymentResult(client.post("/v4/payments/oneTimeKeys/pay", Map.of(
                    "amount", payment.amount(), "currency", payment.currency(), "orderId", payment.orderId(),
                    "oneTimeKey", payment.oneTimeKey(), "productName", "PaymentKit", "capture", true)), payment.orderId());
        } catch (LinePayClient.TransportException e) { return Result.unknown(); }
    }
    @Override public Result findPayment(String orderId) {
        try {
            JsonNode response = client.get("/v4/payments?orderId=" + encode(orderId));
            if (!"0000".equals(response.path("returnCode").asText()) || !response.path("info").isArray()) return Result.unknown();
            Result found = null;
            for (JsonNode item : response.path("info")) {
                if (orderId.equals(item.path("orderId").asText()) && "PAYMENT".equals(item.path("transactionType").asText())) {
                    if (found != null) return Result.unknown(); // Ambiguity must be resolved manually.
                    found = completedPayment(item, orderId);
                }
            }
            return found == null ? Result.unknown() : found;
        } catch (LinePayClient.TransportException e) { return Result.unknown(); }
    }
    @Override public Result refund(String transactionId, long amount) {
        if (transactionId == null || !transactionId.matches("[0-9]+") || amount <= 0) throw new IllegalArgumentException("Invalid refund input");
        try {
            client.post("/v4/payments/" + transactionId + "/refund", Map.of("refundAmount", amount));
            // The response does not independently prove the refunded amount/currency. Query it before completing.
            return Result.unknown();
        } catch (LinePayClient.TransportException e) { return Result.unknown(); }
    }
    @Override public Result findRefund(String orderId, String transactionId, long amount) {
        // Refund lookup/association semantics require merchant-contract verification. Fail closed.
        return Result.unknown();
    }
    private Result paymentResult(JsonNode response, String orderId) {
        if (!"0000".equals(response.path("returnCode").asText())) return Result.unknown();
        return completedPayment(response.path("info"), orderId);
    }
    private Result completedPayment(JsonNode info, String orderId) {
        String id = info.path("transactionId").asText();
        if (!id.matches("[0-9]+") || !orderId.equals(info.path("orderId").asText())
                || !info.path("currency").isTextual() || !info.path("payInfo").isArray() || info.path("payInfo").isEmpty())
            return Result.unknown();
        long amount = 0;
        try {
            for (JsonNode entry : info.path("payInfo")) {
                JsonNode value = entry.path("amount");
                if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() <= 0) return Result.unknown();
                amount = Math.addExact(amount, value.longValue());
            }
        } catch (ArithmeticException e) { return Result.unknown(); }
        return new Result(Outcome.COMPLETED, id, amount, info.path("currency").asText(), "0000");
    }
    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
