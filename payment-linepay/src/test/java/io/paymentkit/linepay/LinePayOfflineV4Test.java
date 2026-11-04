package io.paymentkit.linepay;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static io.paymentkit.linepay.LinePayOffline.*;

class LinePayOfflineV4Test {
    HttpServer server; LinePayOffline offline;
    @BeforeEach void start() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0); server.start();
        offline=new LinePayOfflineV4(new LinePayClient(URI.create("http://127.0.0.1:"+server.getAddress().getPort()),"id","secret"));
    }
    @AfterEach void stop(){server.stop(0);}
    void respond(String json) {server.createContext("/",exchange->{byte[] bytes=json.getBytes(StandardCharsets.UTF_8);exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();});}
    Payment payment(){return new Payment("order",85,"TWD","secret-key");}
    String info(String order, String currency, String amount){return "{\"transactionId\":1234567890123456789,\"orderId\":\""+order+"\",\"currency\":\""+currency+"\",\"payInfo\":[{\"amount\":"+amount+"}]}";}
    @Test void parsesLargePlatformIdWithoutFloatingPointLoss(){respond("{\"returnCode\":\"0000\",\"info\":"+info("order","TWD","85")+"}");Result r=offline.pay(payment());assertEquals(Outcome.COMPLETED,r.outcome());assertEquals("1234567890123456789",r.transactionId());assertEquals(85L,r.amount());}
    @Test void wrongOrderCannotCompletePayment(){respond("{\"returnCode\":\"0000\",\"info\":"+info("other","TWD","85")+"}");assertEquals(Outcome.UNKNOWN,offline.pay(payment()).outcome());}
    @Test void missingCurrencyCannotCompletePayment(){respond("{\"returnCode\":\"0000\",\"info\":{\"transactionId\":123,\"orderId\":\"order\",\"payInfo\":[{\"amount\":85}]}}");assertEquals(Outcome.UNKNOWN,offline.pay(payment()).outcome());}
    @Test void fractionalAmountCannotBeTruncated(){respond("{\"returnCode\":\"0000\",\"info\":"+info("order","TWD","85.5")+"}");assertEquals(Outcome.UNKNOWN,offline.pay(payment()).outcome());}
    @Test void unverifiedReturnCodeIsUnknownNotDeclined(){respond("{\"returnCode\":\"9999\"}");assertEquals(Outcome.UNKNOWN,offline.pay(payment()).outcome());}
    @Test void absentOrderIsNotProofOfDecline(){respond("{\"returnCode\":\"0000\",\"info\":[]}");assertEquals(Outcome.UNKNOWN,offline.findPayment("order").outcome());}
    @Test void refundResponseWithoutVerifiedAmountsStaysUnknown(){respond("{\"returnCode\":\"0000\",\"info\":{\"refundTransactionId\":123}}");assertEquals(Outcome.UNKNOWN,offline.refund("123",85).outcome());}
    @Test void refundLookupDoesNotGuessCompletion(){assertEquals(Outcome.UNKNOWN,offline.findRefund("order","123",85).outcome());}
}
