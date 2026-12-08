package com.lautarorisso.account_service.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;

public record ConfirmPaymentRequest(
    @Schema(description = "Cuenta propia desde la que se paga", example = "4") @NotNull Long accountId) {
}
