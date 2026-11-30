package io.paymentkit.linepay;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import static org.junit.jupiter.api.Assertions.*;
import static io.paymentkit.linepay.LinePayOffline.*;

class LinePayOfflineV4Test {
    private static final String PAY = "/v4/payments/oneTimeKeys/pay";
    private static final String ORDER = "/v4/payments/orders/order%20%2F%2B";
    private static final String DETAILS = "/v4/payments?orderId=order%20%2F%2B";
    private static final String PAYMENT_ID = "2019010112345678910";
    private static final String REFUND_ID = "2019010112345678911";
    private final ConcurrentLinkedQueue<Request> received = new ConcurrentLinkedQueue<>();
    private final ConcurrentLinkedQueue<String> responses = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private LinePayOffline offline;

    record Request(String method, String target, String body, String nonce, String signature, String channel) {}

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            try {
                var headers = exchange.getRequestHeaders();
                received.add(new Request(exchange.getRequestMethod(), exchange.getRequestURI().toString(),
                        new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                        headers.getFirst("X-LINE-Authorization-Nonce"), headers.getFirst("X-LINE-Authorization"),
                        headers.getFirst("X-LINE-ChannelId")));
                String response = responses.poll();
                if (response == null) return; // Connection closes before a response is available.
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally {
                exchange.close();
            }
        });
        server.start();
        offline = new LinePayOfflineV4(new LinePayClient(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort()), "id", "secret"));
    }

    @AfterEach void stop() { server.stop(0); }

    @Test void paymentUsesPackagesAndParsesDocumentedResponseWithoutCurrency() throws Exception {
        responses.add(paymentResponse("", "order /+", "80"));
        Result result = offline.pay(payment());
        assertEquals(new Result(Outcome.COMPLETED, PAYMENT_ID, 85L, "TWD", "0000"), result);

        Request request = assertRequest("POST", PAY);
        var body = new ObjectMapper().readTree(request.body());
        assertEquals("order /+", body.path("orderId").textValue());
        assertEquals("TWD", body.path("currency").textValue());
        assertEquals("123456789012345678", body.path("oneTimeKey").textValue());
        assertEquals(85, body.path("amount").longValue());
        assertEquals(85, body.at("/packages/0/amount").longValue());
        assertEquals(85, body.at("/packages/0/products/0/price").longValue());
        assertFalse(body.has("capture"));
    }

    @Test void lostPaymentResponseIsReconciledByOrderWithoutAnotherPost() {
        assertEquals(Outcome.UNKNOWN, offline.pay(payment()).outcome());
        responses.add(paymentResponse("\"status\":\"COMPLETE\",", "order /+", "80"));
        assertEquals(new Result(Outcome.COMPLETED, PAYMENT_ID, 85L, "TWD", "0000"),
                offline.findPayment(payment().orderId()));
        Request post = assertRequest("POST", PAY);
        Request get = assertRequest("GET", ORDER + "/check");
        assertNotEquals(post.nonce(), get.nonce());
        assertTrue(received.isEmpty());
    }

    @Test void distinguishesTerminalRejectionFromUnknownOrPendingPayments() {
        responses.add("{\"returnCode\":\"1133\"}");
        responses.add("{\"returnCode\":\"1172\"}");
        responses.add("{\"returnCode\":\"1150\"}");
        responses.add(paymentResponse("\"status\":\"AUTH_READY\",", "order /+", "80"));
        responses.add(paymentResponse("\"status\":\"FAIL\",", "order /+", "80"));
        assertEquals(Outcome.DECLINED, offline.pay(payment()).outcome());
        assertEquals(Outcome.UNKNOWN, offline.pay(payment()).outcome());
        assertEquals(Outcome.UNKNOWN, offline.findPayment(payment().orderId()).outcome());
        assertEquals(Outcome.UNKNOWN, offline.findPayment(payment().orderId()).outcome());
        assertEquals(Outcome.DECLINED, offline.findPayment(payment().orderId()).outcome());
    }

    @Test void rejectsWrongOrdersAndFractionalAmounts() {
        responses.add(paymentResponse("", "other", "80"));
        responses.add(paymentResponse("", "order /+", "80.5"));
        assertEquals(Outcome.UNKNOWN, offline.pay(payment()).outcome());
        assertEquals(Outcome.UNKNOWN, offline.pay(payment()).outcome());
    }

    @Test void authorizationWithoutCaptureRemainsUnknown() {
        responses.add(paymentResponse("\"authorizationExpireDate\":\"2026-11-30T00:00:00Z\",", "order /+", "80"));
        assertEquals(Outcome.UNKNOWN, offline.pay(payment()).outcome());
    }

    @Test void refundUsesOrderPathAndCorrelatesRefundIdToOriginalPayment() throws Exception {
        responses.add("{\"returnCode\":\"0000\",\"info\":{\"refundTransactionId\":" + REFUND_ID + "}}");
        responses.add(details(PAYMENT_ID, "order /+", "-85"));
        assertEquals(new Result(Outcome.COMPLETED, REFUND_ID, 85L, "TWD", "0000"),
                offline.refundFull(payment().orderId(), PAYMENT_ID, 85));
        Request post = assertRequest("POST", ORDER + "/refund");
        assertEquals("{}", post.body());
        assertRequest("GET", DETAILS);
    }

    @Test void lostRefundResponseStaysUnknownUntilMatchingFullRefundAppears() {
        assertEquals(Outcome.UNKNOWN, offline.refundFull(payment().orderId(), PAYMENT_ID, 85).outcome());
        responses.add(details("123", "order /+", "85"));
        responses.add(details(PAYMENT_ID, "other", "85"));
        responses.add(details(PAYMENT_ID, "order /+", "50"));
        responses.add(details(PAYMENT_ID, "order /+", "85"));
        for (int i = 0; i < 3; i++)
            assertEquals(Outcome.UNKNOWN, offline.findRefund(payment().orderId(), PAYMENT_ID, 85).outcome());
        assertEquals(REFUND_ID, offline.findRefund(payment().orderId(), PAYMENT_ID, 85).transactionId());
        assertRequest("POST", ORDER + "/refund");
        for (int i = 0; i < 4; i++) assertRequest("GET", DETAILS);
        assertTrue(received.isEmpty());
    }

    @Test void acknowledgedRefundDoesNotAcceptDifferentRefundId() {
        responses.add("{\"returnCode\":\"0000\",\"info\":{\"refundTransactionId\":123}}");
        responses.add(details(PAYMENT_ID, "order /+", "85"));
        assertEquals(Outcome.UNKNOWN, offline.refundFull(payment().orderId(), PAYMENT_ID, 85).outcome());
    }

    private Request assertRequest(String method, String target) {
        Request request = received.remove();
        assertEquals(method, request.method());
        assertEquals(target, request.target());
        assertEquals("id", request.channel());
        assertNotNull(UUID.fromString(request.nonce()));
        URI uri = URI.create(target);
        String signed = method.equals("POST") ? request.body() : java.util.Objects.toString(uri.getRawQuery(), "");
        assertEquals(LinePayClient.signature("secret", uri.getRawPath(), signed, request.nonce()), request.signature());
        return request;
    }

    private static Payment payment() { return new Payment("order /+", 85, "TWD", "123456789012345678"); }

    private static String paymentResponse(String status, String orderId, String amount) {
        return """
                {"returnCode":"0000","info":{%s"transactionId":%s,"orderId":"%s",
                "payInfo":[{"method":"CREDIT_CARD","amount":%s},{"method":"POINT","amount":5}]}}
                """.formatted(status, PAYMENT_ID, orderId, amount);
    }

    private static String details(String originalId, String orderId, String amount) {
        return """
                {"returnCode":"0000","info":[{"transactionId":%s,"orderId":"%s",
                "transactionType":"PAYMENT","currency":"TWD","refundList":[
                {"refundTransactionId":%s,"refundAmount":%s}]}]}
                """.formatted(originalId, orderId, REFUND_ID, amount);
    }
}
