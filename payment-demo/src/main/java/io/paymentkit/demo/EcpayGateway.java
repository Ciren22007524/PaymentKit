package io.paymentkit.demo;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "ecpay.enabled", havingValue = "true")
final class EcpayGateway {
    static final String ORIGIN = "https://payment-stage.ecpay.com.tw";
    static final String CHECKOUT = ORIGIN + "/Cashier/AioCheckOut/V5";
    private static final DateTimeFormatter TRADE_DATE = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")
            .withZone(ZoneId.of("Asia/Taipei"));
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final String merchantId;
    private final String key;
    private final String iv;
    private final String publicOrigin;

    EcpayGateway(@Value("${ecpay.merchant-id}") String merchantId, @Value("${ecpay.hash-key}") String key,
                 @Value("${ecpay.hash-iv}") String iv, @Value("${ecpay.public-origin}") String publicOrigin) {
        URI origin = URI.create(publicOrigin);
        if (!merchantId.matches("[0-9]{1,10}") || key.isBlank() || iv.isBlank()
                || !"https".equals(origin.getScheme()) || origin.getHost() == null || origin.getUserInfo() != null
                || origin.getQuery() != null || origin.getFragment() != null
                || !(origin.getPath().isEmpty() || "/".equals(origin.getPath())))
            throw new IllegalArgumentException("ECPay requires credentials and a public HTTPS origin");
        if ((origin.resolve("/checkout/" + "0".repeat(20)).toString()).length() > 200)
            throw new IllegalArgumentException("ECPay return URL exceeds 200 characters");
        this.merchantId = merchantId;
        this.key = key;
        this.iv = iv;
        this.publicOrigin = origin.resolve("/").toString();
    }

    Map<String, String> checkout(String orderId, long amount, String method, Instant createdAt) {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("MerchantID", merchantId);
        fields.put("MerchantTradeNo", orderId);
        fields.put("MerchantTradeDate", TRADE_DATE.format(createdAt));
        fields.put("PaymentType", "aio");
        fields.put("TotalAmount", Long.toString(amount));
        fields.put("TradeDesc", "PaymentKit order");
        fields.put("ItemName", "PaymentKit order");
        fields.put("ReturnURL", publicOrigin + "payments/ecpay/notify");
        fields.put("ClientBackURL", publicOrigin + "checkout/" + orderId);
        fields.put("ChoosePayment", method);
        fields.put("EncryptType", "1");
        fields.put("CheckMacValue", checksum(fields, key, iv));
        return fields;
    }

    String merchantId() { return merchantId; }

    String link(String orderId) { return publicOrigin + "checkout/" + orderId; }

    boolean authentic(Map<String, String> fields) {
        String mac = fields.get("CheckMacValue");
        if (fields.entrySet().stream().anyMatch(f -> !f.getKey().matches("[A-Za-z][A-Za-z0-9_]*")
                || f.getValue().contains("&"))) return false;
        return merchantId.equals(fields.get("MerchantID")) && mac != null && mac.matches("[0-9A-F]{64}")
                && MessageDigest.isEqual(mac.getBytes(StandardCharsets.US_ASCII),
                checksum(fields, key, iv).getBytes(StandardCharsets.US_ASCII));
    }

    Map<String, String> query(String orderId) {
        Map<String, String> fields = new LinkedHashMap<>(Map.of("MerchantID", merchantId, "MerchantTradeNo",
                orderId, "TimeStamp", Long.toString(Instant.now().getEpochSecond())));
        fields.put("CheckMacValue", checksum(fields, key, iv));
        String body = fields.entrySet().stream()
                .map(f -> encode(f.getKey()) + "=" + encode(f.getValue())).collect(Collectors.joining("&"));
        var request = HttpRequest.newBuilder(URI.create(ORIGIN + "/Cashier/QueryTradeInfo/V5"))
                .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 200 && response.body().length() <= 16_384) return parseForm(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException | IllegalArgumentException ignored) {
            // Keep the durable status unchanged if the gateway cannot be reached or decoded.
        }
        return Map.of();
    }

    static Map<String, String> parseForm(String body) {
        Map<String, String> fields = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String pair : body.split("&", -1)) {
            int equals = pair.indexOf('=');
            if (equals < 1) throw new IllegalArgumentException("Malformed payment fields");
            String name = URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
            if (fields.putIfAbsent(name, value) != null) throw new IllegalArgumentException("Duplicate payment field");
        }
        // Business validation uses the provider's canonical key names.
        return Map.copyOf(fields);
    }

    static String checksum(Map<String, String> fields, String key, String iv) {
        Map<String, String> sorted = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        sorted.putAll(fields);
        sorted.remove("CheckMacValue");
        StringBuilder plain = new StringBuilder("HashKey=").append(key);
        sorted.forEach((name, value) -> plain.append('&').append(name).append('=').append(value));
        plain.append("&HashIV=").append(iv);
        String normalized = encode(plain.toString()).toLowerCase(Locale.ROOT)
                .replace("%21", "!").replace("%28", "(").replace("%29", ")");
        try {
            return HexFormat.of().withUpperCase().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
}
