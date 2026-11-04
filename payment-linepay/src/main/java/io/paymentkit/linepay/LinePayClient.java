package io.paymentkit.linepay;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.ProxySelector;
import java.net.InetSocketAddress;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.UUID;

/** LINE Pay HMAC transport. Errors deliberately exclude payloads and credentials. */
public final class LinePayClient {
    private final URI base;
    private final String channelId;
    private final String secret;
    private final HttpClient http;
    private final Duration timeout;
    private final ObjectMapper json = new ObjectMapper();

    public LinePayClient(URI base, String channelId, String secret) {
        this(base, channelId, secret, defaultHttp(), Duration.ofSeconds(15));
    }
    public LinePayClient(URI base, String channelId, String secret, HttpClient http, Duration timeout) {
        if (base == null || base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null
                || base.getFragment() != null || !(base.getPath().isEmpty() || base.getPath().equals("/")))
            throw new IllegalArgumentException("Expected a server origin");
        if (!"https".equals(base.getScheme()) && !("http".equals(base.getScheme())
                && ("localhost".equals(base.getHost()) || "127.0.0.1".equals(base.getHost()))))
            throw new IllegalArgumentException("HTTPS required");
        if (channelId == null || channelId.isBlank() || secret == null || secret.isBlank())
            throw new IllegalArgumentException("Channel credentials required");
        if (http.followRedirects() != HttpClient.Redirect.NEVER) throw new IllegalArgumentException("Redirects must be disabled");
        this.base = base; this.channelId = channelId; this.secret = secret; this.http = http; this.timeout = timeout;
    }
    private static HttpClient defaultHttp() {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER);
        String proxy = System.getenv("HTTPS_PROXY");
        if (proxy != null && !proxy.isBlank()) {
            URI uri = URI.create(proxy);
            if (!"http".equals(uri.getScheme()) || uri.getHost() == null || uri.getPort() < 1 || uri.getUserInfo() != null)
                throw new IllegalArgumentException("Expected a credential-free HTTP CONNECT proxy");
            // Keep loopback test requests local; all external requests retain the configured proxy.
            ProxySelector external = ProxySelector.of(new InetSocketAddress(uri.getHost(), uri.getPort()));
            builder.proxy(new ProxySelector() {
                @Override public java.util.List<java.net.Proxy> select(URI target) {
                    if ("localhost".equals(target.getHost()) || "127.0.0.1".equals(target.getHost()))
                        return java.util.List.of(java.net.Proxy.NO_PROXY);
                    return external.select(target);
                }
                @Override public void connectFailed(URI target, java.net.SocketAddress address, java.io.IOException error) {
                    external.connectFailed(target, address, error);
                }
            });
        }
        return builder.build();
    }
    public static String signature(String secret, String path, String bodyOrQuery, String nonce) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return Base64.getEncoder().encodeToString(mac.doFinal((secret + path + bodyOrQuery + nonce).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) { throw new IllegalStateException("Cannot sign request"); }
    }
    public JsonNode post(String path, Object payload) { return send("POST", path, payload); }
    public JsonNode get(String pathAndQuery) { return send("GET", pathAndQuery, null); }
    private JsonNode send(String method, String target, Object payload) {
        try {
            if (!target.startsWith("/v4/") || target.contains("#") || target.contains("\r") || target.contains("\n"))
                throw new IllegalArgumentException("Invalid API target");
            int q = target.indexOf('?');
            String path = q < 0 ? target : target.substring(0, q);
            String body = payload == null ? "" : json.writeValueAsString(payload);
            String signed = method.equals("GET") ? (q < 0 ? "" : target.substring(q + 1)) : body;
            String nonce = UUID.randomUUID().toString();
            HttpRequest.Builder builder = HttpRequest.newBuilder(base.resolve(target)).timeout(timeout)
                    .header("Content-Type", "application/json")
                    .header("X-LINE-ChannelId", channelId)
                    .header("X-LINE-Authorization-Nonce", nonce)
                    .header("X-LINE-Authorization", signature(secret, path, signed, nonce));
            HttpRequest request = method.equals("GET") ? builder.GET().build()
                    : builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200 || response.body().length() > 1_000_000) throw new TransportException();
            JsonNode result = json.readTree(response.body());
            if (result == null || !result.isObject() || !result.path("returnCode").isTextual()) throw new TransportException();
            return result;
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new TransportException(); }
        catch (Exception e) { throw new TransportException(); }
    }
    public static final class TransportException extends RuntimeException {
        public TransportException() { super("LINE Pay response unavailable; reconcile before retrying"); }
    }
}
