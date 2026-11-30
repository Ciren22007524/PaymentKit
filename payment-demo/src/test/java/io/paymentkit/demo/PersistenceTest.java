package io.paymentkit.demo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.core.io.ClassPathResource;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
import static io.paymentkit.demo.Transaction.Status.*;

class PersistenceTest {
    @TempDir Path temp;
    @Test void pendingPaymentAndRefundSurviveDatabaseCloseAndReopen() {
        String url="jdbc:h2:file:" + temp.resolve("paymentkit");
        DriverManagerDataSource source=new DriverManagerDataSource(url,"sa","");
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql")).execute(source);
        JdbcTemplate db=new JdbcTemplate(source); TransactionStore first=new TransactionStore(db);
        Transaction pay=first.create(85,"cashier","mock"); assertTrue(first.claimPayment(pay.id()));
        Transaction refund=first.create(85,"cashier","mock"); first.claimPayment(refund.id());
        first.finish(refund.id(),PAYMENT_PENDING,PAID,"123",null,"0000"); first.claimRefund(refund.id(),"admin");
        first.recordPendingRefundId(refund.id(), "456");
        db.execute("SHUTDOWN");
        TransactionStore restarted=new TransactionStore(new JdbcTemplate(new DriverManagerDataSource(url,"sa","")));
        assertEquals(PAYMENT_PENDING,restarted.get(pay.id()).status());
        assertEquals(pay.orderId(),restarted.get(pay.id()).orderId()); assertFalse(restarted.claimPayment(pay.id()));
        assertEquals(REFUND_PENDING,restarted.get(refund.id()).status()); assertEquals("123",restarted.get(refund.id()).platformTransactionId());
        assertEquals("456", restarted.get(refund.id()).refundTransactionId());
        assertFalse(restarted.claimRefund(refund.id(),"admin")); assertEquals(2,restarted.pending("mock").size());
    }
}
