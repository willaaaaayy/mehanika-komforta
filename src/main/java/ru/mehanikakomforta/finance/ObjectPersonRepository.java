package ru.mehanikakomforta.finance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

interface ObjectPersonRepository extends JpaRepository<ObjectPersonEntity, Long> {

    List<ObjectPersonEntity> findByObjectIdOrderById(Long objectId);

    void deleteByObjectId(Long objectId);
}
