package io.paymentkit.demo;

import io.paymentkit.linepay.*;
import org.springframework.context.annotation.*;
import org.springframework.beans.factory.annotation.Value;

@Configuration
class GatewayConfig {
    @Bean LinePayOffline linePay(@Value("${linepay.mode:mock}") String mode,
                                @Value("${linepay.contract-verified:false}") boolean verified,
                                @Value("${linepay.channel-id:}") String channel,
                                @Value("${linepay.channel-secret:}") String secret) {
        if (mode.equals("mock")) return new MockLinePay();
        if (!mode.equals("sandbox")) throw new IllegalArgumentException("Only mock and sandbox modes are supported");
        // A flag must not turn an incomplete adapter into a usable payment gateway.
        throw new IllegalArgumentException("Sandbox is not enabled: official contract and refund reconciliation are incomplete; see docs/sandbox.md");
    }
}
