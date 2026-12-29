package ru.mehanikakomforta.finance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

interface ObjectActRepository extends JpaRepository<ObjectActEntity, Long> {

    List<ObjectActEntity> findByObjectIdOrderById(Long objectId);

    void deleteByObjectId(Long objectId);
}
