package io.paymentkit.demo;

import io.paymentkit.linepay.LinePayOffline;
import io.paymentkit.linepay.LinePayOfflineV4;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;

class GatewayConfigTest {
    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withUserConfiguration(GatewayConfig.class);

    @Test void defaultsToMockWithoutCredentials() {
        context.run(app -> assertThat(app.getBean(LinePayOffline.class)).isInstanceOf(MockLinePay.class));
    }

    @Test void sandboxModeWiresOfflineV4WithoutContactingGateway() {
        context.withPropertyValues("linepay.mode=sandbox", "linepay.channel-id=test-id",
                "linepay.channel-secret=test-secret")
                .run(app -> assertThat(app.getBean(LinePayOffline.class)).isInstanceOf(LinePayOfflineV4.class));
    }

    @Test void sandboxRequiresCredentialsAndProductionIsRejected() {
        context.withPropertyValues("linepay.mode=sandbox", "linepay.channel-id=test-id")
                .run(app -> assertThat(app.getStartupFailure()).hasRootCauseMessage("Channel credentials required"));
        context.withPropertyValues("linepay.mode=production")
                .run(app -> assertThat(app.getStartupFailure())
                        .hasRootCauseMessage("Only mock, sandbox and disabled modes are supported"));
    }
}
