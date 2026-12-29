package ru.mehanikakomforta.finance;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import ru.mehanikakomforta.clients.ClientAccess;
import ru.mehanikakomforta.leads.ApiError;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

@RestController
@Transactional
class ObjectCrewController {

    private final WorkObjectRepository objects;
    private final ExpenseRepository expenses;
    private final ObjectPersonRepository people;
    private final ObjectActRepository acts;

    ObjectCrewController(
            WorkObjectRepository objects,
            ExpenseRepository expenses,
            ObjectPersonRepository people,
            ObjectActRepository acts
    ) {
        this.objects = objects;
        this.expenses = expenses;
        this.people = people;
        this.acts = acts;
    }

    @GetMapping("/api/objects/{id}/crew")
    ResponseEntity<?> crew(@PathVariable long id) {
        if (!ClientAccess.signedIn()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
        }
        if (!ClientAccess.canReadClients()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        WorkObjectEntity object = objects.findById(id).orElse(null);
        if (object == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        return ResponseEntity.ok(view(object));
    }

    @PutMapping("/api/objects/{id}/people")
    ResponseEntity<?> savePeople(@PathVariable long id, @RequestBody PeopleBody body) {
        ResponseEntity<?> denied = denyWrite(id);
        if (denied != null) {
            return denied;
        }
        people.deleteByObjectId(id);
        List<PersonRow> rows = body == null || body.people() == null ? List.of() : body.people();
        for (PersonRow row : rows) {
            String name = blank(row == null ? null : row.name());
            if (name == null) {
                continue;
            }
            people.save(new ObjectPersonEntity(
                    id,
                    name,
                    blank(row.work()),
                    row.advance(),
                    row.finalPay(),
                    row.closed()
            ));
        }
        return ResponseEntity.ok(view(objects.findById(id).orElseThrow()));
    }

    @PutMapping("/api/objects/{id}/acts")
    ResponseEntity<?> saveActs(@PathVariable long id, @RequestBody ActsBody body) {
        ResponseEntity<?> denied = denyWrite(id);
        if (denied != null) {
            return denied;
        }
        acts.deleteByObjectId(id);
        List<ActRow> rows = body == null || body.acts() == null ? List.of() : body.acts();
        for (ActRow row : rows) {
            if (row == null || (row.sum() == null && blank(row.file()) == null)) {
                continue;
            }
            acts.save(new ObjectActEntity(id, row.sum(), blank(row.file())));
        }
        return ResponseEntity.ok(view(objects.findById(id).orElseThrow()));
    }

    private ResponseEntity<?> denyWrite(long id) {
        if (!ClientAccess.signedIn()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(new ApiError("auth"));
        }
        if (!ClientAccess.canConvert()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        if (!objects.existsById(id)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        return null;
    }

    private CrewView view(WorkObjectEntity object) {
        List<ExpenseLine> expenseRows = new ArrayList<>();
        BigDecimal cost = null;
        String address = object.getAddress();
        for (ExpenseEntity expense : expenses.findAllByOrderBySpentOnDesc()) {
            if (expense.isCancelled() || !"object".equals(expense.getKind())) {
                continue;
            }
            if (address == null || !address.equals(expense.getObjectName())) {
                continue;
            }
            expenseRows.add(new ExpenseLine(
                    expense.getId(),
                    expense.getSpentOn() == null ? null : expense.getSpentOn().toString(),
                    expense.getSupplier(),
                    expense.getAmount()
            ));
            if (expense.getAmount() != null) {
                cost = cost == null ? expense.getAmount() : cost.add(expense.getAmount());
            }
        }
        List<PersonRow> personRows = people.findByObjectIdOrderById(object.getId()).stream()
                .map(row -> new PersonRow(row.getId(), row.getName(), row.getWork(), row.getAdvance(), row.getFinalPay(), row.isClosed()))
                .toList();
        List<ActRow> actRows = acts.findByObjectIdOrderById(object.getId()).stream()
                .map(row -> new ActRow(row.getId(), row.getAmount(), row.getFileName()))
                .toList();
        BigDecimal actSum = null;
        for (ActRow row : actRows) {
            if (row.sum() != null) {
                actSum = actSum == null ? row.sum() : actSum.add(row.sum());
            }
        }
        BigDecimal profit = actSum == null ? null : actSum.subtract(cost == null ? BigDecimal.ZERO : cost);
        return new CrewView(expenseRows, personRows, actRows, cost, actSum, profit);
    }

    private static String blank(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    record ExpenseLine(Long id, String date, String title, BigDecimal amount) {
    }

    record PersonRow(Long id, String name, String work, BigDecimal advance, BigDecimal finalPay, boolean closed) {
    }

    record ActRow(Long id, BigDecimal sum, String file) {
    }

    record PeopleBody(List<PersonRow> people) {
    }

    record ActsBody(List<ActRow> acts) {
    }

    record CrewView(
            List<ExpenseLine> expenses,
            List<PersonRow> people,
            List<ActRow> acts,
            BigDecimal cost,
            BigDecimal actsSum,
            BigDecimal profit
    ) {
    }
}
