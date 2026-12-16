package dev.chetan.airline.payment;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

@Component
class PaymentListener {

    private final PaymentProcessor processor;
    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper json;

    PaymentListener(PaymentProcessor processor, KafkaTemplate<String, String> kafka, ObjectMapper json) {
        this.processor = processor;
        this.kafka = kafka;
        this.json = json;
    }

    /** If the reply cannot be sent, this fails, Kafka delivers the request again, and the saved result is sent. */
    @KafkaListener(topics = PaymentMessages.REQUESTED)
    void requested(String message) throws Exception {
        PaymentMessages.Completed result =
                processor.process(json.readValue(message, PaymentMessages.Requested.class));
        kafka.send(PaymentMessages.COMPLETED, result.orderReference(), json.writeValueAsString(result))
                .get(10, TimeUnit.SECONDS);
    }
}
