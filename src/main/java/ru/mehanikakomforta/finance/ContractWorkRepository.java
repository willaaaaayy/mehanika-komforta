package ru.mehanikakomforta.finance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

interface ContractWorkRepository extends JpaRepository<ContractWorkEntity, Long> {

    List<ContractWorkEntity> findByContractIdOrderByIdAsc(Long contractId);

    void deleteByContractId(Long contractId);
}
