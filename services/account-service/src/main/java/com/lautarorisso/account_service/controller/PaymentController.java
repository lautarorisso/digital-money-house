package com.lautarorisso.account_service.controller;

import com.lautarorisso.account_service.dto.ConfirmPaymentRequest;
import com.lautarorisso.account_service.dto.CreatePaymentRequest;
import com.lautarorisso.account_service.dto.MerchantSalesResponse;
import com.lautarorisso.account_service.dto.PaymentResponse;
import com.lautarorisso.account_service.service.PaymentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Pagos a comercios", description = "Cobros de comercios (como Mostrador) que se pagan con la billetera")
@SecurityRequirement(name = "bearerAuth")
@ApiResponse(responseCode = "400", description = "Solicitud inválida")
@ApiResponse(responseCode = "401", description = "JWT ausente o inválido")
@ApiResponse(responseCode = "403", description = "Sin permisos")
@ApiResponse(responseCode = "404", description = "Pago no encontrado")
@RequiredArgsConstructor
@RestController
public class PaymentController {

  private final PaymentService paymentService;

  @Operation(summary = "Crear un cobro (comercio)",
      description = "Solo con un token de comercio (client credentials). Devuelve el link donde el comprador lo confirma")
  @ApiResponse(responseCode = "201", description = "Cobro creado, o el mismo cobro pendiente si se pide otra vez")
  @PostMapping("/payments")
  @ResponseStatus(HttpStatus.CREATED)
  public PaymentResponse create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreatePaymentRequest request) {
    return paymentService.create(clientId(jwt), request);
  }

  @Operation(summary = "Consultar un cobro (comercio)", description = "Lo que el comercio lee cuando recibe el webhook")
  @GetMapping("/payments/{id}")
  public PaymentResponse getForMerchant(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") String id) {
    return paymentService.getForMerchant(clientId(jwt), id);
  }

  @Operation(summary = "Reembolsar un cobro (comercio)", description = "Devuelve el total a la billetera que pagó")
  @ApiResponse(responseCode = "200", description = "Reembolsado (o ya lo estaba)")
  @ApiResponse(responseCode = "409", description = "El cobro no está aprobado o el comercio no tiene saldo")
  @PostMapping("/payments/{id}/refund")
  public PaymentResponse refund(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") String id) {
    return paymentService.refund(clientId(jwt), id);
  }

  @Operation(summary = "Ventas del comercio", description = "Saldo de la cuenta del comercio y sus últimas ventas")
  @GetMapping("/merchant/sales")
  public MerchantSalesResponse sales(@AuthenticationPrincipal Jwt jwt) {
    return paymentService.sales(clientId(jwt));
  }

  @Operation(summary = "Ver un cobro para pagarlo", description = "Lo que muestra la pantalla de confirmación")
  @GetMapping("/payments/{id}/checkout")
  public PaymentResponse checkout(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") String id) {
    return paymentService.getForCheckout(jwt.getSubject(), id);
  }

  @Operation(summary = "Pagar un cobro con la billetera")
  @ApiResponse(responseCode = "200", description = "Pagado")
  @ApiResponse(responseCode = "409", description = "El cobro ya no está pendiente o venció")
  @ApiResponse(responseCode = "410", description = "Saldo insuficiente")
  @PostMapping("/payments/{id}/confirm")
  public PaymentResponse confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") String id,
      @Valid @RequestBody ConfirmPaymentRequest request) {
    return paymentService.confirm(jwt.getSubject(), id, request.accountId());
  }

  @Operation(summary = "Rechazar un cobro", description = "El comercio recibe el aviso y libera el pedido")
  @ApiResponse(responseCode = "409", description = "El cobro ya no está pendiente")
  @PostMapping("/payments/{id}/reject")
  public PaymentResponse reject(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") String id) {
    return paymentService.reject(jwt.getSubject(), id);
  }

  @Operation(summary = "Compras hechas con una cuenta", description = "Pagos a comercios, del más nuevo al más viejo")
  @GetMapping("/accounts/{id}/purchases")
  public List<PaymentResponse> purchases(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") Long id) {
    return paymentService.purchases(jwt.getSubject(), id);
  }

  @Operation(summary = "Ventas cobradas en una cuenta de comercio",
      description = "Para el dueño de la cuenta de un comercio (en la demo, el admin de Mostrador). Vacío para otras cuentas")
  @GetMapping("/accounts/{id}/sales")
  public List<PaymentResponse> sales(@AuthenticationPrincipal Jwt jwt, @PathVariable("id") Long id) {
    return paymentService.salesOfAccount(jwt.getSubject(), id);
  }

  private static String clientId(Jwt jwt) {
    return jwt.getClaimAsString("azp");
  }
}
