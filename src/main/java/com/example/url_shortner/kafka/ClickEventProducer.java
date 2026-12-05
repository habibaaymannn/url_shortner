package com.example.url_shortner.kafka;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.kafka.core.KafkaTemplate;

import java.util.UUID;


@Service
@RequiredArgsConstructor
@Slf4j
public class ClickEventProducer {
    private final KafkaTemplate<String, String> kafkaTemplate;

    @Value("${app.kafka.click-topic}")
    private String clickTopic;

    public void publish(UUID linkId, String referrer) {
        try {
            kafkaTemplate.send(clickTopic, linkId.toString(), referrer == null ? "" : referrer)
                    .whenComplete((result, ex) -> {
                        if (ex != null) {
                            log.warn("Click event was not delivered", ex);
                        }
                    });
        } catch (Exception e) {
            log.warn("Could not publish click event", e);
        }
    }
}
