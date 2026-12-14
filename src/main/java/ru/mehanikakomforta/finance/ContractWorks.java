package ru.mehanikakomforta.finance;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@Service
public class ContractWorks {

    private final ContractWorkRepository works;

    public ContractWorks(ContractWorkRepository works) {
        this.works = works;
    }

    public List<Line> of(Long contractId) {
        List<Line> lines = new ArrayList<>();
        if (contractId == null) {
            return lines;
        }
        for (ContractWorkEntity row : works.findByContractIdOrderByIdAsc(contractId)) {
            lines.add(new Line(row.getTitle(), row.getUnit(), row.getQuantity(), row.getPrice(), row.getCost()));
        }
        return lines;
    }

    @Transactional
    public void replace(Long contractId, Long clientId, List<Line> lines, String sourceName) {
        works.deleteByContractId(contractId);
        works.flush();
        if (lines == null) {
            return;
        }
        for (Line line : lines) {
            if (line.title() == null || line.title().isBlank()) {
                continue;
            }
            works.save(new ContractWorkEntity(
                    contractId,
                    clientId,
                    line.title().trim(),
                    blank(line.unit()),
                    line.quantity(),
                    line.price(),
                    line.cost(),
                    blank(sourceName)
            ));
        }
    }

    @Transactional
    public void bindClient(Long contractId, Long clientId) {
        if (contractId == null || clientId == null) {
            return;
        }
        for (ContractWorkEntity row : works.findByContractIdOrderByIdAsc(contractId)) {
            row.client(clientId);
            works.save(row);
        }
    }

    private static String blank(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    public record Line(String title, String unit, BigDecimal quantity, BigDecimal price, BigDecimal cost) {

        public Line(String title, String unit, BigDecimal quantity, BigDecimal price) {
            this(title, unit, quantity, price, null);
        }
    }
}
