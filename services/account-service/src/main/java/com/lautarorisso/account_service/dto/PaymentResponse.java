package com.lautarorisso.account_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Schema(description = "Un pago, como lo ven el comercio y quien lo paga")
public record PaymentResponse(
    @Schema(example = "3f1c2b9e-6a0d-4c1e-9a43-0b7f5e2d8c11") String id,
    @Schema(example = "PENDING", allowableValues = {"PENDING", "APPROVED", "REJECTED", "EXPIRED", "REFUNDED"})
    String status,
    @Schema(example = "mostrador") String merchantCode,
    @Schema(example = "Mostrador") String merchantName,
    @Schema(example = "12") String externalReference,
    @Schema(example = "Pedido #12") String description,
    @Schema(example = "91998.00") BigDecimal amount,
    List<Item> items,
    @Schema(description = "Página de Digital Money House donde se confirma el pago") String checkoutUrl,
    String returnUrl,
    String orderUrl,
    Instant createdAt,
    Instant expiresAt,
    Instant paidAt,
    Instant refundedAt) {

  public record Item(String title, int quantity, BigDecimal unitPrice) {
  }
}
