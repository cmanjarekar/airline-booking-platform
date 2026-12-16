package dev.chetan.airline.payment;

import dev.chetan.airline.payment.PaymentMessages.Completed;
import dev.chetan.airline.payment.PaymentMessages.Kind;
import dev.chetan.airline.payment.PaymentMessages.Outcome;
import dev.chetan.airline.payment.PaymentMessages.Requested;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/** Simulates a payment provider. The token "tok_declined" is always refused. */
@Service
class PaymentProcessor {

    private static final String DECLINED_TOKEN = "tok_declined";

    private final JdbcClient jdbc;

    PaymentProcessor(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Each payment id is processed once. If the request is delivered again, the first result is returned. */
    @Transactional
    public Completed process(Requested r) {
        Optional<Outcome> earlier = jdbc.sql("SELECT outcome FROM payments WHERE id = ?").param(r.paymentId())
                .query(String.class).optional().map(Outcome::valueOf);
        Outcome outcome = earlier.orElseGet(() -> decideAndSave(r));
        return new Completed(r.paymentId(), r.orderReference(), r.kind(), r.amountMinor(), outcome);
    }

    private Outcome decideAndSave(Requested r) {
        Outcome outcome;
        if (r.kind() == Kind.REFUND) {
            requireEnoughCharged(r);
            outcome = Outcome.REFUNDED;
        } else {
            outcome = DECLINED_TOKEN.equals(r.paymentToken()) ? Outcome.DECLINED : Outcome.AUTHORISED;
        }
        jdbc.sql("""
                        INSERT INTO payments (id, order_reference, kind, amount_minor, currency, outcome)
                        VALUES (?, ?, ?, ?, ?, ?)""")
                .params(r.paymentId(), r.orderReference(), r.kind().name(), r.amountMinor(), r.currency(),
                        outcome.name())
                .update();
        return outcome;
    }

    /** A second opinion on the order service: whatever it asks for, an order never gets back more than was paid. */
    private void requireEnoughCharged(Requested r) {
        long balance = jdbc.sql("""
                        SELECT coalesce(sum(CASE outcome WHEN 'AUTHORISED' THEN amount_minor
                                                         WHEN 'REFUNDED' THEN -amount_minor ELSE 0 END), 0)::bigint
                        FROM payments WHERE order_reference = ?""")
                .param(r.orderReference()).query(Long.class).single();
        if (r.amountMinor() > balance) {
            throw new IllegalStateException("Refund of " + r.amountMinor() + " for " + r.orderReference()
                    + " is more than the " + balance + " that was paid");
        }
    }
}
