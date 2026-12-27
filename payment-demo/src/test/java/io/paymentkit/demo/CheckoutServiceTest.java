package io.paymentkit.demo;

import io.paymentkit.linepay.LinePayOffline;
import io.paymentkit.linepay.LinePayOffline.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static io.paymentkit.demo.Transaction.Status.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:checkout;DB_CLOSE_DELAY=-1", "demo.cashier-password=cashier-test-password", "demo.admin-password=admin-test-password", "demo.reconcile-delay-ms=3600000"})
class CheckoutServiceTest {
    @Autowired CheckoutService service;
    @Autowired JdbcTemplate db;
    @MockitoBean LinePayOffline gateway;
    @BeforeEach void clean() { db.update("DELETE FROM payment_transaction"); }
    private Transaction create() { return service.create(85, "cashier"); }
    private Result paid(long amount) { return new Result(Outcome.COMPLETED, "1234567890123456789", amount, "TWD", "0000"); }
    @Test void storedAmountIsUsedAndSuccessfulPaymentIsPersisted() {
        Transaction tx = create(); when(gateway.pay(any())).thenReturn(paid(85));
        Transaction paid = service.pay(tx.id(), "one-time-secret");
        assertEquals(PAID, paid.status()); assertEquals(85, paid.amount());
        verify(gateway).pay(new Payment(tx.orderId(),85,"TWD","one-time-secret"));
        assertFalse(db.queryForMap("SELECT * FROM payment_transaction WHERE id=?", tx.id()).toString().contains("one-time-secret"));
    }
    @Test void concurrentRequestsSendAtMostOnePayment() throws Exception {
        Transaction tx = create(); CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        when(gateway.pay(any())).thenAnswer(invocation -> { entered.countDown(); assertTrue(release.await(5, TimeUnit.SECONDS)); return paid(85); });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Transaction> first = pool.submit(() -> service.pay(tx.id(), "first"));
            assertTrue(entered.await(5,TimeUnit.SECONDS));
            assertEquals(PAYMENT_PENDING, pool.submit(() -> service.pay(tx.id(), "second")).get(5,TimeUnit.SECONDS).status());
            release.countDown(); assertEquals(PAID, first.get(5,TimeUnit.SECONDS).status());
            verify(gateway, times(1)).pay(any());
        } finally { release.countDown(); pool.shutdownNow(); }
    }
    @Test void timeoutSurvivesNewServiceAndOnlyQueriesOriginalOrder() {
        Transaction tx = create(); when(gateway.pay(any())).thenReturn(Result.unknown());
        assertEquals(PAYMENT_PENDING,service.pay(tx.id(),"timeout-key").status());
        service.pay(tx.id(),"do-not-resend"); verify(gateway, times(1)).pay(any());
        CheckoutService restarted = new CheckoutService(new TransactionStore(db), gateway, "mock");
        when(gateway.findPayment(tx.orderId())).thenReturn(paid(85));
        restarted.reconcilePending(); assertEquals(PAID,restarted.get(tx.id()).status());
        verify(gateway).findPayment(tx.orderId());
    }
    @Test void exceptionsLeavePendingAndDoNotRetry() {
        Transaction tx = create(); when(gateway.pay(any())).thenThrow(new IllegalStateException("network lost"));
        assertEquals(PAYMENT_PENDING, service.pay(tx.id(),"key").status());
        service.pay(tx.id(),"key"); verify(gateway,times(1)).pay(any());
    }
    @Test void explicitDeclineIsNotPaid() {
        Transaction tx = create(); when(gateway.pay(any())).thenReturn(new Result(Outcome.DECLINED,null,null,null,"DENIED"));
        assertEquals(DECLINED,service.pay(tx.id(),"key").status());
        service.pay(tx.id(),"key"); verify(gateway,times(1)).pay(any());
    }
    @Test void amountMismatchRetainsPlatformIdAndBlocksRefund() {
        Transaction tx = create(); when(gateway.pay(any())).thenReturn(paid(86));
        Transaction result = service.pay(tx.id(),"key"); assertEquals(AMOUNT_MISMATCH,result.status());
        assertNotNull(result.platformTransactionId());
        assertThrows(CheckoutService.Conflict.class,()->service.refund(tx.id(),"admin"));
        verify(gateway,never()).refundFull(anyString(),anyString(),anyLong());
    }
    @Test void currencyMismatchIsNotPaid() {
        Transaction tx = create(); when(gateway.pay(any())).thenReturn(new Result(Outcome.COMPLETED,"p1",85L,"USD","0000"));
        assertEquals(AMOUNT_MISMATCH,service.pay(tx.id(),"key").status());
    }
    @Test void incompleteSuccessStaysPending() {
        Transaction tx = create(); when(gateway.pay(any())).thenReturn(new Result(Outcome.COMPLETED,null,85L,"TWD","0000"));
        assertEquals(PAYMENT_PENDING,service.pay(tx.id(),"key").status());
    }
    @Test void invalidInputDoesNotClaimTransaction() {
        Transaction tx = create(); assertThrows(IllegalArgumentException.class,()->service.pay(tx.id(),""));
        assertEquals(CREATED,service.get(tx.id()).status()); verifyNoInteractions(gateway);
        assertThrows(IllegalArgumentException.class,()->service.create(0,"cashier"));
        assertThrows(IllegalArgumentException.class,()->service.create(1_000_001,"cashier"));
    }
    private Transaction paidTransaction() {
        Transaction tx=create(); when(gateway.pay(any())).thenReturn(paid(85)); return service.pay(tx.id(),"key");
    }
    @Test void refundIsLinkedAuthorizedOperatorRecordedAndNotRepeated() {
        Transaction tx=paidTransaction(); when(gateway.refundFull(tx.orderId(),tx.platformTransactionId(),85)).thenReturn(new Result(Outcome.COMPLETED,"r1",85L,"TWD","0000"));
        Transaction result=service.refund(tx.id(),"admin"); assertEquals(REFUNDED,result.status());
        assertEquals(tx.platformTransactionId(),result.platformTransactionId()); assertEquals("r1",result.refundTransactionId());
        assertEquals("admin",result.refundOperator());
        assertThrows(CheckoutService.Conflict.class,()->service.refund(tx.id(),"admin"));
        verify(gateway,times(1)).refundFull(tx.orderId(),tx.platformTransactionId(),85);
    }
    @Test void refundTimeoutOnlyQueriesAndNeverResends() {
        Transaction tx=paidTransaction(); when(gateway.refundFull(anyString(),anyString(),anyLong())).thenReturn(Result.unknown());
        assertEquals(REFUND_PENDING,service.refund(tx.id(),"admin").status());
        assertThrows(CheckoutService.Conflict.class,()->service.refund(tx.id(),"admin"));
        when(gateway.findRefund(tx.orderId(),tx.platformTransactionId(),85,null)).thenReturn(new Result(Outcome.COMPLETED,"r1",85L,"TWD","0000"));
        assertEquals(REFUNDED,service.reconcile(tx.id()).status());
        verify(gateway,times(1)).refundFull(anyString(),anyString(),anyLong());
    }
    @Test void usesAcknowledgedRefundIdForLaterReconciliation() {
        Transaction tx = paidTransaction();
        when(gateway.refundFull(tx.orderId(), tx.platformTransactionId(), 85))
                .thenReturn(new Result(Outcome.UNKNOWN, "r1", null, null, "UNKNOWN"));
        Transaction pending = service.refund(tx.id(), "admin");
        assertEquals(REFUND_PENDING, pending.status());
        assertEquals("r1", pending.refundTransactionId());
        when(gateway.findRefund(tx.orderId(), tx.platformTransactionId(), 85, "r1"))
                .thenReturn(new Result(Outcome.COMPLETED, "r1", 85L, "TWD", "0000"));
        assertEquals(REFUNDED, service.reconcile(tx.id()).status());
    }

    @Test void refundMismatchIsNotRefunded() {
        Transaction tx=paidTransaction(); when(gateway.refundFull(anyString(),anyString(),anyLong())).thenReturn(new Result(Outcome.COMPLETED,"r1",80L,"TWD","0000"));
        assertEquals(REFUND_MISMATCH,service.refund(tx.id(),"admin").status());
    }
    @Test void explicitRefundDeclineKeepsOriginalPayment() {
        Transaction tx=paidTransaction(); when(gateway.refundFull(anyString(),anyString(),anyLong())).thenReturn(new Result(Outcome.DECLINED,null,null,null,"DENIED"));
        Transaction result=service.refund(tx.id(),"admin"); assertEquals(REFUND_DECLINED,result.status()); assertEquals(tx.platformTransactionId(),result.platformTransactionId());
        assertThrows(CheckoutService.Conflict.class,()->service.refund(tx.id(),"admin"));
        verify(gateway,times(1)).refundFull(anyString(),anyString(),anyLong());
    }
    @Test void unresolvedFirstBatchDoesNotStarveLaterOrders() {
        TransactionStore store=new TransactionStore(db);
        Transaction last=null;
        for (int i=0;i<101;i++) {
            last=create(); store.claimPayment(last.id());
            // Claims can share a timestamp; space them out so the last order is outside the first batch.
            db.update("UPDATE payment_transaction SET updated_at=DATEADD('SECOND',?,CURRENT_TIMESTAMP) WHERE id=?", i-200, last.id());
        }
        when(gateway.findPayment(anyString())).thenReturn(Result.unknown());
        service.reconcilePending();
        verify(gateway,never()).findPayment(last.orderId());
        service.reconcilePending();
        verify(gateway).findPayment(last.orderId());
        assertEquals(PAYMENT_PENDING,service.get(last.id()).status());
    }
    @Test void switchingGatewayModeCannotSendOldTransactions() {
        Transaction tx=create(); CheckoutService changed=new CheckoutService(new TransactionStore(db),gateway,"sandbox");
        assertThrows(CheckoutService.Conflict.class,()->changed.pay(tx.id(),"key")); verifyNoInteractions(gateway);
    }
}
