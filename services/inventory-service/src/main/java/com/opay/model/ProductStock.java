package com.opay.model;

import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "product_stock")
@IdClass(ProductStockId.class)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class ProductStock {

    @Id
    @Column(name = "merchant_id")
    private UUID merchantId;
    //sku dedigi ürünün kodu gibi misal red-tshirt-short
    //kücük ölcekte long id siz bu id ile okey
    @Id
    private String sku;

    @Column(name = "available_quantity", nullable = false)
    private int availableQuantity;

    @Column(name = "reserved_quantity",nullable = false)
    private int reservedQuantity;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public ProductStock(UUID merchantId, String sku, int availableQuantity) {
        this.merchantId = merchantId;
        this.sku = sku;
        this.availableQuantity = availableQuantity;
        this.reservedQuantity = 0;
    }
}
