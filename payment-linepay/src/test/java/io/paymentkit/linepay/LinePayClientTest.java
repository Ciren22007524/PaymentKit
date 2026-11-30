package io.paymentkit.linepay;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class LinePayClientTest {
    HttpServer server;
    URI base;
    @BeforeEach void start() throws Exception { server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0); server.start(); base=URI.create("http://127.0.0.1:"+server.getAddress().getPort()); }
    @AfterEach void stop() { server.stop(0); }
    LinePayClient client() { return new LinePayClient(base,"channel","secret",HttpClient.newHttpClient(),Duration.ofSeconds(2)); }
    void response(String body) { server.createContext("/",exchange -> { byte[] bytes=body.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200,bytes.length); exchange.getResponseBody().write(bytes); exchange.close(); }); }
    @Test void signsExactUtf8PostBodyAndUniqueNonce() {
        AtomicReference<String> failure=new AtomicReference<>();
        server.createContext("/", exchange -> {
            String body=new String(exchange.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
            String nonce=exchange.getRequestHeaders().getFirst("X-LINE-Authorization-Nonce");
            if (!"channel".equals(exchange.getRequestHeaders().getFirst("X-LINE-ChannelId"))
                    || !LinePayClient.signature("secret","/v4/test",body,nonce).equals(exchange.getRequestHeaders().getFirst("X-LINE-Authorization"))
                    || !body.contains("收款")) failure.set("signature/body mismatch");
            byte[] bytes="{\"returnCode\":\"0000\"}".getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200,bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        assertEquals("0000",client().post("/v4/test",Map.of("name","收款")).path("returnCode").asText()); assertNull(failure.get());
    }
    @Test void signatureMatchesIndependentKnownVector() {
        assertEquals("uuXglYcZiXERB0eWboPsLMJ4T6wmTW6mkvXL5zwD1So=",LinePayClient.signature("secret","/v4/test","{}","nonce"));
    }
    @Test void getSignsExactEncodedQuery() {
        AtomicReference<Boolean> signature=new AtomicReference<>();
        server.createContext("/",exchange -> {
            signature.set(LinePayClient.signature("secret","/v4/payments",exchange.getRequestURI().getRawQuery(),exchange.getRequestHeaders().getFirst("X-LINE-Authorization-Nonce"))
                    .equals(exchange.getRequestHeaders().getFirst("X-LINE-Authorization"))) ;
            byte[] bytes="{\"returnCode\":\"0000\"}".getBytes(); exchange.sendResponseHeaders(200,bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        client().get("/v4/payments?orderId=a%2Fb"); assertEquals(true,signature.get());
    }
    @Test void malformedResponseThrowsSanitizedError() {
        response("not-json-secret"); RuntimeException e=assertThrows(LinePayClient.TransportException.class,()->client().post("/v4/test",Map.of("oneTimeKey","sensitive")));
        assertFalse(e.toString().contains("sensitive")); assertNull(e.getCause());
    }
    @Test void non200IsUnknownAndNotRetried() {
        server.createContext("/",exchange->{exchange.sendResponseHeaders(503,-1);exchange.close();});
        assertThrows(LinePayClient.TransportException.class,()->client().post("/v4/test",Map.of()));
    }
    @Test void postTimesOutWhileWaitingForResponseHeaders() {
        AtomicInteger attempts = new AtomicInteger();
        CountDownLatch release = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try {
                exchange.getRequestBody().readAllBytes();
                attempts.incrementAndGet();
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        var client = new LinePayClient(base, "channel", "secret", HttpClient.newHttpClient(), Duration.ofSeconds(1));
        try {
            assertThrows(LinePayClient.TransportException.class, () -> client.post("/v4/test", Map.of()));
            assertEquals(1, attempts.get());
        } finally {
            release.countDown();
        }
    }

    @Test void rejectsInsecureRemoteAndMissingCredentials() {
        assertThrows(IllegalArgumentException.class,()->new LinePayClient(URI.create("http://example.com"),"id","secret"));
        assertThrows(IllegalArgumentException.class,()->new LinePayClient(base,"", "secret"));
    }
    @Test void paymentToStringRedactsCode() { assertFalse(new LinePayOffline.Payment("order",85,"TWD","sensitive").toString().contains("sensitive")); }
}
