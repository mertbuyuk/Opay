package com.opay.service;

import com.opay.cache.ProductCachePort;
import com.opay.cache.StockSnapshot;
import com.opay.events.order.OrderItemEvent;
import com.opay.messaging.InventoryEventPublisher;
import com.opay.repository.ProductStockRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Faz 7 -- ESZAMANLILIK (CONCURRENCY) TESTI.
 *
 * <p><b>Sorun:</b> Stok 10 iken ayni anda 30 kisi 1'er adet siparis verirse ne olur? Kilit olmasa
 * her istek "stok 10, yeterli" diye bakip hepsi gecerdi ve stok -20'ye dusmeye calisirdi
 * (ya da hepsi okudugu ayni sayidan dusup "kayip guncelleme" olurdu). Ortada 10'dan fazla satilmis
 * urun olurdu. Buna "overselling" denir ve e-ticarette en kotu hatalardan biridir.</p>
 *
 * <p><b>Cozum (koddaki):</b> {@code findByMerchantIdAndSkuForUpdate} stok satirini
 * kilitler (PESSIMISTIC_WRITE, SQL'de {@code SELECT ... FOR UPDATE}). Ayni satira gelen diger
 * istekler siraya girer. Biri bitince siradaki guncel sayiyi gorur.</p>
 *
 * <p><b>Bu test ne sagliyor?</b> Kilit calisiyor mu diye gercekten dener: 30 thread ayni anda
 * baslar, tam 10 tanesi basarili, 20 tanesi "stok yok" almali, stok tam 0'da kalmali.
 * Birisi gelecekte kilidi kazara kaldirirsa bu test KIRMIZI olur. Bunu elle denemek neredeyse
 * imkansiz (yarisma durumu her calistirmada olmaz), o yuzden otomatik test sart.</p>
 *
 * <p>Bu testte Mockito YOK: gercek Postgres (Testcontainers) kullaniyoruz. Cunku kilit,
 * veritabaninin ozelligi. Sahte nesne kilit tutamaz. Redis yerine ise kucuk bir "sahte" sinif
 * (FakeCache) kullaniyoruz. Bu elle yazilmis sahte nesne, Mockito'nun yaptigi isin elle yapilmis
 * halidir.</p>
 *
 * <p>Docker yoksa test atlanir.</p>
 */
@SpringBootTest(properties = {
        // Kafka dinleyicileri kapali: bu testte Kafka'ya ihtiyacimiz yok, kodu dogrudan cagiriyoruz.
        "spring.kafka.listener.auto-startup=false",
        // Outbox yayincisi 1 saat bekler (calismaz).
        // Outbox yayincisi (relay) 1 saat bekler, yani test boyunca calismaz.
        "opay.outbox.poll-interval-ms=3600000",
        // JwtDecoder (token dogrulayici) olussun diye sahte bir issuer. Adres tembel (lazy) kullanilir,
        // test sirasinda Keycloak'a baglanilmaz.
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:1/realms/test",
        "opay.outbox.cleanup-interval-ms=3600000"
})
@Testcontainers(disabledWithoutDocker = true)
class ReserveStockConcurrencyTest {

    private static final UUID MERCHANT = UUID.fromString("33333333-3333-3333-3333-333333333333");

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void baglantilar(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    /** Redis'in yerine gecen, bellekte calisan sahte onbellek. Gercek Redis'e ihtiyac yok. */
    @TestConfiguration
    static class FakeCacheConfig {
        @Bean
        @Primary
        ProductCachePort fakeCache() {
            return new ProductCachePort() {
                @Override
                public Optional<StockSnapshot> get(UUID merchantId, String sku) {
                    return Optional.empty();   // hep "yok" de, her zaman veritabanina git
                }

                @Override
                public void put(StockSnapshot snapshot) {
                }

                @Override
                public void evict(UUID merchantId, String sku) {
                }
            };
        }

        /**
         * Kafka'ya olay gonderen sinifin yerine gecen bos nesne. Bu testte Kafka calismiyor ve
         * konumuz olay gondermek degil, stok kilidi. Gercek yayinci Kafka'ya baglanmaya calisip
         * her cagrida beklerdi. (Burada Mockito'yu sadece "bos nesne uret" diye kullaniyoruz.)
         */
        @Bean
        @Primary
        InventoryEventPublisher fakePublisher() {
            return Mockito.mock(InventoryEventPublisher.class);
        }
    }

    @Autowired
    private InventoryService inventoryService;

    @Autowired
    private ProductStockRepository stockRepository;

    @Test
    void stok10iken_30_esZamanliSiparis_tam10u_basarili_olur_stok_eksiye_dusmez() throws Exception {
        String sku = "CONC-" + UUID.randomUUID();
        inventoryService.upsertStock(MERCHANT, sku, 10);

        int istekSayisi = 30;
        List<ReservationOutcome> sonuclar = esZamanliCalistir(istekSayisi, () ->
                inventoryService.reserveStock(UUID.randomUUID(), MERCHANT, List.of(urun(sku, 1))));

        long basarili = sonuclar.stream().filter(s -> s.type() == ReservationOutcome.Type.RESERVED).count();
        long stokYok = sonuclar.stream().filter(s -> s.type() == ReservationOutcome.Type.OUT_OF_STOCK).count();

        assertThat(basarili).as("tam 10 siparis stok bulmali").isEqualTo(10);
        assertThat(stokYok).as("kalan 20 siparis 'stok yok' almali").isEqualTo(20);

        var stok = stockRepository.findByMerchantIdAndSku(MERCHANT, sku).orElseThrow();
        assertThat(stok.getAvailableQuantity()).as("stok 0'da kalmali, eksiye dusmemeli").isZero();
        assertThat(stok.getReservedQuantity()).as("tam 10 adet rezerve edilmis olmali").isEqualTo(10);
    }

    @Test
    void ayniSiparisMesaji_ayniAnda_5kez_gelirse_stok_sadece_1kez_dusulur() throws Exception {
        // Kafka ayni mesaji birden fazla kez verebilir (yeniden dagitim, yeniden gonderim).
        // Stok sadece BIR kez dusmeli. Garanti iki katmanli: reservation tablosundaki UNIQUE
        // (order_id, sku) kurali ve stok satirinin kilidi.
        String sku = "DUP-" + UUID.randomUUID();
        inventoryService.upsertStock(MERCHANT, sku, 10);
        UUID ayniSiparis = UUID.randomUUID();

        // Bazi cagrilar UNIQUE kuralina carpip hata firlatabilir. Bu BEKLENEN davranis, test hata
        // sayisina degil sonuca (stok) bakiyor.
        esZamanliCalistirHataliOlabilir(5, () ->
                inventoryService.reserveStock(ayniSiparis, MERCHANT, List.of(urun(sku, 3))));

        var stok = stockRepository.findByMerchantIdAndSku(MERCHANT, sku).orElseThrow();
        assertThat(stok.getAvailableQuantity()).as("3 adet sadece bir kez dusmeli: 10 - 3").isEqualTo(7);
        assertThat(stok.getReservedQuantity()).isEqualTo(3);
    }

    // ---------- yardimcilar ----------

    private static OrderItemEvent urun(String sku, int adet) {
        return new OrderItemEvent(sku, adet, new BigDecimal("5.00"));
    }

    /**
     * Ayni isi N thread'de ayni anda baslatir. "Start kapisi" (latch) sayesinde tum thread'ler
     * hazir olana kadar bekler, sonra HEP BIRLIKTE baslar. Boylece gercek bir yarisma olusur.
     */
    private static List<ReservationOutcome> esZamanliCalistir(int adet, java.util.concurrent.Callable<ReservationOutcome> is)
            throws Exception {
        ExecutorService havuz = Executors.newFixedThreadPool(adet);
        CountDownLatch hazir = new CountDownLatch(adet);
        CountDownLatch basla = new CountDownLatch(1);
        List<Future<ReservationOutcome>> gelecekler = new ArrayList<>();
        for (int i = 0; i < adet; i++) {
            gelecekler.add(havuz.submit(() -> {
                hazir.countDown();
                basla.await();          // herkes burada bekler
                return is.call();
            }));
        }
        hazir.await();
        basla.countDown();              // kapi acildi, hepsi ayni anda kosar
        List<ReservationOutcome> sonuclar = new ArrayList<>();
        for (Future<ReservationOutcome> f : gelecekler) {
            sonuclar.add(f.get(60, TimeUnit.SECONDS));
        }
        havuz.shutdown();
        return sonuclar;
    }

    /** Ustteki gibi, ama thread'lerden bazilari hata firlatirsa test patlamaz, sadece sayilir. */
    private static int esZamanliCalistirHataliOlabilir(int adet, java.util.concurrent.Callable<ReservationOutcome> is)
            throws Exception {
        ExecutorService havuz = Executors.newFixedThreadPool(adet);
        CountDownLatch hazir = new CountDownLatch(adet);
        CountDownLatch basla = new CountDownLatch(1);
        AtomicInteger hatali = new AtomicInteger();
        List<Future<?>> gelecekler = new ArrayList<>();
        for (int i = 0; i < adet; i++) {
            gelecekler.add(havuz.submit(() -> {
                hazir.countDown();
                try {
                    basla.await();
                    is.call();
                } catch (Exception e) {
                    hatali.incrementAndGet();
                }
            }));
        }
        hazir.await();
        basla.countDown();
        for (Future<?> f : gelecekler) {
            f.get(60, TimeUnit.SECONDS);
        }
        havuz.shutdown();
        return hatali.get();
    }
}
