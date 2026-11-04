package io.paymentkit.demo;

import java.time.Instant;

public record Transaction(String id, String orderId, long amount, String currency, Status status,
                          String platformTransactionId, String refundTransactionId, String resultCode,
                          String operatorName, String refundOperator, String mode, Instant createdAt, Instant updatedAt) {
    public enum Status { CREATED, PAYMENT_PENDING, PAID, DECLINED, AMOUNT_MISMATCH, REFUND_PENDING, REFUND_MISMATCH, REFUNDED, REFUND_DECLINED }
}
