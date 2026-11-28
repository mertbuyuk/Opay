-- =====================================================================================
-- Faz 7 -- INDEX ONCE/SONRA DENEYI
-- =====================================================================================
-- Bu dosyayi order_db veritabaninda calistir (IntelliJ'de Database konsolu ya da psql).
-- GERCEK "orders" tablosuna DOKUNMAZ: kendi deneme tablosunu (orders_perf) kurar,
-- sonunda siler. Aciklamasi: docs/performance/db-index-analysis.md
--
-- Her sorgunun basindaki EXPLAIN (ANALYZE, BUFFERS) Postgres'e "bu sorguyu nasil
-- calistiracaksin ve gercekte ne kadar surdu" diye sorar. Ciktida su kelimelere bak:
--   Seq Scan   = tum tabloyu satir satir okudu (buyuk tabloda YAVAS)
--   Index Scan / Index Only Scan = index'i kullandi (HIZLI)
--   Execution Time = gercek sure (milisaniye)
-- =====================================================================================

-- 0) Temizlik (tekrar calistirirsan eski deneyi sil)
DROP TABLE IF EXISTS orders_perf;

-- 1) Gercek tabloyla ayni kolonlar, ama HICBIR index yok.
CREATE TABLE orders_perf (LIKE orders INCLUDING DEFAULTS);

-- 2) 300 bin sahte siparis: 200 farkli merchant, rastgele durum, son 1 yila yayilmis tarihler.
INSERT INTO orders_perf (id, merchant_id, status, total_amount, created_at, updated_at)
SELECT gen_random_uuid(),
       md5((g % 200)::text)::uuid,                                              -- 200 merchant
    (ARRAY['PAYMENT_PENDING','PAID','CANCELLED'])[1 + floor(random() * 3)::int],
       round((random() * 500)::numeric, 2),
       now() - random() * interval '365 days',
       now()
FROM generate_series(1, 300000) AS g;

ANALYZE orders_perf;   -- Postgres'e tablo hakkinda istatistik toplattir (dogru plan icin sart)

-- =====================================================================================
-- 3) INDEX YOK: ayni 3 sorgu
-- =====================================================================================

-- Sorgu A: bir merchant'in en yeni 20 siparisi  (GET /orders, merchant kullanici)
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM orders_perf
WHERE merchant_id = (SELECT merchant_id FROM orders_perf LIMIT 1)
ORDER BY created_at DESC LIMIT 20;

-- Sorgu B: tum merchant'larin en yeni 20 siparisi  (GET /orders, admin, filtre yok)
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM orders_perf ORDER BY created_at DESC LIMIT 20;

-- Sorgu C: bir merchant'in "PAID" siparisleri
EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM orders_perf
WHERE merchant_id = (SELECT merchant_id FROM orders_perf LIMIT 1) AND status = 'PAID';

-- =====================================================================================
-- 4) Projedeki index'leri ekle (V1, V2 ve Faz 7'deki V4 migration'larinin aynisi)
-- =====================================================================================
CREATE INDEX idx_perf_merchant_status      ON orders_perf (merchant_id, status);            -- V1
CREATE INDEX idx_perf_merchant_created_at  ON orders_perf (merchant_id, created_at DESC);   -- V2
CREATE INDEX idx_perf_created_at           ON orders_perf (created_at DESC);                -- V4 (Faz 7)
ANALYZE orders_perf;

-- =====================================================================================
-- 5) INDEX VAR: ayni 3 sorgu. Seq Scan yerine Index Scan gormeli, sure belirgin kisalmali.
-- =====================================================================================

EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM orders_perf
WHERE merchant_id = (SELECT merchant_id FROM orders_perf LIMIT 1)
ORDER BY created_at DESC LIMIT 20;

EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM orders_perf ORDER BY created_at DESC LIMIT 20;

EXPLAIN (ANALYZE, BUFFERS)
SELECT * FROM orders_perf
WHERE merchant_id = (SELECT merchant_id FROM orders_perf LIMIT 1) AND status = 'PAID';

-- =====================================================================================
-- 6) Temizlik
-- =====================================================================================
DROP TABLE orders_perf;
