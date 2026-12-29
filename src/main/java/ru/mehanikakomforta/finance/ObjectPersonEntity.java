package ru.mehanikakomforta.finance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "object_people")
class ObjectPersonEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "object_id", nullable = false)
    private Long objectId;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 120)
    private String work;

    @Column(precision = 14, scale = 2)
    private BigDecimal advance;

    @Column(name = "final_pay", precision = 14, scale = 2)
    private BigDecimal finalPay;

    @Column(nullable = false)
    private boolean closed;

    protected ObjectPersonEntity() {
    }

    ObjectPersonEntity(Long objectId, String name, String work, BigDecimal advance, BigDecimal finalPay, boolean closed) {
        this.objectId = objectId;
        this.name = name;
        this.work = work;
        this.advance = advance;
        this.finalPay = finalPay;
        this.closed = closed;
    }

    Long getId() {
        return id;
    }

    String getName() {
        return name;
    }

    String getWork() {
        return work;
    }

    BigDecimal getAdvance() {
        return advance;
    }

    BigDecimal getFinalPay() {
        return finalPay;
    }

    boolean isClosed() {
        return closed;
    }
}
