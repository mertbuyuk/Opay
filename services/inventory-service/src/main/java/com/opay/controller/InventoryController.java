package com.opay.controller;

import com.opay.CurrentMerchant;
import com.opay.service.InventoryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/inventory")
@RequiredArgsConstructor
@Tag(name = "inventory", description = "Stock inspection")
public class InventoryController {

    private final InventoryService inventoryService;
    private final CurrentMerchant currentMerchant;

    @GetMapping("/stock/{sku}")
    @Operation(summary = "get current available quantity")
    public StockResponse getStock(@PathVariable String sku
                                  ,@RequestParam(required = false) UUID merchantId){
       UUID merchant = currentMerchant.merchantForAction(merchantId);
        return StockResponse.from(inventoryService.getStock(merchant,sku));
    }

    @PostMapping("/stock")
    @Operation(
            summary = "Set a SKU's available quantity",
            description = "Upserts -- creates the SKU if it doesn't exist yet, otherwise "
                    + "overwrites its available quantity. Demo/ops convenience, not part of the "
                    + "order-processing flow itself."
    )
    public StockResponse upsertStock(@Valid @RequestBody UpsertStockRequest request) {
        UUID merchant = currentMerchant.merchantForAction(request.getMerchantId());

        return StockResponse.from(inventoryService.upsertStock(merchant,request.getSku(), request.getAvailableQuantity()));
    }
}
