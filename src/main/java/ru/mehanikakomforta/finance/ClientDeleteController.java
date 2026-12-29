package ru.mehanikakomforta.finance;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import ru.mehanikakomforta.CrmProperties;
import ru.mehanikakomforta.clients.ClientAccess;
import ru.mehanikakomforta.clients.ClientEventRepository;
import ru.mehanikakomforta.clients.ClientFieldValueRepository;
import ru.mehanikakomforta.clients.ClientRepository;
import ru.mehanikakomforta.leads.ApiError;
import ru.mehanikakomforta.leads.LeadEntity;
import ru.mehanikakomforta.leads.LeadRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

@RestController
@Transactional
public class ClientDeleteController {

    private final ClientRepository clients;
    private final ClientEventRepository events;
    private final ClientFieldValueRepository fieldValues;
    private final LeadRepository leads;
    private final WorkObjectRepository objects;
    private final ContractRepository contracts;
    private final ContractWorkRepository works;
    private final ScheduleRepository schedule;
    private final PriceVersionRepository versions;
    private final PriceVersionLineRepository versionLines;
    private final ObjectPersonRepository people;
    private final ObjectActRepository acts;
    private final CrmProperties properties;

    public ClientDeleteController(
            ClientRepository clients,
            ClientEventRepository events,
            ClientFieldValueRepository fieldValues,
            LeadRepository leads,
            WorkObjectRepository objects,
            ContractRepository contracts,
            ContractWorkRepository works,
            ScheduleRepository schedule,
            PriceVersionRepository versions,
            PriceVersionLineRepository versionLines,
            ObjectPersonRepository people,
            ObjectActRepository acts,
            CrmProperties properties
    ) {
        this.clients = clients;
        this.events = events;
        this.fieldValues = fieldValues;
        this.leads = leads;
        this.objects = objects;
        this.contracts = contracts;
        this.works = works;
        this.schedule = schedule;
        this.versions = versions;
        this.versionLines = versionLines;
        this.people = people;
        this.acts = acts;
        this.properties = properties;
    }

    @DeleteMapping("/api/clients/{id}")
    public ResponseEntity<?> delete(@PathVariable long id) {
        if (!ClientAccess.canConvert()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(new ApiError("role"));
        }
        if (!clients.existsById(id)) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(new ApiError("id"));
        }
        for (LeadEntity lead : leads.findByClientId(id)) {
            lead.clearConversion();
            leads.save(lead);
        }
        for (ContractEntity contract : contracts.findByClientId(id)) {
            works.deleteByContractId(contract.getId());
            schedule.deleteByContractId(contract.getId());
            contracts.delete(contract);
            deleteContractFiles(contract.getId());
        }
        for (WorkObjectEntity object : objects.findByClientIdOrderById(id)) {
            people.deleteByObjectId(object.getId());
            acts.deleteByObjectId(object.getId());
            for (PriceVersionEntity version : versions.findByObjectIdOrderByVersionNoDesc(object.getId())) {
                versionLines.deleteByVersionId(version.getId());
                versions.delete(version);
            }
            objects.delete(object);
        }
        events.deleteAll(events.findByClientIdOrderByAtDesc(id));
        fieldValues.deleteAll(fieldValues.findByClientId(id));
        clients.deleteById(id);
        return ResponseEntity.noContent().build();
    }

    private void deleteContractFiles(Long contractId) {
        Path dir = Path.of(properties.contractDir());
        try {
            Files.deleteIfExists(dir.resolve(contractId + ".pdf"));
            Files.deleteIfExists(dir.resolve(contractId + ".docx"));
            Files.deleteIfExists(dir.resolve(String.valueOf(contractId)));
        } catch (IOException ignored) {
            // The client row is already removed; a leftover file must not roll the delete back.
        }
    }
}
