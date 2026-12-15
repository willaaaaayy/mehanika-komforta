package ru.mehanikakomforta.finance;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public final class ActBook {

    private static final Pattern INN = Pattern.compile("ИНН\\s*:?\\s*(\\d{10,12})");
    private static final Pattern CUSTOMER = Pattern.compile("ЗАКАЗЧИК\\s*:\\s*(.+?)(?:,\\s*ИНН|$)", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern PRICE = Pattern.compile(
            "абзаце\\s+(\\d+)\\)[\\s\\S]{0,280}?составляет\\s+([0-9][0-9 \\u00a0]*)\\s*(?:\\([^)]{0,120}\\)\\s*)?руб",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern ITEM = Pattern.compile("(?:^|\\R)\\s*(\\d+)\\)\\s*-?\\s*([^\\n]{8,500})");
    private static final Pattern VOLUME = Pattern.compile(
            "объ[её]м[^0-9]{0,40}([0-9][0-9 \\u00a0]*(?:[,.][0-9]+)?)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    private ActBook() {
    }

    public static boolean xlsx(byte[] bytes) {
        if (bytes == null || bytes.length < 4 || bytes[0] != 'P' || bytes[1] != 'K') {
            return false;
        }
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (name.startsWith("xl/")) {
                    return true;
                }
                if (name.startsWith("word/")) {
                    return false;
                }
            }
            return false;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static Act read(byte[] bytes) {
        if (!xlsx(bytes)) {
            return null;
        }
        DataFormatter formatter = new DataFormatter();
        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            XSSFSheet sheet = null;
            for (int i = 0; i < book.getNumberOfSheets(); i++) {
                String name = book.getSheetName(i).toLowerCase(Locale.ROOT).replace(" ", "");
                if (name.contains("кс2") || name.contains("kc2") || name.contains("кс-2")) {
                    sheet = book.getSheetAt(i);
                    break;
                }
            }
            if (sheet == null && book.getNumberOfSheets() > 0) {
                sheet = book.getSheetAt(0);
            }
            if (sheet == null) {
                return null;
            }
            int header = -1;
            for (int i = sheet.getFirstRowNum(); i <= Math.min(sheet.getLastRowNum(), 40); i++) {
                if (rowText(sheet.getRow(i), formatter).toLowerCase(Locale.ROOT).contains("наименование")) {
                    header = i;
                    break;
                }
            }
            if (header < 0) {
                return null;
            }
            Columns columns = columns(sheet.getRow(header), sheet.getRow(header + 1), formatter);
            String client = null;
            String inn = null;
            String address = null;
            String number = null;
            String date = null;
            for (int i = sheet.getFirstRowNum(); i < header; i++) {
                Row row = sheet.getRow(i);
                if (row == null) {
                    continue;
                }
                String joined = rowText(row, formatter);
                if (client == null && joined.toLowerCase(Locale.ROOT).contains("заказчик")) {
                    Matcher named = CUSTOMER.matcher(joined);
                    String found = null;
                    while (named.find()) {
                        found = named.group(1);
                    }
                    client = clean(found);
                    Matcher tax = INN.matcher(joined);
                    if (tax.find()) {
                        inn = tax.group(1);
                    }
                }
                if (address == null) {
                    address = labeled(row, formatter, "объект");
                    if (address == null) {
                        address = labeled(row, formatter, "стройка");
                    }
                }
                if (number == null) {
                    number = neighbor(row, formatter, "номер");
                }
                if (date == null && joined.toLowerCase(Locale.ROOT).contains("договор")) {
                    date = neighbor(row, formatter, "дата");
                }
            }
            List<Line> works = new ArrayList<>();
            List<String> paragraphs = new ArrayList<>();
            BigDecimal amount = BigDecimal.ZERO;
            boolean any = false;
            for (int i = header + 2; i <= sheet.getLastRowNum(); i++) {
                Row row = sheet.getRow(i);
                if (row == null) {
                    continue;
                }
                String title = text(row, columns.name, formatter);
                if (title.isBlank() || title.matches("\\d+(\\.0+)?") || title.toLowerCase(Locale.ROOT).startsWith("итого") || title.toLowerCase(Locale.ROOT).startsWith("всего")) {
                    continue;
                }
                BigDecimal price = money(text(row, columns.price, formatter));
                if (price == null) {
                    continue;
                }
                BigDecimal quantity = money(text(row, columns.quantity, formatter));
                String unit = text(row, columns.unit, formatter);
                works.add(new Line(title, unit.isBlank() ? null : unit, quantity, price));
                paragraphs.add(title + (unit.isBlank() ? "" : ", " + unit));
                if (quantity != null) {
                    amount = amount.add(quantity.multiply(price));
                    any = true;
                }
            }
            if (works.isEmpty()) {
                return null;
            }
            return new Act(blank(number), date(date), client, inn, address, any ? amount.setScale(2, RoundingMode.HALF_UP) : null, works, paragraphs);
        } catch (Exception exception) {
            return null;
        }
    }

    public static List<Line> pricedWorks(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<Line> lines = new ArrayList<>();
        Matcher prices = PRICE.matcher(text);
        while (prices.find()) {
            String index = prices.group(1);
            BigDecimal price = money(prices.group(2));
            if (price == null) {
                continue;
            }
            String window = text.substring(prices.start(), prices.end()).toLowerCase(Locale.ROOT);
            String unit = window.contains("пог") ? "пог.м" : window.contains("про") ? "проём" : "м²";
            String title = itemTitle(text, index);
            BigDecimal quantity = itemVolume(text, index);
            lines.add(new Line(title == null ? "Работа " + index : title, unit, quantity, price));
        }
        return lines;
    }

    private static String itemTitle(String text, String index) {
        Matcher items = ITEM.matcher(text);
        while (items.find()) {
            if (!items.group(1).equals(index)) {
                continue;
            }
            String title = items.group(2).replaceAll("\\s+", " ").trim();
            int cut = title.indexOf(';');
            if (cut > 20) {
                title = title.substring(0, cut).trim();
            }
            return title.length() > 300 ? title.substring(0, 300) : title;
        }
        return null;
    }

    private static BigDecimal itemVolume(String text, String index) {
        Matcher items = ITEM.matcher(text);
        while (items.find()) {
            if (!items.group(1).equals(index)) {
                continue;
            }
            String chunk = text.substring(items.start(), Math.min(text.length(), items.end() + 180));
            Matcher volume = VOLUME.matcher(chunk);
            if (volume.find()) {
                return money(volume.group(1));
            }
        }
        return null;
    }

    private static Columns columns(Row first, Row second, DataFormatter formatter) {
        Columns columns = new Columns();
        readHeader(first, formatter, columns);
        readHeader(second, formatter, columns);
        return columns;
    }

    private static void readHeader(Row row, DataFormatter formatter, Columns columns) {
        if (row == null) {
            return;
        }
        for (Cell cell : row) {
            String value = formatter.formatCellValue(cell).toLowerCase(Locale.ROOT);
            int index = cell.getColumnIndex();
            if (value.contains("наименование")) {
                columns.name = index;
            } else if (value.contains("цена")) {
                columns.price = index;
            } else if (value.contains("кол")) {
                columns.quantity = index;
            } else if (value.startsWith("ед")) {
                columns.unit = index;
            }
        }
    }

    private static String labeled(Row row, DataFormatter formatter, String label) {
        for (Cell cell : row) {
            String value = formatter.formatCellValue(cell).trim();
            String lower = value.toLowerCase(Locale.ROOT);
            if (!lower.startsWith(label)) {
                continue;
            }
            String rest = value.substring(label.length()).replaceFirst("^\\s*:\\s*", "").trim();
            if (!rest.isBlank()) {
                return clean(rest);
            }
            Cell next = row.getCell(cell.getColumnIndex() + 1);
            return next == null ? null : clean(formatter.formatCellValue(next));
        }
        return null;
    }

    private static String neighbor(Row row, DataFormatter formatter, String label) {
        boolean take = false;
        for (Cell cell : row) {
            String value = formatter.formatCellValue(cell).trim();
            if (take && !value.isBlank()) {
                return value;
            }
            if (value.equalsIgnoreCase(label)) {
                take = true;
            }
        }
        return null;
    }

    private static String rowText(Row row, DataFormatter formatter) {
        if (row == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (Cell cell : row) {
            String value = formatter.formatCellValue(cell).trim();
            if (value.isBlank()) {
                continue;
            }
            if (!text.isEmpty()) {
                text.append(' ');
            }
            text.append(value);
        }
        return text.toString();
    }

    private static String text(Row row, int index, DataFormatter formatter) {
        if (index < 0) {
            return "";
        }
        Cell cell = row.getCell(index);
        return cell == null ? "" : formatter.formatCellValue(cell).replace('\n', ' ').trim();
    }

    private static BigDecimal money(String value) {
        if (value == null) {
            return null;
        }
        String digits = value.replace("\u00a0", "").replace(" ", "").replace(",", ".").trim();
        if (digits.isBlank() || !digits.matches("-?\\d+(\\.\\d+)?")) {
            return null;
        }
        return new BigDecimal(digits);
    }

    private static String date(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.trim();
        for (DateTimeFormatter formatter : List.of(DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("dd.MM.yyyy"), DateTimeFormatter.ofPattern("M/d/yy"))) {
            try {
                return LocalDate.parse(text.substring(0, Math.min(text.length(), 10)), formatter).toString();
            } catch (Exception ignored) {
                // try the next pattern
            }
        }
        if (text.length() >= 10 && text.charAt(4) == '-') {
            return text.substring(0, 10);
        }
        return null;
    }

    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.replace('\n', ' ').trim();
        return trimmed.isBlank() ? null : trimmed;
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static final class Columns {
        private int name = 2;
        private int unit = 4;
        private int quantity = 5;
        private int price = 6;
    }

    public record Line(String title, String unit, BigDecimal quantity, BigDecimal price) {
    }

    public record Act(String number, String date, String client, String inn, String address, BigDecimal amount, List<Line> works, List<String> paragraphs) {
    }
}
