package com.opay.events;

import com.opay.events.inventory.InventoryOutOfStockEvent;
import com.opay.events.inventory.InventoryReservedEvent;
import com.opay.events.order.OrderCancelledEvent;
import com.opay.events.order.OrderCreatedEvent;
import com.opay.events.payment.PaymentCompletedEvent;
import com.opay.events.payment.PaymentFailedEvent;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Faz 7 -- SOZLESME (CONTRACT) TESTI.
 *
 * <p><b>Sorun:</b> Servisler birbirini dogrudan cagirmiyor, Kafka'ya JSON mesaj birakiyor. Order
 * servisi "OrderCreated" mesajini yazar, Payment ve Inventory okur. Biri bu mesajdaki bir alanin
 * adini degistirirse (ornegin {@code totalAmount} -> {@code total}) derleme hatasi VERMEZ, her
 * servis kendi kodunda mutlu mutlu derlenir. Ama canlida Payment mesajdaki tutari artik bulamaz
 * ve para cekemez. Bu hata ancak canlida ortaya cikar.</p>
 *
 * <p><b>Cozum:</b> Mesajin JSON seklini "sozlesme" olarak bir dosyaya yaziyoruz
 * ({@code src/test/resources/contracts/*.json}). Bu test iki sey kontrol eder:</p>
 * <ol>
 *   <li><b>Okuma:</b> Sozlesme dosyasindaki JSON, olay sinifina sorunsuz okunabiliyor mu?
 *       (Yani eski bir mesaj gelse bile okuyabiliyoruz.)</li>
 *   <li><b>Yazma:</b> Olay sinifindan uretilen JSON'un alan adlari sozlesmedekiyle birebir ayni mi?
 *       Biri alani silerse, adini degistirirse ya da yeni alan eklerse test KIRMIZI olur ve o
 *       kisi "bu sozlesmeyi bilerek mi degistiriyorsun?" diye durup dusunur.</li>
 * </ol>
 *
 * <p>Gercek dunyada bunun hazir araclari var (Pact, Spring Cloud Contract). Onlar mesaji
 * ureten ve tuketen servisin testlerini ayri ayri ve otomatik baglar. Burada ayni fikri
 * ek kutuphane kurmadan, elle yapiyoruz ki mantigi gorebilelim.</p>
 */
class EventContractTest {

    private static final ObjectMapper MAPPER = JsonMapper.builder().build();

    // ---------- OrderCreated ----------

    @Test
    void orderCreated_sozlesmedekiJsonOkunabilir() throws IOException {
        OrderCreatedEvent event = read("OrderCreatedEvent.json", OrderCreatedEvent.class);

        assertThat(event.getOrderId()).isEqualTo(UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001"));
        assertThat(event.getMerchantId()).isEqualTo(UUID.fromString("11111111-1111-1111-1111-111111111111"));
        assertThat(event.getTotalAmount()).isEqualByComparingTo(new BigDecimal("25.50"));
        assertThat(event.getItems()).hasSize(1);
        assertThat(event.getItems().get(0).getSku()).isEqualTo("SKU-1");
        assertThat(event.getItems().get(0).getQuantity()).isEqualTo(2);
        assertThat(event.getOccurredAt()).isEqualTo(Instant.parse("2026-01-01T10:00:00Z"));
    }

    @Test
    void orderCreated_uretilenJsonSozlesmeyleAyniAlanlaraSahip() throws IOException {
        OrderCreatedEvent event = read("OrderCreatedEvent.json", OrderCreatedEvent.class);

        assertSameFields("OrderCreatedEvent.json", event);
        // Ic ice nesne olan "items" listesinin alanlari da sozlesmenin parcasi.
        JsonNode written = MAPPER.readTree(MAPPER.writeValueAsString(event));
        JsonNode expected = readTree("OrderCreatedEvent.json");
        assertThat(fieldNames(written.get("items").get(0))).isEqualTo(fieldNames(expected.get("items").get(0)));
    }

    // ---------- OrderCancelled ----------

    @Test
    void orderCancelled_okunurVeAlanlariSabit() throws IOException {
        OrderCancelledEvent event = read("OrderCancelledEvent.json", OrderCancelledEvent.class);

        assertThat(event.getReason()).isEqualTo("payment failed: declined");
        assertSameFields("OrderCancelledEvent.json", event);
    }

    // ---------- PaymentCompleted ----------

    @Test
    void paymentCompleted_okunurVeAlanlariSabit() throws IOException {
        PaymentCompletedEvent event = read("PaymentCompletedEvent.json", PaymentCompletedEvent.class);

        assertThat(event.getPaymentId()).isEqualTo(UUID.fromString("cccccccc-0000-0000-0000-000000000001"));
        assertThat(event.getAmount()).isEqualByComparingTo(new BigDecimal("25.50"));
        assertSameFields("PaymentCompletedEvent.json", event);
    }

    // ---------- PaymentFailed ----------

    @Test
    void paymentFailed_okunurVeAlanlariSabit() throws IOException {
        PaymentFailedEvent event = read("PaymentFailedEvent.json", PaymentFailedEvent.class);

        assertThat(event.getReason()).isEqualTo("amount exceeds limit");
        assertSameFields("PaymentFailedEvent.json", event);
    }

    // ---------- InventoryReserved ----------

    /**
     * DIKKAT, ogretici bir ayrinti: {@code InventoryReservedEvent} icindeki alanin adi
     * "occuredAt" (tek r eksik, yazim hatasi). Diger olaylarda "occurredAt". Hatayi duzeltmek
     * cok kolay gorunur, ama alan adi mesajin bir parcasi: duzeltirsek eski mesajlar okunamaz ve
     * bu test kirmizi olur. Duzeltmek istersek once tum tuketicileri ve bu sozlesmeyi birlikte
     * guncellemeliyiz. Sozlesme testi tam olarak bunu fark ettirmek icin var.
     */
    @Test
    void inventoryReserved_okunurVeAlanlariSabit() throws IOException {
        InventoryReservedEvent event = read("InventoryReservedEvent.json", InventoryReservedEvent.class);

        assertThat(event.getOccuredAt()).isEqualTo(Instant.parse("2026-01-01T10:00:02Z"));
        assertSameFields("InventoryReservedEvent.json", event);
    }

    // ---------- InventoryOutOfStock ----------

    @Test
    void inventoryOutOfStock_okunurVeAlanlariSabit() throws IOException {
        InventoryOutOfStockEvent event = read("InventoryOutOfStockEvent.json", InventoryOutOfStockEvent.class);

        assertThat(event.getSku()).isEqualTo("SKU-9");
        assertSameFields("InventoryOutOfStockEvent.json", event);
    }

    // ---------- yardimcilar ----------

    /** Olay nesnesini JSON'a cevirir ve alan adlarinin sozlesme dosyasiyla birebir ayni oldugunu kontrol eder. */
    private static void assertSameFields(String contractFile, Object event) throws IOException {
        JsonNode written = MAPPER.readTree(MAPPER.writeValueAsString(event));
        JsonNode expected = readTree(contractFile);
        assertThat(fieldNames(written))
                .as("%s: alan adlari sozlesmeyle ayni olmali (alan eklendi, silindi ya da adi degisti)", contractFile)
                .isEqualTo(fieldNames(expected));
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return new ArrayList<>(new TreeSet<>(names)); // siraya koyuyoruz, alan sirasi onemli degil
    }

    private static JsonNode readTree(String file) throws IOException {
        try (InputStream in = EventContractTest.class.getResourceAsStream("/contracts/" + file)) {
            return MAPPER.readTree(in);
        }
    }

    private static <T> T read(String file, Class<T> type) throws IOException {
        try (InputStream in = EventContractTest.class.getResourceAsStream("/contracts/" + file)) {
            return MAPPER.readValue(in, type);
        }
    }
}
