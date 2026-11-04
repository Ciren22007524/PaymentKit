package example;

import io.paymentkit.linepay.*;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** This standalone project has no Demo, Spring, database or UI dependency. */
class LibraryConsumerTest {
    @Test void consumesLocallyInstalledLibraryWithoutDemo() throws Exception {
        HttpServer stub=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        stub.createContext("/v4/payments/oneTimeKeys/pay",exchange -> {
            byte[] bytes="{\"returnCode\":\"0000\",\"info\":{\"transactionId\":\"123\",\"orderId\":\"consumer-test\",\"currency\":\"TWD\",\"payInfo\":[{\"amount\":85}]}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,bytes.length);exchange.getResponseBody().write(bytes);exchange.close();
        });
        stub.start();
        try {
            LinePayOffline offline=new LinePayOfflineV4(new LinePayClient(URI.create("http://127.0.0.1:"+stub.getAddress().getPort()),"test-id","test-secret"));
            var result=offline.pay(new LinePayOffline.Payment("consumer-test",85,"TWD","test-code"));
            assertEquals(LinePayOffline.Outcome.COMPLETED,result.outcome()); assertEquals(85L,result.amount());
        } finally {stub.stop(0);}
    }
}
