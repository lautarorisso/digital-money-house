package com.lautarorisso.account_service.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.math.BigDecimal;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Embeddable
@Getter
@NoArgsConstructor
public class PaymentItem {

  @Column(name = "title", nullable = false, length = 255)
  private String title;

  @Column(name = "quantity", nullable = false)
  private int quantity;

  @Column(name = "unit_price", nullable = false, precision = 12, scale = 2)
  private BigDecimal unitPrice;

  public PaymentItem(String title, int quantity, BigDecimal unitPrice) {
    this.title = title;
    this.quantity = quantity;
    this.unitPrice = unitPrice;
  }

  public BigDecimal subtotal() {
    return unitPrice.multiply(BigDecimal.valueOf(quantity));
  }
}
