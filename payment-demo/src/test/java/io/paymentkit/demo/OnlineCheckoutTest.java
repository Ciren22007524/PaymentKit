package io.paymentkit.demo;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.doReturn;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:online;DB_CLOSE_DELAY=-1",
        "demo.cashier-password=cashier-test-password", "demo.admin-password=admin-test-password",
        "linepay.mode=disabled", "ecpay.enabled=true", "ecpay.methods=Credit,CVS",
        "ecpay.merchant-id=12345", "ecpay.hash-key=test-hash-key", "ecpay.hash-iv=test-hash-iv",
        "ecpay.public-origin=https://store.example"
})
@AutoConfigureMockMvc
class OnlineCheckoutTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @MockitoSpyBean EcpayGateway gateway;

    @Test void checksumMatchesEcpayPublicExample() {
        var fields = Map.of("TradeDesc", "促銷方案", "PaymentType", "aio",
                "MerchantTradeDate", "2023/03/12 15:30:23", "MerchantTradeNo", "ecpay20230312153023",
                "MerchantID", "3002607", "ReturnURL", "https://www.ecpay.com.tw/receive.php",
                "ItemName", "Apple iphone 15", "TotalAmount", "30000", "ChoosePayment", "ALL", "EncryptType", "1");
        assertEquals("6C51C9E6888DE861FD62FB1DD17029FC742634498FD813DC43D4243B5685B840",
                EcpayGateway.checksum(fields, "pwFHCqoQZGmho4w6", "EkRm7iFT261dpevs"));
    }

    @Test void independentConfigurationAndAnonymousHostedCheckout() throws Exception {
        mvc.perform(get("/api/session").with(user("cashier").roles("CASHIER")))
                .andExpect(jsonPath("$.mode").value("disabled"))
                .andExpect(jsonPath("$.onlineMethods[0]").value("Credit"))
                .andExpect(jsonPath("$.onlineMethods[1]").value("CVS"))
                .andExpect(jsonPath("$.onlineMethods.length()").value(2));
        mvc.perform(post("/api/transactions").with(user("cashier").roles("CASHIER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":85}")).andExpect(status().isConflict());
        mvc.perform(get("/api/online/orders")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/online/orders").with(user("cashier").roles("CASHIER"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":85,\"method\":\"Credit\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/online/orders").with(user("cashier").roles("CASHIER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":85,\"method\":\"ATM\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/online/orders").with(user("cashier").roles("CASHIER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":85.5,\"method\":\"Credit\"}"))
                .andExpect(status().isBadRequest());

        String id = create("CVS");
        mvc.perform(get("/checkout/" + id))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Security-Policy", containsString(EcpayGateway.ORIGIN)))
                .andExpect(content().string(containsString(EcpayGateway.CHECKOUT)))
                .andExpect(content().string(containsString("name=\"ChoosePayment\" value=\"CVS\"")))
                .andExpect(content().string(containsString("name=\"TotalAmount\" value=\"85\"")));
    }

    @Test void disabledMethodCanStillSettleAndDifferentMerchantCannotReopenOrder() {
        var expanded = new OnlineCheckout(db, gateway, "Credit,ATM");
        var order = expanded.create(85, "ATM");
        assertEquals("ATM", expanded.form(order).get("ChoosePayment"));
        var restricted = new OnlineCheckout(db, gateway, "Credit");
        assertFalse(restricted.get(order.id()).checkoutAvailable());
        var differentGateway = new EcpayGateway("54321", "other-key", "other-iv", "https://store.example");
        var differentMerchant = new OnlineCheckout(db, differentGateway, "ATM");
        assertThrows(ResponseStatusException.class, () -> differentMerchant.get(order.id()));
        var payment = payload(order.id());
        payment.put("PaymentType", "ATM_BOT");
        org.junit.jupiter.api.Assertions.assertTrue(restricted.notify(signed(payment)));
        assertEquals("PAID", restricted.get(order.id()).status());
    }

    @Test void notificationVerifiesAmountMethodSimulationAndReplay() throws Exception {
        String id = create("Credit");
        var expected = payload(id);
        var tampered = signed(expected);
        tampered.put("TradeAmt", "86");
        callback(tampered).andExpect(status().isBadRequest());
        var incorrect = payload(id);
        incorrect.put("PaymentType", "ATM_BOT");
        callback(signed(incorrect)).andExpect(status().isBadRequest());

        var simulation = payload(id);
        simulation.put("SimulatePaid", "1");
        callback(signed(simulation)).andExpect(status().isOk());
        mvc.perform(get("/checkout/" + id)).andExpect(content().string(containsString("尚未收到付款確認")));

        var paid = signed(expected);
        mvc.perform(post(OnlineCheckoutController.NOTIFY).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content(form(paid) + "&tradeamt=85")).andExpect(status().isBadRequest());
        callback(paid).andExpect(status().isOk()).andExpect(content().string("1|OK"));
        callback(paid).andExpect(status().isOk()).andExpect(content().string("1|OK"));
        var conflict = payload(id);
        conflict.put("TradeNo", "999");
        callback(signed(conflict)).andExpect(status().isBadRequest());
        mvc.perform(get("/checkout/" + id)).andExpect(content().string(containsString("已確認付款")));
    }

    @Test void onlySignedPaidQueryCanSettleOrderWhenCallbackIsMissing() throws Exception {
        String id = create("Credit");
        var query = payload(id);
        query.remove("RtnCode");
        query.remove("SimulatePaid");
        query.put("TradeStatus", "0");
        doReturn(signed(query)).when(gateway).query(id);
        reconcile(id).andExpect(jsonPath("$.status").value("PENDING"));
        query.put("TradeStatus", "1");
        doReturn(query).when(gateway).query(id);
        reconcile(id).andExpect(jsonPath("$.status").value("PENDING"));
        doReturn(signed(query)).when(gateway).query(id);
        reconcile(id).andExpect(jsonPath("$.status").value("PAID"));
    }

    private String create(String method) throws Exception {
        var result = mvc.perform(post("/api/online/orders").with(user("cashier").roles("CASHIER")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"amount\":85,\"method\":\"" + method + "\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(result.getResponse().getContentAsString()).path("id").asText();
    }

    private org.springframework.test.web.servlet.ResultActions callback(Map<String, String> fields) throws Exception {
        return mvc.perform(post(OnlineCheckoutController.NOTIFY)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).content(form(fields)));
    }

    private org.springframework.test.web.servlet.ResultActions reconcile(String id) throws Exception {
        return mvc.perform(post("/api/online/orders/" + id + "/reconcile")
                .with(user("cashier").roles("CASHIER")).with(csrf())).andExpect(status().isOk());
    }

    private static Map<String, String> payload(String id) {
        return new HashMap<>(Map.of("MerchantID", "12345", "MerchantTradeNo", id, "TradeNo", "2412311225437371",
                "TradeAmt", "85", "PaymentType", "Credit_CreditCard", "RtnCode", "1", "SimulatePaid", "0"));
    }

    private static Map<String, String> signed(Map<String, String> fields) {
        var signed = new HashMap<>(fields);
        signed.put("CheckMacValue", EcpayGateway.checksum(fields, "test-hash-key", "test-hash-iv"));
        return signed;
    }

    private static String form(Map<String, String> fields) {
        return fields.entrySet().stream().map(field -> field.getKey() + "="
                + URLEncoder.encode(field.getValue(), StandardCharsets.UTF_8)).collect(Collectors.joining("&"));
    }
}
