package ru.mehanikakomforta.finance;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

@Entity
@Table(name = "contract_works")
class ContractWorkEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "contract_id", nullable = false)
    private Long contractId;

    @Column(name = "client_id")
    private Long clientId;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(length = 40)
    private String unit;

    @Column(precision = 14, scale = 3)
    private BigDecimal quantity;

    @Column(precision = 14, scale = 2)
    private BigDecimal price;

    @Column(precision = 14, scale = 2)
    private BigDecimal cost;

    @Column(name = "source_name", length = 300)
    private String sourceName;

    @Column(length = 500)
    private String note;

    protected ContractWorkEntity() {
    }

    ContractWorkEntity(Long contractId, Long clientId, String title, String unit, BigDecimal quantity, BigDecimal price, BigDecimal cost, String sourceName, String note) {
        this.contractId = contractId;
        this.clientId = clientId;
        this.title = title;
        this.unit = unit;
        this.quantity = quantity;
        this.price = price;
        this.cost = cost;
        this.sourceName = sourceName;
        this.note = note;
    }

    Long getId() {
        return id;
    }

    Long getContractId() {
        return contractId;
    }

    Long getClientId() {
        return clientId;
    }

    String getTitle() {
        return title;
    }

    String getUnit() {
        return unit;
    }

    BigDecimal getQuantity() {
        return quantity;
    }

    BigDecimal getPrice() {
        return price;
    }

    BigDecimal getCost() {
        return cost;
    }

    String getSourceName() {
        return sourceName;
    }

    String getNote() {
        return note;
    }

    void client(Long clientId) {
        this.clientId = clientId;
    }
}
