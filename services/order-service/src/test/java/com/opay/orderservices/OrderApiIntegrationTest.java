package com.opay.orderservices;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Faz 7 -- ENTEGRASYON TESTI: Order API'sini bastan sona (HTTP -> guvenlik -> servis -> Postgres) dener.
 *
 * <p><b>Neden gerekli?</b> Faz 6'da merchant ayriminin birim testlerini yazdik (OrderServiceTenancyTest).
 * Onlar tek tek parcalari dener. Ama gercek hayatta hata genelde parcalarin BIRLESTIGI yerde cikar:
 * "guvenlik ayari yanlis", "token'daki merchant_id okunmuyor", "sorgu filtreyi unutuyor" gibi. Bu test
 * gercek bir HTTP istegi gibi davranir, gercek Postgres'e yazar ve su soruyu sorar: "merchant A,
 * merchant B'nin siparisini gorebiliyor mu?"</p>
 *
 * <p><b>Nasil calisiyor?</b></p>
 * <ul>
 *   <li>Postgres: Testcontainers ile Docker'da gercek bir veritabani (Docker yoksa test atlanir).</li>
 *   <li>Giris (login): Keycloak'i ayaga kaldirmak yerine {@code jwt()} ile istege hazir bir token
 *       "yapistiriyoruz". Guvenlik filtresi, rol ve merchant_id okuma kodu yine GERCEK kod, sadece
 *       imzayi Keycloak'tan dogrulama adimi atlaniyor. (Imza dogrulamayi Spring Security zaten
 *       kendi testlerinde dener, bizim isimiz degil.)</li>
 *   <li>Kafka: kapali. Siparis olusunca OrderCreated olayi outbox TABLOSUNA yazilir, Kafka'ya
 *       gonderen yayinci (relay) bu testte calismaz.</li>
 * </ul>
 *
 * <p>Ayrica bir de PERFORMANS testi var: liste cagrisi kac SQL sorgusu atiyor? (N+1 problemi)</p>
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        // Outbox yayincisi (relay) 1 saat bekler, yani test boyunca calismaz.
        "opay.outbox.poll-interval-ms=3600000",
        // JwtDecoder (token dogrulayici) olussun diye sahte bir issuer. Adres tembel (lazy) kullanilir,
        // test sirasinda Keycloak'a baglanilmaz.
        "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://localhost:1/realms/test",
        "opay.outbox.cleanup-interval-ms=3600000",
        // Hibernate'in kac SQL attigini saymasi icin (N+1 testinde kullaniyoruz).
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
@Testcontainers(disabledWithoutDocker = true)
class OrderApiIntegrationTest {

    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void baglantilar(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    private static final String SIPARIS_GOVDESI = """
            { "items": [
                { "sku": "SKU-1", "quantity": 2, "unitPrice": 10.50 },
                { "sku": "SKU-2", "quantity": 1, "unitPrice": 4.00 }
            ] }""";

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        // Gercek guvenlik filtre zinciriyle birlikte MockMvc kuruyoruz.
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity())
                .build();
    }

    // ---------- kimlik (token) yardimcilari ----------

    /** "merchantId" numarali bir MERCHANT'in token'i. */
    private static org.springframework.test.web.servlet.request.RequestPostProcessor merchant(UUID merchantId) {
        return SecurityMockMvcRequestPostProcessors.jwt()
                .jwt(jwt -> jwt.claim("merchant_id", merchantId.toString()))
                .authorities(new SimpleGrantedAuthority("ROLE_MERCHANT"));
    }

    /** Platform admin'i: merchant_id'si yok, her merchant'a erisebilir. */
    private static org.springframework.test.web.servlet.request.RequestPostProcessor admin() {
        return SecurityMockMvcRequestPostProcessors.jwt()
                .authorities(new SimpleGrantedAuthority("ROLE_ADMIN"));
    }

    private String siparisOlustur(UUID merchantId) throws Exception {
        String json = mockMvc.perform(post("/orders")
                        .with(merchant(merchantId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(SIPARIS_GOVDESI))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    // ---------- testler ----------

    @Test
    void merchant_siparis_olusturur_merchantId_govdeden_degil_token_dan_gelir() throws Exception {
        UUID a = UUID.randomUUID();

        // Govdede merchantId YOK. Siparis yine de token'daki merchant'a yazilmali.
        mockMvc.perform(post("/orders")
                        .with(merchant(a))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(SIPARIS_GOVDESI))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.merchantId").value(a.toString()))
                .andExpect(jsonPath("$.totalAmount").value(25.0));   // 2*10.50 + 1*4.00
    }

    @Test
    void merchant_baska_merchant_adina_siparis_veremez_403() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        String govde = "{ \"merchantId\": \"" + b + "\", \"items\": [ "
                + "{ \"sku\": \"SKU-1\", \"quantity\": 1, \"unitPrice\": 1.00 } ] }";

        mockMvc.perform(post("/orders")
                        .with(merchant(a))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(govde))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void baskasinin_siparisi_yokmus_gibi_404_doner_kendisininki_200() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        String siparisId = siparisOlustur(a);

        mockMvc.perform(get("/orders/" + siparisId).with(merchant(a)))
                .andExpect(status().isOk());

        // B, A'nin siparisini ID'sini bilse bile goremez. 403 degil 404: "bu ID var" bilgisini sizdirmiyoruz.
        mockMvc.perform(get("/orders/" + siparisId).with(merchant(b)))
                .andExpect(status().isNotFound());

        // Admin her seyi gorebilir.
        mockMvc.perform(get("/orders/" + siparisId).with(admin()))
                .andExpect(status().isOk());
    }

    @Test
    void liste_merchant_icin_sadece_kendi_siparisleri_admin_icin_hepsi() throws Exception {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        siparisOlustur(a);
        siparisOlustur(a);
        siparisOlustur(b);

        mockMvc.perform(get("/orders").with(merchant(a)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].merchantId").value(a.toString()));

        // A, "bana B'nin siparislerini ver" demek icin merchantId=B yazarsa reddedilir.
        mockMvc.perform(get("/orders").param("merchantId", b.toString()).with(merchant(a)))
                .andExpect(status().isForbidden());

        // Admin, merchantId ile tek merchant'a bakabilir.
        mockMvc.perform(get("/orders").param("merchantId", b.toString()).with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
    }

    @Test
    void tokensiz_istek_401_problem_json_doner() throws Exception {
        mockMvc.perform(get("/orders"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith("application/problem+json"));
    }

    @Test
    void gecersiz_siparis_400_doner() throws Exception {
        // Faz 7'de createOrder'a @Valid eklemistik: eksiltme/negatif miktar artik reddediliyor.
        mockMvc.perform(post("/orders")
                        .with(merchant(UUID.randomUUID()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ \"items\": [ { \"sku\": \"SKU-1\", \"quantity\": -5, \"unitPrice\": 1.00 } ] }"))
                .andExpect(status().isBadRequest());
    }

    /**
     * N+1 PERFORMANS TESTI.
     *
     * <p><b>N+1 nedir?</b> 20 siparis listelerken once siparisleri tek sorguyla alirsin (1 sorgu).
     * Sonra her siparisin kalemlerini (order_items) ayri ayri sorgularsan 20 sorgu daha atilir:
     * toplam 1 + 20 = 21. Liste buyudukce sorgu sayisi de buyur, sistem yavaslar. Veritabani
     * yuk altinda en cok bu yuzden zorlanir.</p>
     *
     * <p><b>Cozum:</b> application.yml'deki {@code default_batch_fetch_size: 50}. Hibernate tum
     * siparislerin kalemlerini TEK sorguyla toplu getirir: toplam sabit ~2-3 sorgu.</p>
     *
     * <p><b>Test ne yapiyor?</b> 5 siparis olusturur, listeler ve atilan SQL sayisina bakar. Birisi
     * ayari silerse sayi 7+'ya cikar ve test kirmizi olur.</p>
     */
    @Test
    void siparis_listesi_N_arti_1_sorgu_problemi_yaratmaz() throws Exception {
        UUID merchant = UUID.randomUUID();
        for (int i = 0; i < 5; i++) {
            siparisOlustur(merchant);
        }

        Statistics istatistik = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        istatistik.clear();

        mockMvc.perform(get("/orders").with(merchant(merchant)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(5));

        long sorguSayisi = istatistik.getPrepareStatementCount();
        // Beklenen: siparisler (1) + kalemler toplu (1) + en fazla 1 sayim sorgusu. Ust sinir 4.
        assertThat(sorguSayisi)
                .as("5 siparisli listede en fazla 4 SQL beklenir, N+1 olsaydi 6+ olurdu")
                .isLessThanOrEqualTo(4);
    }
}
