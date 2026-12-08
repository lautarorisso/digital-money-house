package com.lautarorisso.account_service.repository;

import com.lautarorisso.account_service.entity.PaymentEntity;
import com.lautarorisso.account_service.entity.PaymentStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PaymentRepository extends JpaRepository<PaymentEntity, String> {

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select p from PaymentEntity p where p.id = :id")
  Optional<PaymentEntity> findByIdForUpdate(@Param("id") String id);

  List<PaymentEntity> findByMerchantCodeAndExternalReferenceAndStatus(String merchantCode, String externalReference,
      PaymentStatus status);

  List<PaymentEntity> findByPayerAccountIdOrderByCreatedAtDesc(Long payerAccountId, Pageable pageable);

  List<PaymentEntity> findByMerchantCodeAndStatusInOrderByCreatedAtDesc(String merchantCode,
      List<PaymentStatus> statuses, Pageable pageable);

  @Query("select p.id from PaymentEntity p where p.nextNotifyAt is not null and p.nextNotifyAt <= :now order by p.nextNotifyAt")
  List<String> findIdsToNotify(@Param("now") LocalDateTime now, Pageable pageable);
}
