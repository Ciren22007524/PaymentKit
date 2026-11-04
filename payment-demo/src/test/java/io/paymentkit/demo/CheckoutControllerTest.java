package io.paymentkit.demo;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.security.test.context.support.WithMockUser;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:web;DB_CLOSE_DELAY=-1","demo.cashier-password=cashier-test-password","demo.admin-password=admin-test-password","demo.reconcile-delay-ms=3600000"})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class CheckoutControllerTest {
    @Autowired MockMvc mvc;
    @Test void realCredentialsAuthenticateAndWrongPasswordIsRejected() throws Exception {
        mvc.perform(get("/api/session").with(httpBasic("cashier", "cashier-test-password")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.user").value("cashier"));
        mvc.perform(get("/api/session").with(httpBasic("cashier", "incorrect"))).andExpect(status().isUnauthorized());
    }
    @Test void anonymousCannotReadTransactions() throws Exception { mvc.perform(get("/api/transactions")).andExpect(status().isUnauthorized()); }
    @Test @WithMockUser(roles="CASHIER") void csrfRequired() throws Exception {
        mvc.perform(post("/api/transactions").contentType("application/json").content("{\"amount\":85}")).andExpect(status().isForbidden());
    }
    @Test @WithMockUser(username="cashier",roles="CASHIER") void createAndValidateAmount() throws Exception {
        mvc.perform(post("/api/transactions").with(csrf()).contentType("application/json").content("{\"amount\":85}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.amount").value(85)).andExpect(jsonPath("$.operatorName").value("cashier")).andExpect(jsonPath("$.mode").value("mock"));
        mvc.perform(post("/api/transactions").with(csrf()).contentType("application/json").content("{\"amount\":0}"))
                .andExpect(status().isBadRequest());
    }
    @Test @WithMockUser(roles="CASHIER") void cashierCannotRefund() throws Exception {
        mvc.perform(post("/api/transactions/missing/refund").with(csrf())).andExpect(status().isForbidden());
    }
    @Test @WithMockUser(roles={"CASHIER","ADMIN"}) void adminReachesRefundHandler() throws Exception {
        mvc.perform(post("/api/transactions/missing/refund").with(csrf())).andExpect(status().isNotFound());
    }
    @Test @WithMockUser(roles="CASHIER") void sessionSuppliesCsrfAndMode() throws Exception {
        mvc.perform(get("/api/session")).andExpect(status().isOk()).andExpect(jsonPath("$.csrfToken").isNotEmpty()).andExpect(jsonPath("$.mode").value("mock"));
    }
    @Test @WithMockUser(roles="CASHIER") void noPaymentCodeInValidationErrors(CapturedOutput output) throws Exception {
        String secret="secret-code-" + "x".repeat(256);
        mvc.perform(post("/api/transactions/missing/pay").with(csrf()).contentType("application/json").content("{\"oneTimeKey\":\""+secret+"\"}"))
                .andExpect(status().isBadRequest()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(secret))));
        assertFalse(output.getAll().contains(secret));
    }
}
