package com.opay.application;

import com.opay.application.port.ChargeRequest;
import com.opay.application.port.ChargeResult;
import com.opay.application.port.PaymentEventPublisherPort;
import com.opay.application.port.PaymentGatewayPort;
import com.opay.application.port.PaymentRepositoryPort;
import com.opay.domain.Payment;
import com.opay.domain.PaymentDeclinedException;
import com.opay.domain.PaymentStatus;
import com.opay.events.order.OrderCreatedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Faz 7 -- MOCKITO ILE BIRIM TESTI (bu fazda Mockito'yu kullandigimiz TEK yer).
 *
 * <p><b>Mockito nedir?</b> Bir sinifin bagimli oldugu diger parcalari (burada: veritabani,
 * odeme saglayicisi, olay yayincisi) "sahte" nesnelerle degistirmemizi saglar. Sahte nesneye
 * "su cagrilirsa su cevabi ver" deriz ({@code when(...).thenReturn(...)}), sonra "su metod
 * cagrildi mi?" diye sorariz ({@code verify(...)}).</p>
 *
 * <p><b>Ne sagliyor?</b> Cok hizli calisir (milisaniyeler), Docker, veritabani ya da Kafka
 * gerekmez. Sadece tek bir sinifin karar mantigini test eder: "ayni mesaj ikinci kez gelirse
 * odeme saglayicisina tekrar gitmez" gibi.</p>
 *
 * <p><b>Dezavantaji:</b> Sahte nesneler gercegi taklit eder, gercegi degildir. Veritabani
 * kilitleri, SQL hatalari, Kafka davranisi bu testte hic denenmez. Bu yuzden o konular icin
 * diger testlerimiz GERCEK Postgres ve Kafka ile calisir (Testcontainers). Iki yontem birbirinin
 * yerine degil, tamamlayicisi.</p>
 *
 * <p>Payment servisi "hexagonal" yazildigi icin bu test cok kolay: servis sadece arayuzlere
 * (port) bagli, onlari sahte nesneyle degistirmek tek satir.</p>
 */
class PaymentProcessingServiceTest {

    private static final UUID MERCHANT = UUID.fromString("11111111-1111-1111-1111-111111111111");

    // Sahte (mock) nesneler: gercek veritabani ve gercek odeme saglayicisi yok.
    private PaymentRepositoryPort repository;
    private PaymentGatewayPort gateway;
    private PaymentEventPublisherPort publisher;
    private PaymentProcessingService service;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentRepositoryPort.class);
        gateway = mock(PaymentGatewayPort.class);
        publisher = mock(PaymentEventPublisherPort.class);
        service = new PaymentProcessingService(repository, gateway, publisher);
    }

    private static OrderCreatedEvent orderCreated(UUID orderId, String amount) {
        return new OrderCreatedEvent(UUID.randomUUID(), orderId, MERCHANT, new BigDecimal(amount),
                List.of(), Instant.now());
    }

    @Test
    void odemeBasariliysa_kaydedilir_ve_PaymentCompleted_yayinlanir() {
        UUID orderId = UUID.randomUUID();
        when(repository.findByOrderId(orderId)).thenReturn(Optional.empty());
        when(gateway.charge(any(ChargeRequest.class))).thenReturn(new ChargeResult("gw-123"));

        service.process(orderCreated(orderId, "50.00"));

        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(saved.getValue().getMerchantId()).isEqualTo(MERCHANT);   // Faz 6: merchant kaydediliyor
        assertThat(saved.getValue().getGatewayReference()).isEqualTo("gw-123");
        verify(publisher).publishPaymentCompleted(saved.getValue());
    }

    @Test
    void ayniMesajIkinciKezGelirse_odemeSaglayicisinaHicGidilmez() {
        // IDEMPOTENCY: Kafka ayni mesaji iki kez verebilir. Musteriden iki kez para cekmemeliyiz.
        UUID orderId = UUID.randomUUID();
        Payment existing = Payment.completed(orderId, MERCHANT, new BigDecimal("50.00"), "gw-1");
        when(repository.findByOrderId(orderId)).thenReturn(Optional.of(existing));

        service.process(orderCreated(orderId, "50.00"));

        verifyNoInteractions(gateway);          // para cekme denenmedi bile
        verify(repository, never()).save(any());
        verifyNoInteractions(publisher);        // ikinci kez olay da yayinlanmadi
    }

    @Test
    void odemeSaglayicisiReddederse_hataFirlatilir_ve_hicbirsey_kaydedilmez() {
        // Hatayi yutmuyoruz, disari firlatiyoruz. Tekrar deneme ve DLQ isini KafkaConsumerConfig
        // yapiyor. Servis sadece "olmadi" demekle yukumlu.
        UUID orderId = UUID.randomUUID();
        when(repository.findByOrderId(orderId)).thenReturn(Optional.empty());
        when(gateway.charge(any(ChargeRequest.class))).thenThrow(new PaymentDeclinedException("limit asildi"));

        assertThatThrownBy(() -> service.process(orderCreated(orderId, "20000.00")))
                .isInstanceOf(PaymentDeclinedException.class);

        verify(repository, never()).save(any());
        verifyNoInteractions(publisher);
    }

    @Test
    void denemelerBitincce_FAILED_kaydi_yazilir_ve_PaymentFailed_yayinlanir() {
        UUID orderId = UUID.randomUUID();
        when(repository.findByOrderId(orderId)).thenReturn(Optional.empty());

        service.recordFailureAfterExhaustion(orderId, MERCHANT, new BigDecimal("20000.00"), "limit asildi");

        ArgumentCaptor<Payment> saved = ArgumentCaptor.forClass(Payment.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(PaymentStatus.FAILED);
        assertThat(saved.getValue().getMerchantId()).isEqualTo(MERCHANT);
        assertThat(saved.getValue().getFailureReason()).isEqualTo("limit asildi");
        verify(publisher).publishPaymentFailed(saved.getValue());
    }

    @Test
    void zatenKaydiOlanOdeme_denemeler_bitince_ezilmez() {
        UUID orderId = UUID.randomUUID();
        Payment completed = Payment.completed(orderId, MERCHANT, new BigDecimal("50.00"), "gw-1");
        when(repository.findByOrderId(orderId)).thenReturn(Optional.of(completed));

        service.recordFailureAfterExhaustion(orderId, MERCHANT, new BigDecimal("50.00"), "gec gelen hata");

        verify(repository, never()).save(any());
        verifyNoInteractions(publisher);
    }

    @Test
    void basarisizOdemeElleTekrarDenenir_basarili_olursa_COMPLETED_olur() {
        UUID orderId = UUID.randomUUID();
        Payment failed = Payment.failed(orderId, MERCHANT, new BigDecimal("50.00"), "zaman asimi");
        when(repository.findByOrderId(orderId)).thenReturn(Optional.of(failed));
        when(gateway.charge(any(ChargeRequest.class))).thenReturn(new ChargeResult("gw-retry"));
        when(repository.save(any(Payment.class))).thenAnswer(inv -> inv.getArgument(0));

        Payment result = service.retry(orderId);

        assertThat(result.getStatus()).isEqualTo(PaymentStatus.COMPLETED);
        assertThat(result.getAttemptCount()).isEqualTo(2);   // 1. deneme + elle tekrar
        verify(publisher).publishPaymentCompleted(result);
    }

    @Test
    void zatenBasariliOdemeyeTekrarDeneme_hicbirsey_yapmaz() {
        // Admin yanlislikla "retry"a iki kez basarsa musteriden iki kez para cekilmemeli.
        UUID orderId = UUID.randomUUID();
        Payment completed = Payment.completed(orderId, MERCHANT, new BigDecimal("50.00"), "gw-1");
        when(repository.findByOrderId(orderId)).thenReturn(Optional.of(completed));

        Payment result = service.retry(orderId);

        assertThat(result).isSameAs(completed);
        verifyNoInteractions(gateway);
        verifyNoInteractions(publisher);
    }
}
