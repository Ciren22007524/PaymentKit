package io.paymentkit.demo;

import com.fasterxml.jackson.databind.JsonNode;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.HtmlUtils;

@RestController
@ConditionalOnProperty(name = "ecpay.enabled", havingValue = "true")
class OnlineCheckoutController {
    static final String NOTIFY = "/payments/ecpay/notify";
    private final OnlineCheckout checkout;

    OnlineCheckoutController(OnlineCheckout checkout) { this.checkout = checkout; }

    record Create(JsonNode amount, String method) {}

    @GetMapping("/api/online/orders")
    List<OnlineCheckout.Order> list() { return checkout.list(); }

    @PostMapping("/api/online/orders")
    @ResponseStatus(HttpStatus.CREATED)
    OnlineCheckout.Order create(@RequestBody Create input) {
        if (input.amount() == null || !input.amount().isIntegralNumber() || !input.amount().canConvertToLong())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return checkout.create(input.amount().longValue(), input.method());
    }

    @PostMapping("/api/online/orders/{id}/reconcile")
    OnlineCheckout.Order reconcile(@PathVariable String id) { return checkout.reconcile(id); }

    @GetMapping(value = "/checkout/{id}", produces = MediaType.TEXT_HTML_VALUE)
    ResponseEntity<String> customerCheckout(@PathVariable String id) {
        var order = checkout.get(id);
        StringBuilder page = new StringBuilder("""
                <!doctype html><html lang="zh-Hant"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width,initial-scale=1">
                <title>PaymentKit 網路結帳</title><link rel="stylesheet" href="/style.css"></head>
                <body><main><section><h1>網路結帳</h1><p>綠界測試環境</p>
                """);
        page.append("<p>金額 NT$ ").append(order.amount()).append("</p>");
        if ("PAID".equals(order.status())) {
            page.append("<p>已確認付款</p>");
        } else if (order.checkoutAvailable()) {
            page.append("<p>尚未收到付款確認。若已繳款或取得繳費資訊，請勿重新付款。</p>");
            page.append("<form method=\"post\" accept-charset=\"UTF-8\" action=\"")
                    .append(EcpayGateway.CHECKOUT).append("\">");
            checkout.form(order).forEach((name, value) -> page.append("<input type=\"hidden\" name=\"")
                    .append(HtmlUtils.htmlEscape(name)).append("\" value=\"")
                    .append(HtmlUtils.htmlEscape(value)).append("\">"));
            page.append("<button type=\"submit\">前往綠界付款</button></form>");
        } else {
            page.append("<p>這筆訂單的付款方式已停用。若已付款，請向店家確認。</p>");
        }
        page.append("</section></main></body></html>");
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("Referrer-Policy", "no-referrer")
                .body(page.toString());
    }

    @PostMapping(value = NOTIFY, consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.TEXT_PLAIN_VALUE)
    ResponseEntity<String> notify(HttpServletRequest request) throws IOException {
        if (request.getQueryString() != null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        byte[] bytes = request.getInputStream().readNBytes(16_385);
        if (bytes.length > 16_384) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        try {
            if (checkout.notify(EcpayGateway.parseForm(new String(bytes, StandardCharsets.UTF_8))))
                return ResponseEntity.ok("1|OK");
        } catch (IllegalArgumentException ignored) {
            // Invalid payloads never acknowledge receipt or change orders.
        }
        return ResponseEntity.badRequest().body("0|Invalid");
    }
}
