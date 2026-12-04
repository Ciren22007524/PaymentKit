package io.paymentkit.demo;

import io.paymentkit.linepay.LinePayOffline;
import io.paymentkit.linepay.LinePayOffline.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static io.paymentkit.demo.Transaction.Status.*;

/**
 * Many requests released at the same instant against the real store and H2 database.
 * The gateway stub waits before answering so concurrent requests overlap with an in-flight call;
 * every count below must hold regardless of thread scheduling.
 */
@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:stress;DB_CLOSE_DELAY=-1", "demo.cashier-password=cashier-test-password", "demo.admin-password=admin-test-password", "demo.reconcile-delay-ms=3600000"})
class ConcurrencyStressTest {
    static final long GATEWAY_LATENCY_MS = 20;
    @Autowired CheckoutService service;
    @Autowired JdbcTemplate db;
    @MockitoBean LinePayOffline gateway;
    @BeforeEach void clean() { db.update("DELETE FROM payment_transaction"); }

    /** Runs {@code requests} calls on {@code threads} workers, all waiting on one start gate. */
    static <T> List<Future<T>> burst(int threads, int requests, IntFunction<T> call) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch gate = new CountDownLatch(1);
        try {
            List<Future<T>> futures = new ArrayList<>();
            for (int i = 0; i < requests; i++) { int n = i; futures.add(pool.submit(() -> { gate.await(); return call.apply(n); })); }
            gate.countDown();
            for (Future<T> f : futures) f.get(60, TimeUnit.SECONDS);
            return futures;
        } finally { pool.shutdownNow(); }
    }
    static Result slowPaid(long amount) {
        try { Thread.sleep(GATEWAY_LATENCY_MS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return new Result(Outcome.COMPLETED, "1234567890123456789", amount, "TWD", "0000");
    }

    @Test void thousandConcurrentPayRequestsForOneTransactionSendExactlyOnce() throws Exception {
        Transaction tx = service.create(85, "cashier");
        when(gateway.pay(any())).thenAnswer(inv -> slowPaid(85));
        List<Future<Transaction>> results = burst(64, 1000, n -> service.pay(tx.id(), "key-" + n));

        verify(gateway, times(1)).pay(any());
        for (Future<Transaction> r : results) assertTrue(Set.of(PAYMENT_PENDING, PAID).contains(r.get().status()));
        assertEquals(PAID, service.get(tx.id()).status());
    }

    @Test void fiveHundredTransactionsPaidConcurrentlyEachSendExactlyOnce() throws Exception {
        List<Transaction> txs = new ArrayList<>();
        for (int i = 0; i < 500; i++) txs.add(service.create(85, "cashier"));
        Map<String, AtomicInteger> sent = new ConcurrentHashMap<>();
        when(gateway.pay(any())).thenAnswer(inv -> {
            Payment p = inv.getArgument(0);
            sent.computeIfAbsent(p.orderId(), k -> new AtomicInteger()).incrementAndGet();
            return slowPaid(p.amount());
        });
        burst(32, txs.size(), n -> service.pay(txs.get(n).id(), "key-" + n));

        assertEquals(500, sent.size(), "every order reached the gateway");
        assertTrue(sent.values().stream().allMatch(c -> c.get() == 1), "no order was sent twice: " + sent);
        for (Transaction tx : txs) assertEquals(PAID, service.get(tx.id()).status());
    }

    @Test void twoHundredConcurrentRefundsForOnePaymentSendExactlyOnce() throws Exception {
        Transaction tx = service.create(85, "cashier");
        when(gateway.pay(any())).thenReturn(new Result(Outcome.COMPLETED, "1234567890123456789", 85L, "TWD", "0000"));
        assertEquals(PAID, service.pay(tx.id(), "key").status());
        when(gateway.refundFull(anyString(), anyString(), anyLong())).thenAnswer(inv -> slowPaid(85));
        AtomicInteger rejected = new AtomicInteger();
        burst(32, 200, n -> {
            try { return service.refund(tx.id(), "admin"); }
            catch (CheckoutService.Conflict e) { rejected.incrementAndGet(); return null; }
        });

        verify(gateway, times(1)).refundFull(anyString(), anyString(), anyLong());
        assertEquals(199, rejected.get(), "all other refund requests are rejected");
        assertEquals(REFUNDED, service.get(tx.id()).status());
    }
}
