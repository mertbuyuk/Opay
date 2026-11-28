package com.opay.confıg;

import com.opay.application.PaymentProcessingService;
import com.opay.domain.PaymentDeclinedException;
import com.opay.events.order.OrderCreatedEvent;
import com.opay.events.topic.KafkaTopics;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

/**
 * Faz 7: Payment servisi icin "tekrar dene + olu mektup kutusu" (retry + dead-letter) ayari.
 *
 * <p><b>Sorun neydi?</b> Bu ayar yokken odeme bir kere hata verirse (ornegin odeme saglayicisi
 * cevap vermedi, ya da kart reddedildi) Kafka mesaji ayni sekilde tekrar tekrar verirdi ya da
 * hata sessizce kaybolurdu. Siparis sonsuza kadar PAYMENT_PENDING'de kalirdi, kimse "odeme
 * olmadi" diye haber almazdi.</p>
 *
 * <p><b>Simdi ne oluyor?</b></p>
 * <ol>
 *   <li><b>Gecici hata</b> (odeme saglayicisi zaman asimina ugradi): mesaj 3 kere denenir
 *       (ilk deneme + 2 tekrar). Denemeler arasinda once 500 ms, sonra 1 sn beklenir. Cogu
 *       gecici hata bu surede duzelir.</li>
 *   <li><b>Kesin red</b> ({@link PaymentDeclinedException}, ornegin tutar limiti asildi):
 *       tekrar denemenin anlami yok, sonuc hic degismez. Bu yuzden hic beklemeden dogrudan
 *       sonraki adima gecilir.</li>
 *   <li><b>Denemeler bitince</b> iki sey olur:
 *     <ul>
 *       <li>Mesaj {@link KafkaTopics#PAYMENTS_DLQ} konusuna (olu mektup kutusu) kopyalanir. Mesaj
 *           kaybolmaz, bir insan sonra bakip tekrar gonderebilir.</li>
 *       <li>{@link PaymentProcessingService#recordFailureAfterExhaustion} calisir: veritabanina
 *           FAILED kaydi yazilir ve PaymentFailed olayi gonderilir. Order servisi bunu duyup
 *           siparisi CANCELLED yapar, Inventory da stogu geri verir. Bu ikinci adim olmasa
 *           siparis PAYMENT_PENDING'de takili kalirdi.</li>
 *     </ul>
 *   </li>
 * </ol>
 *
 * <p>Spring Boot, tanimli {@link CommonErrorHandler} bean'ini otomatik olarak tum
 * {@code @KafkaListener}'lara baglar, ekstra bir kayit gerekmez.</p>
 */
@Configuration
@Slf4j
public class KafkaConsumerConfig {

    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaTemplate<String, Object> kafkaTemplate,
                                                PaymentProcessingService paymentProcessingService) {

        // Basarisiz mesaji payments.dlq konusuna, ayni partition numarasiyla yollar.
        DeadLetterPublishingRecoverer dlqRecoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, ex) -> new TopicPartition(KafkaTopics.PAYMENTS_DLQ, record.partition()));

        // Denemeler bittiginde calisacak is: once DLQ'ya kopyala, sonra FAILED kaydini yaz.
        ConsumerRecordRecoverer recoverer = (record, exception) -> {
            dlqRecoverer.accept(record, exception);

            if (record.value() instanceof OrderCreatedEvent event) {
                paymentProcessingService.recordFailureAfterExhaustion(
                        event.getOrderId(), event.getMerchantId(), event.getTotalAmount(),
                        rootCauseMessage(exception));
            } else {
                // Mesaj hic okunamamis olabilir (bozuk JSON). Bu durumda siparisi bilemeyiz,
                // sadece DLQ'ya birakip uyari yaziyoruz.
                log.warn("Basarisiz kayit OrderCreatedEvent degil (topic={}, tip={}) -- sadece DLQ'ya "
                                + "yazildi, FAILED kaydi olusturulmadi",
                        record.topic(), record.value() == null ? "null" : record.value().getClass());
            }
        };

        // Toplam 3 deneme: ilk deneme + 2 tekrar. Bekleme: 500 ms, sonra 1000 ms.
        // (MockPaymentGatewayAdapter'in "flaky-attempts: 2" ayari tam bu sinira oturuyor:
        // ilk iki deneme gecici hata verir, ucuncu deneme basarili olur.)
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(2);
        backOff.setInitialInterval(500L);
        backOff.setMultiplier(2.0);
        backOff.setMaxInterval(5000L);

        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, backOff);
        // Kesin red teknik bir hata degil, is karari. Tekrar denemek sadece zaman kaybettirir.
        errorHandler.addNotRetryableExceptions(PaymentDeclinedException.class);
        return errorHandler;
    }

    /**
     * Listener icinde atilan hata, hata yoneticisine "ListenerExecutionFailedException" icinde
     * sarilmis olarak gelir. Gercek mesaji (ornegin "tutar limiti asildi") gostermek icin bir
     * kat aciyoruz.
     */
    private static String rootCauseMessage(Exception exception) {
        Throwable cause = exception.getCause() != null ? exception.getCause() : exception;
        return cause.getMessage();
    }
}
