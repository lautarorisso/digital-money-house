package com.lautarorisso.account_service.entity;

/** Life of a merchant payment. Only PENDING moves; every other status is final except APPROVED -> REFUNDED. */
public enum PaymentStatus {
  PENDING, APPROVED, REJECTED, EXPIRED, REFUNDED
}
