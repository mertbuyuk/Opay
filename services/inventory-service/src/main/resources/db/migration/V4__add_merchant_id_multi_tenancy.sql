ALTER TABLE product_stock ADD COLUMN merchant_id UUID;
ALTER TABLE stock_reservations ADD COLUMN merchant_id UUID;

UPDATE product_stock      SET merchant_id = '11111111-1111-1111-1111-111111111111' WHERE merchant_id IS NULL;
UPDATE stock_reservations SET merchant_id = '11111111-1111-1111-1111-111111111111' WHERE merchant_id IS NULL;

ALTER TABLE product_stock      ALTER COLUMN merchant_id SET NOT NULL;
ALTER TABLE stock_reservations ALTER COLUMN merchant_id SET NOT NULL;

-- V1 created the primary key without a name, Postgres named it product_stock_pkey.
ALTER TABLE product_stock DROP CONSTRAINT product_stock_pkey;
ALTER TABLE product_stock ADD CONSTRAINT pk_product_stock PRIMARY KEY (merchant_id, sku);

CREATE INDEX idx_stock_reservations_merchant_id ON stock_reservations (merchant_id);

-- Demo stock for the second dev merchant (merchant2), so tenant isolation can be tried by hand.
INSERT INTO product_stock (merchant_id, sku, available_quantity) VALUES
                                                                     ('22222222-2222-2222-2222-222222222222', 'SKU-1', 100),
                                                                     ('22222222-2222-2222-2222-222222222222', 'SKU-2', 50),
                                                                     ('22222222-2222-2222-2222-222222222222', 'SKU-9', 5),
                                                                     ('22222222-2222-2222-2222-222222222222', 'SKU-123', 25);
