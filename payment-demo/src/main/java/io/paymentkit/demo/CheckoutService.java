package io.paymentkit.demo;

import io.paymentkit.linepay.LinePayOffline;
import io.paymentkit.linepay.LinePayOffline.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import java.util.List;
import static io.paymentkit.demo.Transaction.Status.*;

@Service
public class CheckoutService {
    private final TransactionStore store;
    private final LinePayOffline gateway;
    private final String mode;
    CheckoutService(TransactionStore store, LinePayOffline gateway, @Value("${linepay.mode:mock}") String mode) {
        this.store = store; this.gateway = gateway; this.mode = mode;
    }
    Transaction create(long amount, String operator) {
        if ("disabled".equals(mode)) throw new Conflict("門市收款已停用");
        if (amount < 1 || amount > 1_000_000) throw new IllegalArgumentException("金額需為 1 至 1,000,000 元整數");
        return store.create(amount, operator, mode);
    }
    Transaction get(String id) { return store.get(id); }
    List<Transaction> list() { return store.list(); }
    Transaction pay(String id, String key) {
        Transaction tx = store.get(id);
        ensureMode(tx);
        // Validate BEFORE claiming; invalid input cannot strand an order.
        Payment request = new Payment(tx.orderId(), tx.amount(), tx.currency(), key);
        if (!store.claimPayment(id)) return store.get(id);
        Result result;
        try { result = gateway.pay(request); }
        catch (RuntimeException e) { result = Result.unknown(); }
        applyPayment(tx, result);
        return store.get(id);
    }
    Transaction refund(String id, String operator) {
        Transaction tx = store.get(id);
        ensureMode(tx);
        if (tx.platformTransactionId() == null || !store.claimRefund(id, operator))
            throw new Conflict("此交易目前無法退款；結果不明時請先查詢");
        Result result;
        try { result = gateway.refundFull(tx.orderId(), tx.platformTransactionId(), tx.amount()); }
        catch (RuntimeException e) { result = Result.unknown(); }
        applyRefund(tx, result);
        return store.get(id);
    }
    Transaction reconcile(String id) {
        Transaction tx = store.get(id);
        ensureMode(tx);
        try {
            if (tx.status() == PAYMENT_PENDING) applyPayment(tx, gateway.findPayment(tx.orderId()));
            else if (tx.status() == REFUND_PENDING)
                applyRefund(tx, gateway.findRefund(tx.orderId(), tx.platformTransactionId(), tx.amount(), tx.refundTransactionId()));
        } catch (RuntimeException ignored) { /* Durable pending state is retained. Do not log provider payloads. */ }
        finally { store.checkedPending(tx.id(), tx.status()); } // Rotate unresolved rows so later batches are not starved.
        return store.get(id);
    }
    @Scheduled(fixedDelayString = "${demo.reconcile-delay-ms:30000}", initialDelayString = "${demo.reconcile-delay-ms:30000}")
    public void reconcilePending() {
        for (Transaction tx : store.pending(mode)) reconcile(tx.id());
    }
    private void ensureMode(Transaction tx) {
        if (!mode.equals(tx.mode())) throw new Conflict("交易的金流模式與目前設定不同，禁止送單或查詢");
    }
    private void applyPayment(Transaction tx, Result result) {
        if (result == null || result.outcome() == null || result.outcome() == Outcome.UNKNOWN) return;
        if (result.outcome() == Outcome.DECLINED) {
            store.finish(tx.id(), PAYMENT_PENDING, DECLINED, null, null, result.code()); return;
        }
        if (!validId(result.transactionId()) || result.amount() == null || result.currency() == null) return;
        boolean matches = result.amount() == tx.amount() && tx.currency().equals(result.currency());
        store.finish(tx.id(), PAYMENT_PENDING, matches ? PAID : AMOUNT_MISMATCH, result.transactionId(), null, result.code());
    }
    private void applyRefund(Transaction tx, Result result) {
        if (result == null || result.outcome() == null) return;
        if (result.outcome() == Outcome.UNKNOWN) {
            if (validId(result.transactionId())) store.recordPendingRefundId(tx.id(), result.transactionId());
            return;
        }
        if (result.outcome() == Outcome.DECLINED) {
            store.finish(tx.id(), REFUND_PENDING, REFUND_DECLINED, null, null, result.code()); return;
        }
        if (!validId(result.transactionId()) || result.amount() == null || result.currency() == null) return;
        boolean matches = result.amount() == tx.amount() && tx.currency().equals(result.currency());
        store.finish(tx.id(), REFUND_PENDING, matches ? REFUNDED : REFUND_MISMATCH, null, result.transactionId(), result.code());
    }
    private boolean validId(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,128}"); }
    static final class Conflict extends RuntimeException { Conflict(String message) { super(message); } }
}
