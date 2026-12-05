package com.example.url_shortner.kafka;

import com.example.url_shortner.entity.Click;
import com.example.url_shortner.repository.ClickRepository;
import lombok.RequiredArgsConstructor;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Service;
import com.example.url_shortner.repository.LinkRepository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ClickEventConsumer {

    private final LinkRepository linkRepository;
    private final ClickRepository clickRepository;

    @KafkaListener(topics = "${app.kafka.click-topic}")
    public void onClick(ConsumerRecord<String, String> record) {
        Click click = new Click();
        click.setLink(linkRepository.getReferenceById(UUID.fromString(record.key())));
        click.setClickedAt(LocalDateTime.ofInstant(
                Instant.ofEpochMilli(record.timestamp()), ZoneId.systemDefault()));

        String referrer = record.value();
        click.setReferrer(referrer == null || referrer.isBlank() ? null : referrer);

        clickRepository.save(click);
    }
}
