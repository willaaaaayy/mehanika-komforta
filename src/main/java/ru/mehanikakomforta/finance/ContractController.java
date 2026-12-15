package ru.mehanikakomforta.finance;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import ru.mehanikakomforta.CrmProperties;
import ru.mehanikakomforta.clients.ClientAccess;
import ru.mehanikakomforta.clients.ClientEntity;
import ru.mehanikakomforta.clients.ClientRepository;
import ru.mehanikakomforta.leads.ApiError;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.WeekFields;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@Transactional
class ContractController {

    private static final ZoneId SARATOV = ZoneId.of("Europe/Saratov");

    private final ContractRepository contracts;
    private final ScheduleRepository schedule;
    private final ContractLinks links;
    private final FinanceService finances;
    private final InternalRates rates;
    private final ru.mehanikakomforta.leads.LeadRepository leads;
    private final CrmProperties properties;
    private final ContractWorks works;
    private final ClientRepository clients;

    ContractController(
            ContractRepository contracts,
            ScheduleRepository schedule,
            ContractLinks links,
            FinanceService finances,
            InternalRates rates,
            ru.mehanikakomforta.leads.LeadRepository leads,
            CrmProperties properties,
            ContractWorks works,
            ClientRepository clients
    ) {
        this.contracts = contracts;
        this.schedule = schedule;
        this.links = links;
        this.finances = finances;
        this.rates = rates;
        this.leads = leads;
        this.properties = properties;
        this.works = works;
        this.clients = clients;
    }

    @GetMapping("/api/contracts/price")
    ResponseEntity<?> priceBook(@RequestParam(defaultValue = "xlsx") String format) throws IOException {
        if ("json".equals(format)) {
            if (!ClientAccess.authenticated()) {
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
            }
            if (!ClientAccess.canReadContract()) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
            }
            return ResponseEntity.ok(java.util.Map.of("rows", works.catalog()));
        }
        if (!ClientAccess.signedIn()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
        }
        if (!ClientAccess.canReadClients()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        if (!"xlsx".equals(format)) {
            return ResponseEntity.badRequest().body(new ApiError("format"));
        }
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .header("Content-Disposition", ContentDisposition.attachment().filename("прайс-договоров.xlsx", StandardCharsets.UTF_8).build().toString())
                .body(works.workbook());
    }

    @GetMapping("/api/finance")
    FinanceView finance(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String client,
            @RequestParam(required = false) String object,
            @RequestParam(required = false) String mode
    ) {
        List<ContractEntity> rows = contracts.findByConfirmedTrueOrderByCreatedAtDesc().stream()
                .filter(item -> sameClient(item, client))
                .filter(item -> object == null || object.isBlank() || object.equals(item.getObjectAddress()))
                .toList();
        Map<String, List<ContractEntity>> grouped = new LinkedHashMap<>();
        for (ContractEntity row : rows) {
            String key = row.getClientId() == null ? row.getClientName() : String.valueOf(row.getClientId());
            grouped.computeIfAbsent(key, ignored -> new ArrayList<>()).add(row);
        }
        List<FinanceView.ClientRow> clients = new ArrayList<>();
        BigDecimal receivable = null;
        BigDecimal received = null;
        boolean accrual = "accrual".equals(mode);
        List<FinanceView.Attention> attention = new ArrayList<>();
        Map<String, BigDecimal> weeks = new LinkedHashMap<>();
        LocalDate today = LocalDate.now(SARATOV);
        for (var entry : grouped.entrySet()) {
            BigDecimal amount = BigDecimal.ZERO;
            BigDecimal paidAll = BigDecimal.ZERO;
            BigDecimal invoiced = null;
            BigDecimal overdue = BigDecimal.ZERO;
            FinanceView.NextPayment next = null;
            List<FinanceView.Item> items = new ArrayList<>();
            for (ContractEntity contract : entry.getValue()) {
                amount = amount.add(contract.getAmount());
                if ("КС-2".equals(contract.getSubject()) && contract.getAmount() != null) {
                    invoiced = invoiced == null ? contract.getAmount() : invoiced.add(contract.getAmount());
                }
                List<FinanceView.Step> steps = new ArrayList<>();
                for (ScheduleEntity step : contract.getSchedule()) {
                    boolean isPaid = step.getPaidOn() != null;
                    boolean late = !isPaid && step.getDueOn() != null && step.getDueOn().isBefore(today);
                    BigDecimal stepPaid = step.getPaidAmount() == null ? step.getAmount() : step.getPaidAmount();
                    if (isPaid) {
                        paidAll = paidAll.add(stepPaid);
                        if (inPeriod(step.getPaidOn(), from, to)) {
                            received = received == null ? stepPaid : received.add(stepPaid);
                            String week = step.getPaidOn().get(WeekFields.ISO.weekBasedYear()) + "-W"
                                    + step.getPaidOn().get(WeekFields.ISO.weekOfWeekBasedYear());
                            weeks.merge(week, stepPaid, BigDecimal::add);
                        }
                    }
                    if (late) {
                        overdue = overdue.add(step.getAmount());
                        attention.add(new FinanceView.Attention(
                                contract.getClientId() == null ? contract.getClientName() : String.valueOf(contract.getClientId()),
                                step.getTitle(),
                                step.getAmount(),
                                (int) (today.toEpochDay() - step.getDueOn().toEpochDay())
                        ));
                    }
                    if (!isPaid && next == null) {
                        next = new FinanceView.NextPayment(step.getAmount(), step.getDueOn());
                    }
                    steps.add(new FinanceView.Step(
                            step.getId(),
                            step.getTitle(),
                            step.getAmount(),
                            step.getDueOn(),
                            step.getKind(),
                            isPaid ? "paid" : late ? "overdue" : "planned",
                            late ? (int) (today.toEpochDay() - step.getDueOn().toEpochDay()) : null,
                            step.getPaidOn()
                    ));
                }
                items.add(new FinanceView.Item(
                        contract.getId(),
                        contract.getNumber(),
                        contract.getObjectAddress(),
                        steps,
                        workLines(contract)
                ));
            }
            BigDecimal basis = accrual ? invoiced : amount;
            BigDecimal due = null;
            if (basis != null) {
                BigDecimal covered = accrual ? paidOnActs(entry.getValue()) : paidAll;
                due = basis.subtract(covered);
                if (due.signum() < 0) {
                    due = BigDecimal.ZERO;
                }
                receivable = receivable == null ? due : receivable.add(due);
            }
            ContractEntity first = entry.getValue().get(0);
            String shownId = first.getClientId() == null ? first.getClientName() : String.valueOf(first.getClientId());
            clients.add(new FinanceView.ClientRow(
                    shownId,
                    first.getClientName(),
                    entry.getValue().size(),
                    amount,
                    invoiced,
                    paidAll,
                    due,
                    overdue.signum() == 0 ? null : overdue,
                    next,
                    items
            ));
        }
        FinanceService.Result money = finances.assess(rows, from, to, mode, client, object);
        Map<String, FinanceView.Week> weekRows = new LinkedHashMap<>();
        for (var item : weeks.entrySet()) {
            weekRows.put(item.getKey(), new FinanceView.Week(item.getKey(), item.getValue(), money.outs().get(item.getKey())));
        }
        for (var item : money.outs().entrySet()) {
            weekRows.putIfAbsent(item.getKey(), new FinanceView.Week(item.getKey(), null, item.getValue()));
        }
        return new FinanceView(
                new FinanceView.Totals(receivable, money.payable(), money.spent(), received, money.profit(), money.invested(), money.profitability()),
                clients,
                attention,
                new ArrayList<>(weekRows.values()),
                money.expenses(),
                money.months(),
                money.cascade(),
                money.capital(),
                money.profitabilityMonths()
        );
    }

    @PostMapping(value = "/api/contracts", consumes = "multipart/form-data")
    ResponseEntity<?> upload(
            @RequestParam(value = "file", required = false) MultipartFile file,
            @RequestParam(required = false) Long clientId,
            @RequestParam(required = false) Long leadId,
            @RequestParam(required = false) Long addendumOf
    ) throws IOException {
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(new ApiError("contract"));
        }
        byte[] bytes = file.getBytes();
        String originalName = file.getOriginalFilename() == null ? "dogovor" : file.getOriginalFilename();
        if (ActBook.xlsx(bytes)) {
            return ks(originalName, bytes, clientId, leadId);
        }
        if (!isPdf(bytes) && !isDocx(bytes)) {
            return ResponseEntity.badRequest().body(new ApiError("contract"));
        }
        ContractText.Read read = ContractText.read(bytes);
        if (read == null) {
            return ResponseEntity.badRequest().body(new ApiError("contract"));
        }
        if (addendumOf != null || read.addendum()) {
            ContractEntity base = addendumOf == null
                    ? contracts.findByNumber(read.number()).orElse(null)
                    : contracts.findById(addendumOf).orElse(null);
            if (base == null || !base.isConfirmed()) {
                return ResponseEntity.badRequest().body(new ApiError("contract"));
            }
            Files.createDirectories(Path.of(properties.contractDir()));
            Files.write(Path.of(properties.contractDir(), base.getId() + "-addendum"), bytes);
            return ResponseEntity.ok(draft(base, read, true));
        }
        var existing = contracts.findByNumber(read.number());
        if (existing.isPresent()) {
            if (!existing.get().isCorrected()
                    && !existing.get().isFromWorks()
                    && works.of(existing.get().getId()).isEmpty()) {
                works.replace(existing.get().getId(), existing.get().getClientId(), priced(ActBook.pricedWorks(ContractText.documentText(bytes))), originalName);
            }
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("duplicate"));
        }
        String original = originalName;
        ContractEntity contract = new ContractEntity(Instant.now(), read.number(), original);
        contract.fill(read.number(), read.client(), read.inn(), read.objectAddress(), read.amount(), false);
        contract.details(null, read.subject(), read.vat(), read.kpp(), read.ogrn(), read.clientAddress(), read.signatory());
        contract.linked(clientId, null, leadId);
        contract.replaceSchedule(rows(contract, read.schedule()));
        ContractEntity saved = contracts.save(contract);
        Files.createDirectories(Path.of(properties.contractDir()));
        Files.write(Path.of(properties.contractDir(), String.valueOf(saved.getId())), bytes);
        works.replace(saved.getId(), null, priced(ActBook.pricedWorks(ContractText.documentText(bytes))), original);
        return ResponseEntity.status(HttpStatus.CREATED).body(draft(saved, read, false));
    }

    private ResponseEntity<?> ks(String original, byte[] bytes, Long clientId, Long leadId) throws IOException {
        if (contracts.findFirstByOriginalName(original).isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("duplicate"));
        }
        ActBook.Act act = ActBook.read(bytes);
        if (act == null) {
            return ResponseEntity.badRequest().body(new ApiError("contract"));
        }
        String number = fresh(act.number(), act.date(), original);
        ContractEntity contract = new ContractEntity(Instant.now(), number, original);
        contract.fill(number, act.client() == null ? "" : act.client(), act.inn(), act.address(), act.amount() == null ? BigDecimal.ZERO : act.amount(), false);
        contract.details(date(act.date()), "КС-2", null, null, null, null, null);
        contract.linked(clientId, null, leadId);
        contract.replaceSchedule(List.of(new ScheduleEntity(contract, "По акту", act.amount() == null ? BigDecimal.ZERO : act.amount(), null, "final", 0)));
        ContractEntity saved = contracts.save(contract);
        Files.createDirectories(Path.of(properties.contractDir()));
        Files.write(Path.of(properties.contractDir(), String.valueOf(saved.getId())), bytes);
        works.replace(saved.getId(), null, priced(act.works()), original);
        return ResponseEntity.status(HttpStatus.CREATED).body(draft(saved, null, false));
    }

    private String fresh(String number, String date, String original) {
        String base = number == null || number.isBlank() ? "КС" : number.trim();
        if (contracts.findByNumber(base).isEmpty()) {
            return base;
        }
        String dated = date == null || date.isBlank() ? base + "-КС" : base + "-" + date;
        if (contracts.findByNumber(dated).isEmpty()) {
            return dated;
        }
        String named = dated + "-" + Integer.toUnsignedString(original.hashCode(), 36);
        int extra = 2;
        while (contracts.findByNumber(named).isPresent()) {
            named = dated + "-" + extra;
            extra++;
        }
        return named;
    }

    private static List<ContractWorks.Line> priced(List<ActBook.Line> lines) {
        List<ContractWorks.Line> body = new ArrayList<>();
        for (ActBook.Line line : lines) {
            body.add(new ContractWorks.Line(line.title(), line.unit(), line.quantity(), line.price()));
        }
        return body;
    }

    @PostMapping(value = "/api/contracts", consumes = "application/json")
    ResponseEntity<?> create(@RequestBody(required = false) ConfirmBody body) {
        String problem = problem(body);
        if (problem != null) {
            return ResponseEntity.badRequest().body(new ApiError(problem));
        }
        if (contracts.findByNumber(body.number().trim()).isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("duplicate"));
        }
        if (body.works() != null) {
            String worksError = worksProblem(body.works());
            if (worksError != null) {
                return ResponseEntity.badRequest().body(new ApiError(worksError));
            }
        }
        ContractEntity contract = new ContractEntity(Instant.now(), body.number().trim(), "вручную");
        apply(contract, body, true);
        ContractEntity saved = contracts.save(contract);
        if (body.works() != null) {
            works.replace(saved.getId(), saved.getClientId(), body.works(), saved.getOriginalName());
        }
        saved.corrected();
        links.place(contracts.save(saved), body.clientId(), body.leadId());
        return ResponseEntity.status(HttpStatus.CREATED).body(draft(saved, null, false));
    }

    @PostMapping(value = "/api/contracts/build", consumes = "application/json")
    ResponseEntity<?> build(@RequestBody(required = false) BuildBody body) throws IOException {
        if (!ClientAccess.authenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
        }
        if (body == null || body.number() == null || body.number().isBlank()) {
            return ResponseEntity.badRequest().body(new ApiError("number"));
        }
        String number = body.number().trim();
        if (number.length() > 40 || number.chars().anyMatch(ch -> ch < 32 || ch == 127)) {
            return ResponseEntity.badRequest().body(new ApiError("number"));
        }
        if (body.clientId() == null) {
            return ResponseEntity.badRequest().body(new ApiError("client"));
        }
        ClientEntity client = clients.findById(body.clientId()).orElse(null);
        if (client == null) {
            return ResponseEntity.badRequest().body(new ApiError("client"));
        }
        if (!ClientAccess.canWriteContract(ownerOf(client))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        if (body.date() != null && !body.date().isBlank() && date(body.date()) == null) {
            return ResponseEntity.badRequest().body(new ApiError("date"));
        }
        String subject = blank(body.subject());
        if (subject != null && subject.length() > 500) {
            return ResponseEntity.badRequest().body(new ApiError("subject"));
        }
        String address = body.object() == null ? null : blank(body.object().address());
        if (address != null && address.length() > 500) {
            return ResponseEntity.badRequest().body(new ApiError("address"));
        }
        if (contracts.findByNumber(number).isPresent()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("duplicate"));
        }
        ContractWorks.Quote quote = works.quote(body.lines());
        if (quote.error() != null) {
            return ResponseEntity.badRequest().body(new ApiError(quote.error()));
        }
        ContractEntity contract = new ContractEntity(Instant.now(), number, number + ".docx");
        contract.fill(number, client.getName(), client.getInn(), address, quote.amount(), false);
        contract.details(date(body.date()), subject, null, null, null, null, null);
        contract.attach(client.getId(), null);
        contract.markFromWorks();
        contract.replaceSchedule(List.of());
        ContractEntity saved = contracts.save(contract);
        works.replace(saved.getId(), client.getId(), quote.lines(), saved.getOriginalName());
        ContractPapers.write(Path.of(properties.contractDir()), saved.getId(), paper(saved));
        return ResponseEntity.status(HttpStatus.CREATED).body(new Built(
                saved.getId(),
                saved.getNumber(),
                "draft",
                new Built.Files("/api/contracts/" + saved.getId() + "/file?format=pdf", "/api/contracts/" + saved.getId() + "/file?format=docx")
        ));
    }

    @PostMapping("/api/contracts/{id}/sign")
    ResponseEntity<?> sign(@PathVariable long id, @RequestBody(required = false) SignBody body) {
        if (!ClientAccess.authenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
        }
        if (body == null || !Boolean.TRUE.equals(body.signed())) {
            return ResponseEntity.badRequest().body(new ApiError("signed"));
        }
        ContractEntity contract = contracts.findById(id).orElse(null);
        if (contract == null || !contract.isFromWorks()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        ClientEntity client = contract.getClientId() == null ? null : clients.findById(contract.getClientId()).orElse(null);
        if (client == null) {
            return ResponseEntity.badRequest().body(new ApiError("client"));
        }
        if (!ClientAccess.canWriteContract(ownerOf(client))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        if (contract.isCancelled()) {
            return ResponseEntity.badRequest().body(new ApiError("contract"));
        }
        if (contract.isConfirmed()) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("signed"));
        }
        if (links.placeOnClient(contract, client.getId()) == null) {
            return ResponseEntity.badRequest().body(new ApiError("client"));
        }
        return ResponseEntity.ok(new Signed(contract.getId(), "confirmed"));
    }

    @GetMapping("/api/contracts/{id}")
    ResponseEntity<?> one(@PathVariable long id) {
        if (!ClientAccess.authenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
        }
        ContractEntity contract = contracts.findById(id).orElse(null);
        if (contract == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        ClientEntity client = contract.getClientId() == null ? null : clients.findById(contract.getClientId()).orElse(null);
        if (!ClientAccess.canReadThisContract(ownerOf(client))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        return ResponseEntity.ok(draft(contract, null, false));
    }

    @GetMapping("/api/contracts/{id}/file")
    ResponseEntity<?> file(@PathVariable long id, @RequestParam(defaultValue = "pdf") String format) throws IOException {
        if (!ClientAccess.authenticated()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
        }
        if (!"pdf".equals(format) && !"docx".equals(format)) {
            return ResponseEntity.badRequest().body(new ApiError("format"));
        }
        ContractEntity contract = contracts.findById(id).orElse(null);
        if (contract == null || !contract.isFromWorks()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        ClientEntity client = contract.getClientId() == null ? null : clients.findById(contract.getClientId()).orElse(null);
        if (!ClientAccess.canReadThisContract(ownerOf(client))) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        Path root = Path.of(properties.contractDir()).toAbsolutePath().normalize();
        Path stored = root.resolve(id + "." + format).normalize();
        if (!stored.startsWith(root) || !Files.isRegularFile(stored)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("file"));
        }
        String type = "pdf".equals(format)
                ? "application/pdf"
                : "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(type))
                .header("Content-Disposition", ContentDisposition.attachment()
                        .filename("договор-" + contract.getNumber() + "." + format, StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .body(Files.readAllBytes(stored));
    }

    @PatchMapping("/api/contracts/{id}")
    ResponseEntity<?> confirm(@PathVariable long id, @RequestBody(required = false) ConfirmBody body) {
        var found = contracts.findById(id);
        if (found.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        ContractEntity contract = found.get();
        if (contract.isConfirmed()) {
            if (body == null || body.reason() == null || body.reason().isBlank()) {
                return ResponseEntity.badRequest().body(new ApiError("reason"));
            }
            String was = contract.getAmount() == null ? null : contract.getAmount().toPlainString();
            contract.cancel(body.reason().trim());
            contracts.save(contract);
            links.note(contract.getClientId(), contract.getLeadId(), "cancel", was, body.reason().trim());
            return ResponseEntity.ok(draft(contract, null, false));
        }
        if (contract.isFromWorks()) {
            return ResponseEntity.badRequest().body(new ApiError("contract"));
        }
        if (body != null && body.date() != null && !body.date().isBlank() && date(body.date()) == null) {
            return ResponseEntity.badRequest().body(new ApiError("date"));
        }
        Prepared prepared = prepare(contract, body);
        if (prepared.error() != null) {
            return ResponseEntity.badRequest().body(new ApiError(prepared.error()));
        }
        var other = contracts.findByNumber(prepared.body().number().trim());
        if (other.isPresent() && !other.get().getId().equals(id)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ApiError("duplicate"));
        }
        apply(contract, prepared.body(), true);
        if (prepared.lines() != null) {
            works.replace(contract.getId(), contract.getClientId(), prepared.lines(), contract.getOriginalName());
        }
        contract.corrected();
        Long clientId = body.clientId() != null ? body.clientId() : contract.getClientId();
        Long leadId = body.leadId() != null ? body.leadId() : contract.getLeadId();
        links.place(contracts.save(contract), clientId, leadId);
        works.bindClient(contract.getId(), contract.getClientId());
        return ResponseEntity.ok(draft(contract, null, false));
    }

    @PostMapping("/api/contracts/{id}/payments")
    ResponseEntity<?> pay(@PathVariable long id, @RequestBody(required = false) PayBody body) {
        var found = contracts.findById(id);
        if (found.isEmpty() || !found.get().isConfirmed() || found.get().isCancelled()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        if (body == null || body.scheduleId() == null || body.amount() == null || body.date() == null) {
            return ResponseEntity.badRequest().body(new ApiError("payment"));
        }
        var step = schedule.findById(body.scheduleId());
        if (step.isEmpty() || step.get().getContract() == null || !step.get().getContract().getId().equals(id)) {
            return ResponseEntity.badRequest().body(new ApiError("payment"));
        }
        step.get().pay(body.amount(), body.date(), body.method());
        schedule.save(step.get());
        links.note(found.get().getClientId(), found.get().getLeadId(), "payment", null, body.date() + " " + body.amount().toPlainString());
        return ResponseEntity.ok(draft(found.get(), null, false));
    }

    private static BigDecimal paidOnActs(List<ContractEntity> rows) {
        BigDecimal paid = BigDecimal.ZERO;
        for (ContractEntity contract : rows) {
            if (!"КС-2".equals(contract.getSubject())) {
                continue;
            }
            for (ScheduleEntity step : contract.getSchedule()) {
                if (step.getPaidOn() != null) {
                    paid = paid.add(step.getPaidAmount() == null ? step.getAmount() : step.getPaidAmount());
                }
            }
        }
        return paid;
    }

    private static boolean inPeriod(LocalDate date, LocalDate from, LocalDate to) {
        if (date == null) {
            return false;
        }
        if (from != null && date.isBefore(from)) {
            return false;
        }
        return to == null || !date.isAfter(to);
    }

    private static String problem(ConfirmBody body) {
        if (body == null || body.number() == null || body.number().isBlank()) {
            return "number";
        }
        if (body.amount() == null || body.amount().signum() < 0) {
            return "amount";
        }
        if (body.client() == null || body.client().name() == null || body.client().name().isBlank()) {
            return "client";
        }
        return null;
    }

    private List<FinanceView.WorkLine> workLines(ContractEntity contract) {
        List<ContractWorks.Line> stored = works.of(contract.getId());
        if (!stored.isEmpty()) {
            List<FinanceView.WorkLine> lines = new ArrayList<>();
            for (ContractWorks.Line line : stored) {
                BigDecimal margin = line.price() != null && line.cost() != null ? line.price().subtract(line.cost()) : null;
                lines.add(new FinanceView.WorkLine(line.title(), line.price(), line.cost(), margin, false));
            }
            return lines;
        }
        if (contract.getLeadId() == null) {
            return List.of();
        }
        java.time.LocalDate asOf = contract.getSignedOn() == null ? java.time.LocalDate.of(2020, 1, 1) : contract.getSignedOn();
        return leads.findById(contract.getLeadId())
                .map(lead -> rates.lines(lead.getWorksJson(), lead.getGrade(), asOf))
                .orElse(List.of());
    }

    private static boolean sameClient(ContractEntity item, String client) {
        if (client == null || client.isBlank()) {
            return true;
        }
        if (client.equals(item.getClientName())) {
            return true;
        }
        return item.getClientId() != null && client.equals(String.valueOf(item.getClientId()));
    }

    private static boolean isPdf(byte[] bytes) {
        return bytes.length > 4 && bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F';
    }

    private static boolean isDocx(byte[] bytes) {
        return bytes.length > 4 && bytes[0] == 'P' && bytes[1] == 'K';
    }

    private Prepared prepare(ContractEntity contract, ConfirmBody body) {
        if (body == null) {
            return Prepared.bad("number");
        }
        List<ContractWorks.Line> lines = body.works();
        if (body.works() != null) {
            String worksError = worksProblem(body.works());
            if (worksError != null) {
                return Prepared.bad(worksError);
            }
        }
        ConfirmBody prepared = new ConfirmBody(
                body.number(),
                body.amount(),
                body.date(),
                body.subject(),
                body.vat(),
                body.clientId(),
                body.leadId(),
                body.client(),
                body.object(),
                body.schedule(),
                lines,
                body.reason()
        );
        String problem = problem(prepared);
        if (problem != null) {
            return Prepared.bad(problem);
        }
        return Prepared.ok(prepared, lines);
    }

    private static String worksProblem(List<ContractWorks.Line> lines) {
        for (ContractWorks.Line line : lines) {
            if (line == null || line.title() == null || line.title().isBlank()) {
                continue;
            }
            if (line.title().trim().length() > 300) {
                return "title";
            }
            if (line.unit() != null && !line.unit().isBlank() && line.unit().trim().length() > 40) {
                return "unit";
            }
            if (line.quantity() != null && line.quantity().signum() < 0) {
                return "quantity";
            }
            if (line.price() != null && line.price().signum() < 0) {
                return "price";
            }
            if (line.note() != null && line.note().trim().length() > 500) {
                return "note";
            }
        }
        return null;
    }

    private record Prepared(String error, ConfirmBody body, List<ContractWorks.Line> lines) {
        static Prepared bad(String error) {
            return new Prepared(error, null, null);
        }

        static Prepared ok(ConfirmBody body, List<ContractWorks.Line> lines) {
            return new Prepared(null, body, lines);
        }
    }

    private static void apply(ContractEntity contract, ConfirmBody body, boolean confirmed) {
        contract.fill(
                body.number().trim(),
                body.client().name().trim(),
                blank(body.client().inn()),
                body.object() == null ? null : blank(body.object().address()),
                body.amount(),
                confirmed
        );
        contract.details(
                date(body.date()),
                blank(body.subject()),
                body.vat(),
                blank(body.client().kpp()),
                blank(body.client().ogrn()),
                blank(body.client().address()),
                blank(body.client().signatory())
        );
        contract.replaceSchedule(scheduleOf(contract, body.schedule()));
    }

    private static List<ScheduleEntity> scheduleOf(ContractEntity contract, List<ConfirmBody.Row> source) {
        List<ScheduleEntity> rows = new ArrayList<>();
        List<ConfirmBody.Row> incoming = source == null ? List.of() : source;
        for (int i = 0; i < incoming.size(); i++) {
            ConfirmBody.Row row = incoming.get(i);
            if (row == null || row.amount() == null) {
                continue;
            }
            String kind = row.kind() == null || row.kind().isBlank() ? "stage" : row.kind();
            ScheduleEntity step = new ScheduleEntity(
                    contract,
                    row.title() == null || row.title().isBlank() ? "Платёж" : row.title().trim(),
                    row.amount(),
                    row.due(),
                    kind,
                    i
            );
            if (row.due() == null && row.dueRule() != null && "act".equals(row.dueRule().basis())) {
                step.dueRule("act", row.dueRule().businessDays());
            }
            rows.add(step);
        }
        return rows;
    }

    private ContractPapers.Paper paper(ContractEntity contract) {
        List<ContractPapers.Step> steps = new ArrayList<>();
        for (ScheduleEntity step : contract.getSchedule()) {
            steps.add(new ContractPapers.Step(
                    step.getTitle(),
                    step.getAmount(),
                    step.getDueOn() == null ? null : step.getDueOn().toString(),
                    step.getDueBasis(),
                    step.getDueDays()
            ));
        }
        return new ContractPapers.Paper(
                contract.getNumber(),
                contract.getSignedOn() == null ? null : contract.getSignedOn().toString(),
                contract.getSubject(),
                contract.getClientName(),
                contract.getClientInn(),
                contract.getClientKpp(),
                contract.getClientOgrn(),
                contract.getClientAddress(),
                contract.getSignatory(),
                contract.getObjectAddress(),
                contract.getVat(),
                contract.getAmount(),
                works.of(contract.getId()),
                steps
        );
    }

    private String ownerOf(ClientEntity client) {
        if (client == null || client.getSourceLeadId() == null) {
            return null;
        }
        return leads.findById(client.getSourceLeadId()).map(lead -> lead.getConvertedBy()).orElse(null);
    }

    private static List<ScheduleEntity> rows(ContractEntity contract, List<ContractText.Row> source) {
        List<ScheduleEntity> rows = new ArrayList<>();
        for (int i = 0; i < source.size(); i++) {
            ContractText.Row row = source.get(i);
            ScheduleEntity step = new ScheduleEntity(contract, row.title(), row.amount(), null, row.kind(), i);
            if (row.dueBasis() != null) {
                step.dueRule(row.dueBasis(), row.dueDays());
            }
            rows.add(step);
        }
        return rows;
    }

    private Draft draft(ContractEntity contract, ContractText.Read read, boolean compare) {
        List<Draft.Step> steps = new ArrayList<>();
        if (compare && read != null) {
            for (ContractText.Row row : read.schedule()) {
                steps.add(new Draft.Step(null, row.title(), row.amount(), null, row.kind(), rule(row.dueBasis(), row.dueDays())));
            }
        } else {
            for (ScheduleEntity row : contract.getSchedule()) {
                steps.add(new Draft.Step(
                        row.getId(),
                        row.getTitle(),
                        row.getAmount(),
                        row.getDueOn(),
                        row.getKind(),
                        rule(row.getDueBasis(), row.getDueDays())
                ));
            }
        }
        Draft.Party party = compare && read != null
                ? new Draft.Party(read.client(), read.inn(), read.kpp(), read.ogrn(), read.clientAddress(), read.signatory())
                : new Draft.Party(contract.getClientName(), contract.getClientInn(), contract.getClientKpp(), contract.getClientOgrn(), contract.getClientAddress(), contract.getSignatory());
        String address = compare && read != null ? read.objectAddress() : contract.getObjectAddress();
        return new Draft(
                contract.getId(),
                compare && read != null ? read.number() : contract.getNumber(),
                read == null ? (contract.getSignedOn() == null ? null : contract.getSignedOn().toString()) : read.date(),
                compare && read != null ? read.subject() : contract.getSubject(),
                compare && read != null ? read.amount() : contract.getAmount(),
                compare && read != null ? read.vat() : contract.getVat(),
                false,
                read == null ? null : read.paragraphs(),
                contract.isConfirmed() ? contract.getClientId() : null,
                party,
                new Draft.Place(address),
                steps,
                compare ? new Draft.Compare(
                        new Draft.MoneyChange(contract.getAmount(), read == null ? contract.getAmount() : read.amount()),
                        new Draft.TextChange(scheduleText(contract), scheduleText(read))
                ) : null,
                confidence(read),
                source(read),
                works.of(contract.getId())
        );
    }

    private static Draft.Rule rule(String basis, Integer days) {
        return basis == null ? null : new Draft.Rule(basis, days);
    }

    private static String scheduleText(ContractEntity contract) {
        StringBuilder text = new StringBuilder();
        for (ScheduleEntity step : contract.getSchedule()) {
            if (!text.isEmpty()) {
                text.append("; ");
            }
            text.append(step.getTitle()).append(' ');
            text.append(step.getDueOn() != null ? step.getDueOn() : actText(step.getDueBasis(), step.getDueDays()));
        }
        return text.toString();
    }

    private static String scheduleText(ContractText.Read read) {
        if (read == null) {
            return "";
        }
        StringBuilder text = new StringBuilder();
        for (ContractText.Row row : read.schedule()) {
            if (!text.isEmpty()) {
                text.append("; ");
            }
            text.append(row.title()).append(' ').append(actText(row.dueBasis(), row.dueDays()));
        }
        return text.toString();
    }

    private static String actText(String basis, Integer days) {
        if (!"act".equals(basis)) {
            return "—";
        }
        return days == null ? "по акту" : "по акту, " + days + " банк. дн.";
    }

    private static Map<String, String> confidence(ContractText.Read read) {
        if (read == null) {
            return null;
        }
        Map<String, String> marks = new LinkedHashMap<>();
        marks.put("number", "high");
        marks.put("date", "none");
        marks.put("subject", read.subject() == null ? "none" : "high");
        marks.put("amount", "high");
        marks.put("vat", read.vat() == null ? "none" : "high");
        marks.put("client.name", "high");
        marks.put("client.inn", read.inn() == null ? "none" : "high");
        marks.put("client.kpp", read.kpp() == null ? "none" : "high");
        marks.put("client.ogrn", read.ogrn() == null ? "none" : "high");
        marks.put("client.address", read.clientAddress() == null ? "none" : "high");
        marks.put("client.signatory", read.signatory() == null ? "none" : "check");
        marks.put("object.address", read.objectAddress() == null ? "none" : "high");
        for (int i = 0; i < read.schedule().size(); i++) {
            marks.put("schedule." + i + ".amount", "high");
        }
        return marks;
    }

    private static Map<String, Draft.Source> source(ContractText.Read read) {
        if (read == null) {
            return null;
        }
        Map<String, Draft.Source> marks = new LinkedHashMap<>();
        mark(marks, read.paragraphs(), "number", read.number());
        mark(marks, read.paragraphs(), "subject", read.subject() == null ? null : read.subject().substring(0, Math.min(24, read.subject().length())));
        markAmount(marks, read);
        mark(marks, read.paragraphs(), "client.name", read.client());
        mark(marks, read.paragraphs(), "client.inn", read.inn());
        mark(marks, read.paragraphs(), "object.address", read.objectAddress() == null ? null : "на объекте");
        return marks;
    }

    private static void markAmount(Map<String, Draft.Source> marks, ContractText.Read read) {
        if (read.amount() == null || read.paragraphs() == null) {
            return;
        }
        String digits = read.amount().stripTrailingZeros().toPlainString();
        for (int i = 0; i < read.paragraphs().size(); i++) {
            String folded = read.paragraphs().get(i).replace(" ", "").replace("\u00A0", "");
            if (folded.contains(digits)) {
                marks.put("amount", new Draft.Source(i, null));
                return;
            }
        }
    }

    private static void mark(Map<String, Draft.Source> marks, List<String> paragraphs, String key, String snippet) {
        if (snippet == null || paragraphs == null) {
            return;
        }
        for (int i = 0; i < paragraphs.size(); i++) {
            if (paragraphs.get(i).contains(snippet)) {
                marks.put(key, new Draft.Source(i, null));
                return;
            }
        }
    }

    private static LocalDate date(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (Exception exception) {
            return null;
        }
    }

    private static String blank(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    record BuildBody(
            Long clientId,
            String number,
            String date,
            String subject,
            ConfirmBody.Place object,
            List<ContractWorks.BuildLine> lines
    ) {
    }

    record Built(Long id, String number, String status, Files files) {
        record Files(String pdf, String docx) {
        }
    }

    record SignBody(Boolean signed) {
    }

    record Signed(Long id, String status) {
    }

    record ConfirmBody(
            String number,
            BigDecimal amount,
            String date,
            String subject,
            BigDecimal vat,
            Long clientId,
            Long leadId,
            Party client,
            Place object,
            List<Row> schedule,
            List<ContractWorks.Line> works,
            String reason
    ) {
        record Party(String name, String inn, String kpp, String ogrn, String address, String signatory) {
        }

        record Place(String address) {
        }

        record Row(String title, BigDecimal amount, LocalDate due, String kind, DueRule dueRule) {
        }

        record DueRule(String basis, Integer businessDays) {
        }
    }

    record PayBody(Long scheduleId, BigDecimal amount, LocalDate date, String method) {
    }

    record Draft(
            Long id,
            String number,
            String date,
            String subject,
            BigDecimal amount,
            BigDecimal vat,
            boolean scan,
            List<String> paragraphs,
            Long clientId,
            Party client,
            Place object,
            List<Step> schedule,
            Compare compare,
            Map<String, String> confidence,
            Map<String, Source> source,
            List<ContractWorks.Line> works
    ) {
        record Party(String name, String inn, String kpp, String ogrn, String address, String signatory) {
        }

        record Place(String address) {
        }

        record Step(Long id, String title, BigDecimal amount, LocalDate due, String kind, Rule dueRule) {
        }

        record Rule(String basis, Integer businessDays) {
        }

        record Compare(MoneyChange amount, TextChange schedule) {
        }

        record MoneyChange(BigDecimal was, BigDecimal now) {
        }

        record TextChange(String was, String now) {
        }

        record Source(Integer paragraph, Integer page) {
        }
    }
}
