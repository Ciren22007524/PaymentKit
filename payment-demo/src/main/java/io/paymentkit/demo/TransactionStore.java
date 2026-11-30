package io.paymentkit.demo;

import org.springframework.jdbc.core.*;
import org.springframework.stereotype.Repository;
import java.time.*;
import java.util.*;
import static io.paymentkit.demo.Transaction.Status.*;

@Repository
class TransactionStore {
    private final JdbcTemplate db;
    TransactionStore(JdbcTemplate db) { this.db = db; }
    private final RowMapper<Transaction> mapper = (rs, n) -> new Transaction(rs.getString("id"), rs.getString("order_id"),
            rs.getLong("amount"), rs.getString("currency"), Transaction.Status.valueOf(rs.getString("status")),
            rs.getString("platform_transaction_id"), rs.getString("refund_transaction_id"), rs.getString("result_code"),
            rs.getString("operator_name"), rs.getString("refund_operator"), rs.getString("mode"),
            rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    Transaction create(long amount, String operator, String mode) {
        String id = UUID.randomUUID().toString();
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        db.update("INSERT INTO payment_transaction(id,order_id,amount,currency,status,operator_name,mode,created_at,updated_at) VALUES(?,?,?,'TWD','CREATED',?,?,?,?)",
                id, "PK-" + UUID.randomUUID(), amount, operator, mode, now, now);
        return get(id);
    }
    Transaction get(String id) {
        List<Transaction> rows = db.query("SELECT * FROM payment_transaction WHERE id=?", mapper, id);
        if (rows.isEmpty()) throw new MissingTransaction();
        return rows.get(0);
    }
    List<Transaction> list() { return db.query("SELECT * FROM payment_transaction ORDER BY created_at DESC LIMIT 100", mapper); }
    List<Transaction> pending(String mode) {
        return db.query("SELECT * FROM payment_transaction WHERE mode=? AND status IN ('PAYMENT_PENDING','REFUND_PENDING') ORDER BY updated_at LIMIT 100", mapper, mode);
    }
    // Each update commits before a network call. A second process/request cannot claim the same row.
    boolean claimPayment(String id) {
        return db.update("UPDATE payment_transaction SET status='PAYMENT_PENDING',updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='CREATED'", id) == 1;
    }
    boolean claimRefund(String id, String operator) {
        return db.update("UPDATE payment_transaction SET status='REFUND_PENDING',refund_operator=?,updated_at=CURRENT_TIMESTAMP WHERE id=? AND status='PAID'", operator, id) == 1;
    }
    void recordPendingRefundId(String id, String refundId) {
        db.update("UPDATE payment_transaction SET refund_transaction_id=? WHERE id=? AND status='REFUND_PENDING' AND refund_transaction_id IS NULL",
                refundId, id);
    }
    void checkedPending(String id, Transaction.Status expected) {
        if (expected == PAYMENT_PENDING || expected == REFUND_PENDING)
            db.update("UPDATE payment_transaction SET updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=?", id, expected.name());
    }
    void finish(String id, Transaction.Status expected, Transaction.Status status, String platformId, String refundId, String code) {
        db.update("UPDATE payment_transaction SET status=?, platform_transaction_id=COALESCE(?,platform_transaction_id), refund_transaction_id=COALESCE(?,refund_transaction_id), result_code=?, updated_at=CURRENT_TIMESTAMP WHERE id=? AND status=? AND (refund_transaction_id IS NULL OR refund_transaction_id=COALESCE(?,refund_transaction_id))",
                status.name(), platformId, refundId, safeCode(code), id, expected.name(), refundId);
    }
    private String safeCode(String code) { return code != null && code.matches("[A-Za-z0-9_]{1,64}") ? code : "UNKNOWN"; }
    static final class MissingTransaction extends RuntimeException {}
}
