package ru.mehanikakomforta.finance;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class ContractPapers {

    private ContractPapers() {
    }

    static void write(Path directory, long id, Paper paper) throws IOException {
        Files.createDirectories(directory);
        List<String> lines = text(paper);
        byte[] pdf = pdf(lines);
        byte[] docx = docx(lines);
        Path pdfPath = directory.resolve(id + ".pdf");
        Path docxPath = directory.resolve(id + ".docx");
        Files.write(pdfPath, pdf);
        try {
            Files.write(docxPath, docx);
        } catch (IOException exception) {
            Files.deleteIfExists(pdfPath);
            throw exception;
        }
    }

    static List<String> text(Paper paper) {
        List<String> lines = new ArrayList<>();
        lines.add("ДОГОВОР № " + paper.number());
        if (paper.date() != null) {
            lines.add("Дата " + paper.date());
        }
        if (paper.subject() != null) {
            lines.add(paper.subject());
        }
        lines.add("Заказчик: " + paper.clientName());
        if (paper.inn() != null) {
            lines.add("ИНН " + paper.inn());
        }
        if (paper.kpp() != null) {
            lines.add("КПП " + paper.kpp());
        }
        if (paper.ogrn() != null) {
            lines.add("ОГРН " + paper.ogrn());
        }
        if (paper.clientAddress() != null) {
            lines.add("Адрес заказчика: " + paper.clientAddress());
        }
        if (paper.signatory() != null) {
            lines.add("Подписант: " + paper.signatory());
        }
        if (paper.objectAddress() != null) {
            lines.add("Объект: " + paper.objectAddress());
        }
        if (paper.vat() != null) {
            lines.add(paper.vat().signum() == 0 ? "НДС не облагается" : "НДС " + money(paper.vat()));
        }
        lines.add("Работы");
        for (ContractWorks.Line line : paper.lines()) {
            lines.add(work(line));
        }
        lines.add("Итого " + money(paper.amount()));
        if (!paper.schedule().isEmpty()) {
            lines.add("График");
            for (Step step : paper.schedule()) {
                StringBuilder row = new StringBuilder(step.title()).append(' ').append(money(step.amount()));
                if (step.due() != null) {
                    row.append(' ').append(step.due());
                } else if ("act".equals(step.basis())) {
                    row.append(step.days() == null ? " по акту" : " по акту, " + step.days() + " банк. дн.");
                }
                lines.add(row.toString());
            }
        }
        return lines;
    }

    private static String work(ContractWorks.Line line) {
        BigDecimal sum = line.quantity().multiply(line.price()).setScale(2, RoundingMode.HALF_UP);
        StringBuilder row = new StringBuilder(line.title())
                .append(" | ")
                .append(line.unit() == null ? "" : line.unit())
                .append(" | ")
                .append(quantity(line.quantity()))
                .append(" | ")
                .append(money(line.price()))
                .append(" | ")
                .append(money(sum));
        if (line.note() != null) {
            row.append(" | ").append(line.note());
        }
        return row.toString();
    }

    private static String money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static String quantity(BigDecimal value) {
        BigDecimal plain = value.stripTrailingZeros();
        if (plain.scale() < 0) {
            plain = plain.setScale(0);
        }
        return plain.toPlainString();
    }

    private static byte[] pdf(List<String> lines) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDType0Font font = PDType0Font.load(document, new ByteArrayInputStream(font()), true);
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            PDPageContentStream stream = new PDPageContentStream(document, page);
            stream.beginText();
            stream.setFont(font, 11);
            stream.setLeading(16);
            stream.newLineAtOffset(48, 780);
            int onPage = 0;
            for (String line : lines) {
                if (onPage >= 44) {
                    stream.endText();
                    stream.close();
                    page = new PDPage(PDRectangle.A4);
                    document.addPage(page);
                    stream = new PDPageContentStream(document, page);
                    stream.beginText();
                    stream.setFont(font, 11);
                    stream.setLeading(16);
                    stream.newLineAtOffset(48, 780);
                    onPage = 0;
                }
                stream.showText(line.isEmpty() ? " " : line);
                stream.newLine();
                onPage++;
            }
            stream.endText();
            stream.close();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] docx(List<String> lines) throws IOException {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String line : lines) {
                var run = document.createParagraph().createRun();
                run.setFontFamily("DejaVu Sans");
                run.setFontSize(11);
                run.setText(line);
            }
            document.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] font() throws IOException {
        try (InputStream resource = ContractPapers.class.getResourceAsStream("/fonts/DejaVuSans.ttf")) {
            if (resource != null) {
                return resource.readAllBytes();
            }
        }
        Path system = Path.of("/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf");
        if (Files.isRegularFile(system)) {
            return Files.readAllBytes(system);
        }
        throw new IOException("font");
    }

    record Paper(
            String number,
            String date,
            String subject,
            String clientName,
            String inn,
            String kpp,
            String ogrn,
            String clientAddress,
            String signatory,
            String objectAddress,
            BigDecimal vat,
            BigDecimal amount,
            List<ContractWorks.Line> lines,
            List<Step> schedule
    ) {
    }

    record Step(String title, BigDecimal amount, String due, String basis, Integer days) {
    }
}
