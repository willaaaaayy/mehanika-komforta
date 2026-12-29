package ru.mehanikakomforta.finance;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

interface ContractRepository extends JpaRepository<ContractEntity, Long> {

    Optional<ContractEntity> findByNumber(String number);

    Optional<ContractEntity> findFirstByOriginalName(String originalName);

    @Query("select c from ContractEntity c where c.confirmed = true and c.cancelled = false order by c.createdAt desc")
    List<ContractEntity> findByConfirmedTrueOrderByCreatedAtDesc();

    @Query("select c from ContractEntity c where c.clientId = :clientId and c.confirmed = true and c.cancelled = false order by c.createdAt desc")
    List<ContractEntity> findByClientIdAndConfirmedTrueOrderByCreatedAtDesc(@Param("clientId") Long clientId);

    @Query("select c from ContractEntity c where c.objectId = :objectId and c.confirmed = true and c.cancelled = false order by c.createdAt desc")
    List<ContractEntity> findByObjectIdAndConfirmedTrueOrderByCreatedAtDesc(@Param("objectId") Long objectId);

    @Query("select count(c) from ContractEntity c where c.clientId = :clientId and c.confirmed = true and c.cancelled = false")
    long countByClientIdAndConfirmedTrue(@Param("clientId") Long clientId);

    @Query("select c from ContractEntity c where c.clientId = :clientId")
    List<ContractEntity> findByClientId(@Param("clientId") Long clientId);
}
