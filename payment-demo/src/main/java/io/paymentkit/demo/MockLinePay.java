package io.paymentkit.demo;

import io.paymentkit.linepay.LinePayOffline;

/** Deterministic test gateway. It NEVER sends money and cannot accept real customer codes. */
final class MockLinePay implements LinePayOffline {
    @Override public Result pay(Payment p) {
        return switch (p.oneTimeKey()) {
            case "mock-approved" -> new Result(Outcome.COMPLETED, "mock-" + p.orderId(), p.amount(), p.currency(), "MOCK_APPROVED");
            case "mock-declined" -> new Result(Outcome.DECLINED, null, null, null, "MOCK_DECLINED");
            case "mock-mismatch" -> new Result(Outcome.COMPLETED, "mock-" + p.orderId(), p.amount() + 1, p.currency(), "MOCK_APPROVED");
            case "mock-timeout" -> Result.unknown();
            default -> new Result(Outcome.DECLINED, null, null, null, "MOCK_TEST_CODE_REQUIRED");
        };
    }
    @Override public Result findPayment(String orderId) { return Result.unknown(); }
    @Override public Result refund(String id, long amount) {
        return new Result(Outcome.COMPLETED, "refund-" + id, amount, "TWD", "MOCK_REFUNDED");
    }
    @Override public Result findRefund(String orderId, String id, long amount) { return Result.unknown(); }
}
