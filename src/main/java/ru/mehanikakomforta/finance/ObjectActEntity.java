package ru.mehanikakomforta.finance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "object_acts")
class ObjectActEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "object_id", nullable = false)
    private Long objectId;

    @Column(precision = 14, scale = 2)
    private BigDecimal amount;

    @Column(name = "file_name", length = 300)
    private String fileName;

    protected ObjectActEntity() {
    }

    ObjectActEntity(Long objectId, BigDecimal amount, String fileName) {
        this.objectId = objectId;
        this.amount = amount;
        this.fileName = fileName;
    }

    Long getId() {
        return id;
    }

    BigDecimal getAmount() {
        return amount;
    }

    String getFileName() {
        return fileName;
    }
}
