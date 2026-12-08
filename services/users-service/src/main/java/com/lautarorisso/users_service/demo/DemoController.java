package com.lautarorisso.users_service.demo;

import com.lautarorisso.users_service.dto.LoginResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Demo", description = "Accesos de la demo pública (DEMO_MODE=true)")
@RestController
@RequiredArgsConstructor
@ConditionalOnProperty(name = "demo.enabled", havingValue = "true")
public class DemoController {

  private final DemoStoreLogin storeLogin;

  @Operation(summary = "Entrar como la tienda (demo)",
      description = "Inicia sesión como la Tienda, el comercio cuyas ventas entran a esta billetera. Sin credenciales")
  @ApiResponse(responseCode = "200", description = "Sesión iniciada")
  @PostMapping("/auth/demo-admin")
  public LoginResponse demoAdmin() {
    return storeLogin.login();
  }
}
