package ru.mehanikakomforta.finance;

import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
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

    public record Line(String title, String unit, BigDecimal quantity, BigDecimal price, BigDecimal cost) {

        public Line(String title, String unit, BigDecimal quantity, BigDecimal price) {
            this(title, unit, quantity, price, null);
        }
    }
}
