package io.paymentkit.linepay;

/** Transport-independent operations. No customer payment code may be persisted or logged. */
public interface LinePayOffline {
    enum Outcome { COMPLETED, DECLINED, UNKNOWN }
    record Payment(String orderId, long amount, String currency, String oneTimeKey) {
        public Payment {
            if (orderId == null || orderId.isBlank() || amount <= 0 || !"TWD".equals(currency)
                    || oneTimeKey == null || oneTimeKey.isBlank() || oneTimeKey.length() > 256)
                throw new IllegalArgumentException("Invalid payment input");
        }
        @Override public String toString() { return "Payment[orderId=" + orderId + ", amount=" + amount + ", currency=" + currency + ", oneTimeKey=REDACTED]"; }
    }
    /** An unknown refund may carry an acknowledged refund ID for later reconciliation. */
    record Result(Outcome outcome, String transactionId, Long amount, String currency, String code) {
        public static Result unknown() { return new Result(Outcome.UNKNOWN, null, null, null, "UNKNOWN"); }
    }
    Result pay(Payment payment);
    Result findPayment(String orderId);
    Result refund(String transactionId, long amount);
    /** Refund the entire order, with the original payment ID and expected amount for reconciliation. */
    default Result refundFull(String orderId, String transactionId, long amount) {
        return refund(transactionId, amount);
    }
    Result findRefund(String orderId, String transactionId, long amount);
    default Result findRefund(String orderId, String transactionId, long amount, String refundId) {
        return findRefund(orderId, transactionId, amount);
    }
}
