package com.lautarorisso.account_service.mapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.lautarorisso.account_service.entity.CardEntity;
import com.lautarorisso.account_service.entity.CardType;
import org.junit.jupiter.api.Test;

class CardMapperTest {

  private final CardMapper mapper = new CardMapper();

  @Test
  void showsOnlyTheLastFourDigitsWithTheIssuer() {
    var response = mapper.toResponse(new CardEntity("4507990000000004", CardType.DEBIT));

    assertEquals("0004", response.lastDigits());
    assertEquals("Visa", response.brand());
    assertEquals("Banco Galicia", response.bank());
  }

  @Test
  void aCardWithoutNumberMapsWithoutFailing() {
    var response = mapper.toResponse(new CardEntity(null, CardType.CREDIT));

    assertEquals("", response.lastDigits());
    assertNull(response.brand());
    assertNull(response.bank());
  }
}
