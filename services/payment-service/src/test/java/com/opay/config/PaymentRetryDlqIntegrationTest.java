package com.opay.config;

import com.opay.events.order.OrderCreatedEvent;
import com.opay.events.topic.KafkaTopics;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Faz 7 -- ENTEGRASYON TESTI (Testcontainers): tekrar deneme + olu mektup kutusu (DLQ).
 *
 * <p><b>Testcontainers nedir?</b> Test baslarken Docker ile GERCEK bir Postgres ve GERCEK bir Kafka
 * ayaga kaldirir, test bitince siler. Bilgisayarina kurulum gerekmez, sadece Docker calismali.
 * Sahte (mock) nesne yok: kod, canlidakiyle ayni veritabani ve ayni Kafka ile konusur.</p>
 *
 * <p><b>Ne sagliyor?</b> "Odeme reddedilince siparis PENDING'de takili kaliyor" hatasini
 * (Faz 5'te bulmustuk) tam olarak, uctan uca test eder: Kafka'ya mesaj birak -> Payment servisi
 * mesaji alsin -> hata versin -> tekrar denesin -> sonunda FAILED yazsin -> mesaj DLQ'ya gitsin.
 * Mockito bunu yapamaz, cunku Kafka'nin tekrar deneme davranisi sahte nesnede yok.</p>
 *
 * <p><b>Dezavantaji:</b> Yavas (container baslatmak ~20-40 sn) ve Docker ister. Docker yoksa
 * bu test ATLANIR, hata vermez ({@code disabledWithoutDocker}).</p>
 *
 * <p>Outbox yayincisi (relay) bu testte bilerek kapali: PaymentFailed olayinin Kafka'ya
 * gitmesini degil, outbox TABLOSUNA yazilmasini kontrol ediyoruz. Relay'in kendi testi
 * libs/outbox icinde.</p>
 */
@SpringBootTest(properties = {
        // Outbox yayincisi 1 saat bekler, yani test boyunca calismaz.
        // Outbox yayincisi (relay) 1 saat bekler, yani test boyunca calismaz.
        "opay.outbox.poll-interval-ms=3600000",
        // JwtDecoder (token dogrulayici) olussun diye sahte bir issuer. Adres tembel (lazy) kullanilir,
        // test sirasinda Keycloak'a baglanilmaz.
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:1/realms/test",
        "opay.outbox.cleanup-interval-ms=3600000"
})
@Testcontainers(disabledWithoutDocker = true)
class PaymentRetryDlqIntegrationTest {

    private static final UUID MERCHANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    // Gercek Postgres ve gercek Kafka, Docker icinde.
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:3.8.0");

    // Container'larin adresleri test basinda belli olur, bu yuzden uygulamaya burada veriyoruz.
    @DynamicPropertySource
    static void baglantilar(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    private KafkaTemplate<String, Object> kafkaTemplate;

    @Autowired
    private JdbcTemplate jdbc;

    private void orderCreatedGonder(UUID orderId, String tutar) {
        OrderCreatedEvent event = new OrderCreatedEvent(UUID.randomUUID(), orderId, MERCHANT,
                new BigDecimal(tutar), List.of(), Instant.now());
        kafkaTemplate.send(KafkaTopics.ORDER_CREATED, orderId.toString(), event);
    }

    @Test
    void gecici_hata_tekrar_denemeyle_duzelir_ve_odeme_COMPLETED_olur() {
        // Sahte odeme saglayicisi (MockPaymentGatewayAdapter) her siparisin ilk 2 denemesinde
        // zaman asimi verir, 3. denemede basarili olur. KafkaConsumerConfig 3 deneme yapar.
        UUID orderId = UUID.randomUUID();

        orderCreatedGonder(orderId, "50.00");

        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(odemeDurumu(orderId)).isEqualTo("COMPLETED"));
        assertThat(outboxSatiri(KafkaTopics.PAYMENT_COMPLETED, orderId)).isEqualTo(1);
        assertThat(outboxSatiri(KafkaTopics.PAYMENT_FAILED, orderId)).isZero();
    }

    @Test
    void kesin_red_tekrar_denenmez_FAILED_yazilir_PaymentFailed_outboxa_gider_mesaj_DLQ_ya_kopyalanir() {
        // 20000 > 10000 (decline-above-amount): kesin red, tekrar denemenin anlami yok.
        UUID orderId = UUID.randomUUID();

        orderCreatedGonder(orderId, "20000.00");

        // 1) Veritabaninda FAILED kaydi var, sebep yazili ve merchant dogru.
        await().atMost(Duration.ofSeconds(60)).untilAsserted(() ->
                assertThat(odemeDurumu(orderId)).isEqualTo("FAILED"));
        assertThat(jdbc.queryForObject(
                "select failure_reason from payments where order_id = ?", String.class, orderId))
                .contains("exceeds");
        assertThat(jdbc.queryForObject(
                "select merchant_id from payments where order_id = ?", UUID.class, orderId))
                .isEqualTo(MERCHANT);

        // 2) Order servisinin duyabilmesi icin PaymentFailed olayi outbox'a yazildi.
        assertThat(outboxSatiri(KafkaTopics.PAYMENT_FAILED, orderId)).isEqualTo(1);

        // 3) Ham mesaj olu mektup kutusuna (payments.dlq) kopyalandi, kaybolmadi.
        assertThat(dlqdaVarMi(orderId)).isTrue();
    }

    // ---------- yardimcilar ----------

    private String odemeDurumu(UUID orderId) {
        List<String> rows = jdbc.queryForList(
                "select status from payments where order_id = ?", String.class, orderId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private int outboxSatiri(String topic, UUID orderId) {
        Integer count = jdbc.queryForObject(
                "select count(*) from outbox_events where topic = ? and message_key = ?",
                Integer.class, topic, orderId.toString());
        return count == null ? 0 : count;
    }

    /** payments.dlq konusunu ham olarak okur ve bu siparisin mesaji orada mi diye bakar. */
    private boolean dlqdaVarMi(UUID orderId) {
        Map<String, Object> props = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(KafkaTopics.PAYMENTS_DLQ));
            long bitis = System.currentTimeMillis() + 30_000;
            while (System.currentTimeMillis() < bitis) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofSeconds(1));
                for (ConsumerRecord<String, String> record : records) {
                    if (orderId.toString().equals(record.key())) {
                        return true;
                    }
                }
            }
            return false;
        }
    }
}
