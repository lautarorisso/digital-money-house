package com.lautarorisso.account_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Schema(description = "Cobro que un comercio le pide a una billetera")
public record CreatePaymentRequest(
    @Schema(description = "Identificador del pedido en el comercio", example = "12")
    @NotBlank @Size(max = 64) String externalReference,
    @Schema(example = "Pedido #12") @NotBlank @Size(max = 120) String description,
    @NotEmpty @Size(max = 50) List<@Valid Item> items,
    @Schema(description = "Hasta cuándo se puede pagar, en UTC. Por defecto, 30 minutos")
    Instant expiresAt,
    @Schema(description = "Adónde vuelve el comprador al terminar", example = "https://mostrador.example/#pedido/12")
    @Size(max = 500) String returnUrl,
    @Schema(description = "Dónde ver el pedido en el comercio", example = "https://mostrador.example/#pedido/12")
    @Size(max = 500) String orderUrl) {

  public record Item(
      @Schema(example = "Parlante Bluetooth") @NotBlank @Size(max = 255) String title,
      @Schema(example = "2") @NotNull @Min(1) Integer quantity,
      @Schema(example = "45999.00") @NotNull @DecimalMin("0.01") @Digits(integer = 10, fraction = 2)
      BigDecimal unitPrice) {
  }
}
