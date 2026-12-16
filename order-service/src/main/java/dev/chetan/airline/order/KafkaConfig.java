package dev.chetan.airline.order;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

import java.util.stream.Stream;

@Configuration
class KafkaConfig {

    @Bean
    KafkaAdmin.NewTopics topics() {
        return new KafkaAdmin.NewTopics(Stream.of(Payments.REQUESTED, Payments.COMPLETED, Payments.COMPLETED + "-dlt")
                .map(t -> TopicBuilder.name(t).partitions(3).replicas(1).build()).toArray(NewTopic[]::new));
    }

    /** Retry for about 15 seconds, then set the message aside on "(topic)-dlt" so the ones behind it can go on. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        ExponentialBackOff backOff = new ExponentialBackOff(500, 2);
        backOff.setMaxElapsedTime(15_000);
        return new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka), backOff);
    }
}
