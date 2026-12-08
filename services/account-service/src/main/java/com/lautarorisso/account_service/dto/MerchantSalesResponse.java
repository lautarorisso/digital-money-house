package com.lautarorisso.account_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.util.List;

@Schema(description = "Cuenta del comercio y sus últimas ventas")
public record MerchantSalesResponse(
    @Schema(example = "Mostrador") String merchantName,
    @Schema(example = "mostrador.tienda.online") String alias,
    @Schema(example = "0000003100000000000001") String cvu,
    @Schema(example = "183996.00") BigDecimal balance,
    List<PaymentResponse> payments) {
}
