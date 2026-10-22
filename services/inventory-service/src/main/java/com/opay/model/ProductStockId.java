package com.opay.model;

import lombok.*;

import java.io.Serializable;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@EqualsAndHashCode
public class ProductStockId implements Serializable {
    private UUID merchantId;
    private String sku;
}
