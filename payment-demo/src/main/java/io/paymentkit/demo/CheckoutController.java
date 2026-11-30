package io.paymentkit.demo;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import java.security.Principal;
import java.util.*;

@RestController
@RequestMapping("/api")
class CheckoutController {
    private final CheckoutService service;
    private final String mode;
    private final org.springframework.beans.factory.ObjectProvider<OnlineCheckout> online;
    CheckoutController(CheckoutService service, @Value("${linepay.mode:mock}") String mode,
                       org.springframework.beans.factory.ObjectProvider<OnlineCheckout> online) {
        this.service = service; this.mode = mode; this.online = online;
    }
    record Amount(@Min(1) @Max(1_000_000) long amount) {}
    record Code(@NotBlank @Size(max = 256) String oneTimeKey) {
        @Override public String toString() { return "Code[REDACTED]"; }
    }
    @GetMapping("/session") Map<String, Object> session(Principal principal, CsrfToken csrf,
                                                     jakarta.servlet.http.HttpServletRequest request) {
        OnlineCheckout gateway = online.getIfAvailable();
        return Map.of("onlineMethods", gateway == null ? List.of() : gateway.methods(), "user", principal.getName(), "admin", request.isUserInRole("ADMIN"), "mode", mode,
                "csrfHeader", csrf.getHeaderName(), "csrfToken", csrf.getToken());
    }
    @PostMapping("/transactions") ResponseEntity<Transaction> create(@Valid @RequestBody Amount amount, Principal principal) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(amount.amount(), principal.getName()));
    }
    @GetMapping("/transactions") List<Transaction> list() { return service.list(); }
    @GetMapping("/transactions/{id}") Transaction get(@PathVariable String id) { return service.get(id); }
    @PostMapping("/transactions/{id}/pay") Transaction pay(@PathVariable String id, @Valid @RequestBody Code code) {
        return service.pay(id, code.oneTimeKey());
    }
    @PostMapping("/transactions/{id}/reconcile") Transaction reconcile(@PathVariable String id) { return service.reconcile(id); }
    @PostMapping("/transactions/{id}/refund") Transaction refund(@PathVariable String id, Principal principal) { return service.refund(id, principal.getName()); }
    @ExceptionHandler(TransactionStore.MissingTransaction.class) ResponseEntity<Map<String, String>> missing() {
        return ResponseEntity.status(404).body(Map.of("error", "找不到交易"));
    }
    @ExceptionHandler(CheckoutService.Conflict.class) ResponseEntity<Map<String, String>> conflict(CheckoutService.Conflict e) {
        return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
    }
    // Spring's default validation resolver logs rejected values, including oneTimeKey.
    // Handle these exceptions here without logging the exception or its binding result.
    @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
    ResponseEntity<Map<String, String>> invalidBody() {
        return ResponseEntity.badRequest().body(Map.of("error", "付款資料格式錯誤"));
    }
    @ExceptionHandler(IllegalArgumentException.class) ResponseEntity<Map<String, String>> invalid() {
        return ResponseEntity.badRequest().body(Map.of("error", "付款資料格式錯誤"));
    }
}
