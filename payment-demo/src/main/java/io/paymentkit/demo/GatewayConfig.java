package io.paymentkit.demo;

import io.paymentkit.linepay.LinePayClient;
import io.paymentkit.linepay.LinePayOffline;
import io.paymentkit.linepay.LinePayOfflineV4;
import java.net.URI;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.beans.factory.annotation.Value;

@Configuration
class GatewayConfig {
    static final URI SANDBOX = URI.create("https://sandbox-api-pay.line.me");

    @Bean LinePayOffline linePay(@Value("${linepay.mode:mock}") String mode,
                                @Value("${linepay.channel-id:}") String channel,
                                @Value("${linepay.channel-secret:}") String secret) {
        return switch (mode) {
            case "mock", "disabled" -> new MockLinePay();
            case "sandbox" -> new LinePayOfflineV4(new LinePayClient(SANDBOX, channel, secret));
            default -> throw new IllegalArgumentException("Only mock, sandbox and disabled modes are supported");
        };
    }
}
