package com.lautarorisso.account_service.mapper;

import com.lautarorisso.account_service.dto.CardResponse;
import com.lautarorisso.account_service.entity.CardEntity;
import org.springframework.stereotype.Component;

@Component
public class CardMapper {

  public CardResponse toResponse(CardEntity card) {
    String number = card.getCardNumber();
    return new CardResponse(card.getId(), card.getType(), number.substring(Math.max(0, number.length() - 4)));
  }
}
