package dev.chetan.airline.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.chetan.airline.payment.PaymentMessages.Completed;
import dev.chetan.airline.payment.PaymentMessages.Kind;
import dev.chetan.airline.payment.PaymentMessages.Outcome;
import dev.chetan.airline.payment.PaymentMessages.Requested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

@SpringBootTest
class PaymentProcessorIT {

    private static final List<String> REPLIES = new CopyOnWriteArrayList<>();

    @TestConfiguration
    static class Infrastructure {

        @Bean
        @ServiceConnection
        PostgreSQLContainer<?> postgres() {
            return new PostgreSQLContainer<>("postgres:17-alpine");
        }

        @Bean
        @ServiceConnection
        KafkaContainer kafka() {
            return new KafkaContainer("apache/kafka:3.9.1");
        }

        @KafkaListener(topics = PaymentMessages.COMPLETED, groupId = "test")
        void reply(String message) {
            REPLIES.add(message);
        }
    }

    @Autowired
    PaymentProcessor processor;
    @Autowired
    KafkaTemplate<String, String> kafka;
    @Autowired
    ObjectMapper json;

    @Test
    void aRepeatedRequestChargesOnceAndGetsTheSameAnswer() throws Exception {
        Requested charge = request("AAAAAA", Kind.CHARGE, 100, "tok_visa");
        String message = json.writeValueAsString(charge);
        kafka.send(PaymentMessages.REQUESTED, "AAAAAA", message);
        kafka.send(PaymentMessages.REQUESTED, "AAAAAA", message);
        await().atMost(Duration.ofSeconds(30)).untilAsserted(() ->
                assertThat(REPLIES).filteredOn(r -> r.contains(charge.paymentId().toString())).hasSize(2));
        assertThat(json.readValue(REPLIES.getFirst(), Completed.class).outcome()).isEqualTo(Outcome.AUTHORISED);

        // Only 100 was really charged, so 150 cannot be refunded.
        assertThatThrownBy(() -> processor.process(request("AAAAAA", Kind.REFUND, 150, "tok_visa")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(processor.process(request("AAAAAA", Kind.REFUND, 100, "tok_visa")).outcome())
                .isEqualTo(Outcome.REFUNDED);
        assertThatThrownBy(() -> processor.process(request("AAAAAA", Kind.REFUND, 1, "tok_visa")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aDeclinedChargeCannotBeRefunded() {
        assertThat(processor.process(request("BBBBBB", Kind.CHARGE, 100, "tok_declined")).outcome())
                .isEqualTo(Outcome.DECLINED);
        assertThatThrownBy(() -> processor.process(request("BBBBBB", Kind.REFUND, 100, "tok_declined")))
                .isInstanceOf(IllegalStateException.class);
    }

    private static Requested request(String order, Kind kind, long amount, String token) {
        return new Requested(UUID.randomUUID(), order, kind, amount, "GBP", token);
    }
}
