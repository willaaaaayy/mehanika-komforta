package ru.mehanikakomforta.finance;

import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

@Service
public class ContractWorks {

    private final ContractWorkRepository works;
    private final ContractRepository contracts;

    public ContractWorks(ContractWorkRepository works, ContractRepository contracts) {
        this.works = works;
        this.contracts = contracts;
    }

    public List<Line> of(Long contractId) {
        List<Line> lines = new ArrayList<>();
        if (contractId == null) {
            return lines;
        }
        for (ContractWorkEntity row : works.findByContractIdOrderByIdAsc(contractId)) {
            lines.add(new Line(row.getTitle(), row.getUnit(), row.getQuantity(), row.getPrice(), row.getCost(), row.getNote()));
        }
        return lines;
    }

    public List<PriceLine> catalog() {
        List<PriceLine> lines = new ArrayList<>();
        for (ContractEntity contract : contracts.findByConfirmedTrueOrderByCreatedAtDesc()) {
            for (ContractWorkEntity work : works.findByContractIdOrderByIdAsc(contract.getId())) {
                lines.add(new PriceLine(
                        contract.getClientName(),
                        contract.getClientInn(),
                        contract.getNumber(),
                        work.getTitle(),
                        work.getUnit(),
                        work.getQuantity(),
                        work.getPrice(),
                        work.getSourceName()
                ));
            }
        }
        return lines;
    }

    public Quote quote(List<BuildLine> requested) {
        if (requested == null || requested.isEmpty()) {
            return Quote.bad("lines");
        }
        List<Line> lines = new ArrayList<>();
        BigDecimal amount = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (BuildLine row : requested) {
            if (row == null) {
                return Quote.bad("lines");
            }
            String title = blank(row.title());
            if (title == null || title.length() > 300) {
                return Quote.bad("title");
            }
            if (row.quantity() == null || row.quantity().signum() <= 0) {
                return Quote.bad("quantity");
            }
            BigDecimal quantity = row.quantity().stripTrailingZeros();
            if (quantity.scale() < 0) {
                quantity = quantity.setScale(0);
            }
            if (quantity.scale() > 3 || quantity.precision() > 14) {
                return Quote.bad("quantity");
            }
            String note = blank(row.note());
            if (note != null && note.length() > 500) {
                return Quote.bad("note");
            }
            String unit = blank(row.unit());
            if (unit != null && unit.length() > 40) {
                return Quote.bad("unit");
            }
            BigDecimal price;
            if (row.source() == null) {
                price = row.price();
                if (price == null) {
                    return Quote.bad("price");
                }
            } else {
                Copied source = findSource(row);
                if (source == null) {
                    return Quote.bad("lines");
                }
                title = source.title();
                unit = source.unit();
                price = row.price() != null ? row.price() : source.price();
                if (price == null) {
                    return Quote.bad("price");
                }
            }
            if (price.signum() < 0) {
                return Quote.bad("price");
            }
            price = price.setScale(2, RoundingMode.HALF_UP);
            if (price.precision() > 14) {
                return Quote.bad("price");
            }
            BigDecimal lineAmount = quantity.multiply(price).setScale(2, RoundingMode.HALF_UP);
            amount = amount.add(lineAmount);
            if (amount.precision() > 14) {
                return Quote.bad("amount");
            }
            lines.add(new Line(title, unit, quantity, price, null, note));
        }
        return Quote.ok(lines, amount);
    }

    private Copied findSource(BuildLine row) {
        Source wanted = row.source();
        String title = blank(row.title());
        if (wanted == null || title == null || blank(wanted.contract()) == null) {
            return null;
        }
        for (ContractEntity contract : contracts.findByConfirmedTrueOrderByCreatedAtDesc()) {
            if (contract.isCancelled() || !same(wanted.contract(), contract.getNumber())) {
                continue;
            }
            if (!same(wanted.client(), contract.getClientName()) || !same(wanted.inn(), contract.getClientInn())) {
                continue;
            }
            for (ContractWorkEntity work : works.findByContractIdOrderByIdAsc(contract.getId())) {
                if (!title.equals(work.getTitle()) || !same(wanted.file(), work.getSourceName())) {
                    continue;
                }
                if (blank(row.unit()) != null && !same(row.unit(), work.getUnit())) {
                    continue;
                }
                BigDecimal listed = work.getPrice();
                boolean differentPrice = wanted.price() == null
                        ? listed != null
                        : listed == null || wanted.price().compareTo(listed) != 0;
                if (differentPrice) {
                    continue;
                }
                return new Copied(work.getTitle(), work.getUnit(), work.getPrice());
            }
        }
        return null;
    }

    private static boolean same(String left, String right) {
        String one = blank(left);
        String two = blank(right);
        return one == null ? two == null : one.equals(two);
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
                    blank(sourceName),
                    blank(line.note())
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

    public byte[] workbook() throws IOException {
        try (XSSFWorkbook book = new XSSFWorkbook(); ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            XSSFSheet sheet = book.createSheet("Цены");
            XSSFRow header = sheet.createRow(0);
            String[] titles = {"Клиент", "ИНН", "Договор", "Работа", "Единица", "Количество", "Цена", "Файл"};
            for (int index = 0; index < titles.length; index++) {
                header.createCell(index).setCellValue(titles[index]);
            }
            int rowIndex = 1;
            for (ContractEntity contract : contracts.findByConfirmedTrueOrderByCreatedAtDesc()) {
                for (ContractWorkEntity work : works.findByContractIdOrderByIdAsc(contract.getId())) {
                    XSSFRow row = sheet.createRow(rowIndex++);
                    row.createCell(0).setCellValue(contract.getClientName() == null ? "" : contract.getClientName());
                    row.createCell(1).setCellValue(contract.getClientInn() == null ? "" : contract.getClientInn());
                    row.createCell(2).setCellValue(contract.getNumber() == null ? "" : contract.getNumber());
                    row.createCell(3).setCellValue(work.getTitle());
                    row.createCell(4).setCellValue(work.getUnit() == null ? "" : work.getUnit());
                    if (work.getQuantity() != null) {
                        row.createCell(5).setCellValue(work.getQuantity().doubleValue());
                    }
                    if (work.getPrice() != null) {
                        row.createCell(6).setCellValue(work.getPrice().doubleValue());
                    }
                    row.createCell(7).setCellValue(work.getSourceName() == null ? "" : work.getSourceName());
                }
            }
            book.write(bytes);
            return bytes.toByteArray();
        }
    }

    private static String blank(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    public record Line(String title, String unit, BigDecimal quantity, BigDecimal price, BigDecimal cost, String note) {

        public Line(String title, String unit, BigDecimal quantity, BigDecimal price, BigDecimal cost) {
            this(title, unit, quantity, price, cost, null);
        }

        public Line(String title, String unit, BigDecimal quantity, BigDecimal price) {
            this(title, unit, quantity, price, null, null);
        }
    }

    public record PriceLine(
            String client,
            String inn,
            String contract,
            String title,
            String unit,
            BigDecimal quantity,
            BigDecimal price,
            String file
    ) {
    }

    public record BuildLine(String title, String unit, BigDecimal quantity, BigDecimal price, String note, Source source) {
    }

    public record Source(String contract, String file, BigDecimal price, String client, String inn) {
    }

    private record Copied(String title, String unit, BigDecimal price) {
    }

    public record Quote(String error, List<Line> lines, BigDecimal amount) {

        static Quote bad(String error) {
            return new Quote(error, List.of(), null);
        }

        static Quote ok(List<Line> lines, BigDecimal amount) {
            return new Quote(null, lines, amount);
        }
    }
}
