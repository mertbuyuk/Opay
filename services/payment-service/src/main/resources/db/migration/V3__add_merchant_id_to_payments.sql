ALTER TABLE payments ADD COLUMN merchant_id UUID;

CREATE INDEX idx_payments_merchant_id ON payments (merchant_id);
