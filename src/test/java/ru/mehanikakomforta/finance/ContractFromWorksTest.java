package ru.mehanikakomforta.finance;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import ru.mehanikakomforta.CrmProperties;
import ru.mehanikakomforta.clients.ClientEntity;
import ru.mehanikakomforta.clients.ClientEventRepository;
import ru.mehanikakomforta.clients.ClientRepository;
import ru.mehanikakomforta.leads.LeadEntity;
import ru.mehanikakomforta.leads.LeadRepository;
import ru.mehanikakomforta.leads.LeadSource;
import ru.mehanikakomforta.leads.LeadStage;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class ContractFromWorksTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ContractWorks works;

    @Autowired
    private ContractWorkRepository rows;

    @Autowired
    private ContractRepository contracts;

    @Autowired
    private ClientRepository clients;

    @Autowired
    private ClientEventRepository events;

    @Autowired
    private LeadRepository leads;

    @Autowired
    private WorkObjectRepository objects;

    @Autowired
    private CrmProperties properties;

    @Autowired
    private ContractLinks links;

    @AfterEach
    void removeFixture() {
        List<ContractEntity> mine = contracts.findAll().stream()
                .filter(contract -> contract.getNumber().startsWith("ИСТОЧНИК-")
                        || contract.getNumber().startsWith("НОВЫЙ-")
                        || contract.getNumber().startsWith("СВОЙ-")
                        || contract.getNumber().startsWith("РОП-")
                        || contract.getNumber().startsWith("ИСПР-")
                        || contract.getNumber().startsWith("77-16-")
                        || contract.getNumber().startsWith("КРОНВЕРК-")
                        || contract.getNumber().startsWith("МЕДИЦИНА-"))
                .toList();
        for (ContractEntity contract : mine) {
            rows.deleteAll(rows.findByContractIdOrderByIdAsc(contract.getId()));
            Path dir = Path.of(properties.contractDir());
            try {
                Files.deleteIfExists(dir.resolve(contract.getId() + ".pdf"));
                Files.deleteIfExists(dir.resolve(contract.getId() + ".docx"));
                Files.deleteIfExists(dir.resolve(String.valueOf(contract.getId())));
            } catch (Exception ignored) {
                // A missing draft file does not keep the fixture.
            }
        }
        contracts.deleteAll(mine);
        objects.deleteAll(objects.findAll().stream()
                .filter(object -> "ул. Новая, 1".equals(object.getAddress())
                        || "ул. Источника, 1".equals(object.getAddress())
                        || "ул. Базы, 1".equals(object.getAddress())
                        || "ул. Своего, 1".equals(object.getAddress())
                        || "ул. Правки, 1".equals(object.getAddress())
                        || "ул. Контроля, 1".equals(object.getAddress()))
                .toList());
        List<ClientEntity> people = clients.findAll().stream()
                .filter(client -> "Источник прайса".equals(client.getName())
                        || "Новый заказчик".equals(client.getName())
                        || "Чужой объект".equals(client.getName())
                        || "ООО База".equals(client.getName())
                        || "Свой клиент".equals(client.getName())
                        || "Старый разбор".equals(client.getName())
                        || "Исправленный заказчик".equals(client.getName())
                        || "Контроль Кронверк".equals(client.getName())
                        || "Контроль Медицина".equals(client.getName()))
                .toList();
        for (ClientEntity client : people) {
            events.deleteAll(events.findByClientIdOrderByAtDesc(client.getId()));
        }
        clients.deleteAll(people);
        leads.deleteAll(leads.findAll().stream()
                .filter(lead -> "79004000040".equals(lead.getPhone())
                        || "79004000041".equals(lead.getPhone())
                        || "79004000042".equals(lead.getPhone()))
                .toList());
    }

    @Test
    void signedContractUsesTheSharedPriceAndLeavesTheLeadAlone() throws Exception {
        byte[] prices = Files.readAllBytes(pricesFile());
        MockMvc mvc = mvc();
        MockHttpSession session = director(mvc);
        MvcResult source = mvc.perform(post("/api/contracts")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"number":"ИСТОЧНИК-1","amount":1062500,"client":{"name":"Источник прайса","inn":"6450096705"},"object":{"address":"ул. Источника, 1"},"schedule":[{"title":"Оплата","amount":1062500,"kind":"final"}]}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode sourceDraft = JSON.readTree(source.getResponse().getContentAsString());
        long sourceId = sourceDraft.path("id").asLong();
        long sourceClientId = sourceDraft.path("clientId").asLong();
        works.replace(sourceId, sourceClientId, List.of(
                new ContractWorks.Line("Штукатурка откосов", "м²", new BigDecimal("10"), new BigDecimal("850.00"), new BigDecimal("100")),
                new ContractWorks.Line("Штукатурка откосов", "м²", new BigDecimal("4"), new BigDecimal("900.00")),
                new ContractWorks.Line("Грунтовка", "м²", new BigDecimal("1"), new BigDecimal("50.00"))
        ), "a.docx");
        List<ContractWorkEntity> stored = rows.findByContractIdOrderByIdAsc(sourceId);
        assertEquals(3, stored.size());
        List<Snap> before = snap(stored);
        LeadEntity lead = leads.save(new LeadEntity(Instant.now(), "Проверка", "79004000040", "Квартира", LeadSource.site));
        ClientEntity buyer = clients.save(new ClientEntity(Instant.now(), "company", "Новый заказчик", "current"));
        ClientEntity other = clients.save(new ClientEntity(Instant.now(), "company", "Чужой объект", "current"));
        long buyerObject = object(mvc, session, buyer.getId(), "ул. Новая, 1");
        long otherObject = object(mvc, session, other.getId(), "ул. Новая, 1");
        mvc.perform(patch("/api/objects/" + buyerObject)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"type\":\"дом\",\"area\":\"40\",\"status\":\"work\"}"))
                .andExpect(status().isOk());
        JsonNode catalog = catalog(mvc, session);
        assertEquals(3, count(catalog, "ИСТОЧНИК-1"));
        assertTrue(hasPrice(catalog, "ИСТОЧНИК-1", "850.00"));
        assertTrue(hasPrice(catalog, "ИСТОЧНИК-1", "900.00"));
        mvc.perform(post("/api/contracts/build")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":%d,"number":"НОВЫЙ-ПУСТО","leadId":%d,"lines":[{"title":"Уборка","unit":"усл","quantity":1,"price":null,"source":null}]}
                                """.formatted(buyer.getId(), lead.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("price"));
        mvc.perform(post("/api/contracts/build")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":%d,"number":"НОВЫЙ-ПУСТО","lines":[{"title":"Штукатурка откосов","unit":"м²","price":null,"source":{"contract":"ИСТОЧНИК-1","file":"a.docx","price":850,"client":"Источник прайса","inn":"6450096705"}}]}
                                """.formatted(buyer.getId())))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("quantity"));
        assertTrue(contracts.findByNumber("НОВЫЙ-ПУСТО").isEmpty());
        BigDecimal owedBefore = receivable(mvc, session);
        MvcResult created = mvc.perform(post("/api/contracts/build")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":%d,"number":"НОВЫЙ-1","date":"2026-12-16","leadId":%d,"amount":1,"object":{"address":"ул. Новая, 1"},"lines":[{"title":"Штукатурка откосов","unit":"м²","quantity":3,"price":null,"note":"второй этаж","source":{"contract":"ИСТОЧНИК-1","file":"a.docx","price":850,"client":"Источник прайса","inn":"6450096705"}},{"title":"Штукатурка откосов","unit":"м²","quantity":2,"price":900,"source":{"contract":"ИСТОЧНИК-1","file":"a.docx","price":850,"client":"Источник прайса","inn":"6450096705"}},{"title":"Доставка смеси","unit":"рейс","quantity":1,"price":4500,"source":null}]}
                                """.formatted(buyer.getId(), lead.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("draft"))
                .andExpect(jsonPath("$.number").value("НОВЫЙ-1"))
                .andExpect(jsonPath("$.files.pdf").value(org.hamcrest.Matchers.startsWith("/api/contracts/")))
                .andExpect(jsonPath("$.files.docx").value(org.hamcrest.Matchers.endsWith("format=docx")))
                .andReturn();
        JsonNode draft = JSON.readTree(created.getResponse().getContentAsString());
        long contractId = draft.path("id").asLong();
        ContractEntity storedDraft = contracts.findById(contractId).orElseThrow();
        assertFalse(storedDraft.isConfirmed());
        assertTrue(storedDraft.isFromWorks());
        assertNull(storedDraft.getLeadId());
        assertEquals(buyer.getId(), storedDraft.getClientId());
        assertEquals(0, new BigDecimal("8850.00").compareTo(storedDraft.getAmount()));
        assertEquals(3, count(catalog(mvc, session), "ИСТОЧНИК-1"));
        assertEquals(0, count(catalog(mvc, session), "НОВЫЙ-1"));
        assertEquals(0, owedBefore.compareTo(receivable(mvc, session)));
        assertNull(financeClient(mvc, session, buyer.getId()));
        mvc.perform(get("/api/clients/" + buyer.getId()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contracts").isEmpty())
                .andExpect(jsonPath("$.amount").isEmpty());
        mvc.perform(get("/api/objects/" + buyerObject).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contracts").isEmpty())
                .andExpect(jsonPath("$.area").value(40))
                .andExpect(jsonPath("$.status").value("work"));
        sameLead(lead.getId());
        sameSource(before);
        assertMoney("1062500", financeClient(mvc, session, sourceClientId).path("amount"));
        String pdf = text(mvc, session, contractId, "pdf");
        String docx = text(mvc, session, contractId, "docx");
        for (String line : List.of(
                "Заказчик: Новый заказчик",
                "Объект: ул. Новая, 1",
                "Штукатурка откосов | м² | 3 | 850.00 | 2550.00 | второй этаж",
                "Штукатурка откосов | м² | 2 | 900.00 | 1800.00",
                "Доставка смеси | рейс | 1 | 4500.00 | 4500.00",
                "Итого 8850.00"
        )) {
            assertTrue(pdf.contains(line), line);
            assertTrue(docx.contains(line), line);
        }
        assertFalse(pdf.contains("ПОДМЕНА"));
        assertFalse(docx.contains("Уборка"));
        Path pdfPath = Path.of(properties.contractDir()).resolve(contractId + ".pdf").toAbsolutePath().normalize();
        Path docxPath = Path.of(properties.contractDir()).resolve(contractId + ".docx").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(pdfPath));
        assertTrue(Files.isRegularFile(docxPath));
        assertFalse(pdfPath.startsWith(Path.of("").toAbsolutePath().normalize()));
        assertFalse(Files.exists(Path.of("index.html").toAbsolutePath().getParent().resolve(contractId + ".pdf")));
        mvc.perform(post("/api/contracts/build")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":%d,"number":"НОВЫЙ-1","lines":[{"title":"Ещё","unit":"шт","quantity":1,"price":10,"source":null}]}
                                """.formatted(buyer.getId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("duplicate"));
        mvc.perform(post("/api/contracts/" + sourceId + "/sign")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signed\":true}"))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/contracts/" + contractId + "/sign")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signed\":true}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/contracts/" + contractId + "/sign")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("confirmed"))
                .andExpect(jsonPath("$.id").value(contractId));
        assertEquals(0, new BigDecimal("8850.00").compareTo(receivable(mvc, session).subtract(owedBefore)));
        JsonNode buyerFinance = financeClient(mvc, session, buyer.getId());
        assertMoney("8850.00", buyerFinance.path("amount"));
        assertMoney("8850.00", buyerFinance.path("due"));
        assertTrue(buyerFinance.path("nextPayment").isNull() || buyerFinance.path("nextPayment").path("date").isNull());
        assertMoney("1062500", financeClient(mvc, session, sourceClientId).path("amount"));
        mvc.perform(get("/api/clients/" + buyer.getId()).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contracts[0].number").value("НОВЫЙ-1"))
                .andExpect(jsonPath("$.contracts[0].works[0].note").value("второй этаж"))
                .andExpect(jsonPath("$.due").value(8850));
        mvc.perform(get("/api/objects/" + buyerObject).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contracts[0].number").value("НОВЫЙ-1"))
                .andExpect(jsonPath("$.contracts[0].amount").value(8850))
                .andExpect(jsonPath("$.due").value(8850))
                .andExpect(jsonPath("$.area").value(40))
                .andExpect(jsonPath("$.type").value("дом"))
                .andExpect(jsonPath("$.status").value("work"));
        mvc.perform(get("/api/objects").param("client", String.valueOf(buyer.getId())).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/objects/" + otherObject).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contracts").isEmpty());
        assertEquals(3, count(catalog(mvc, session), "ИСТОЧНИК-1"));
        assertEquals(3, count(catalog(mvc, session), "НОВЫЙ-1"));
        sameSource(before);
        sameLead(lead.getId());
        assertTrue(events.findByClientIdOrderByAtDesc(buyer.getId()).stream()
                .anyMatch(event -> "contract".equals(event.getAction()) && event.getLeadId() == null));
        assertNull(contracts.findById(contractId).orElseThrow().getLeadId());
        mvc.perform(post("/api/contracts/" + contractId + "/sign")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signed\":true}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("signed"));
        mvc.perform(get("/api/objects").param("client", String.valueOf(buyer.getId())).session(session))
                .andExpect(jsonPath("$.length()").value(1));
        assertMoney("8850.00", financeClient(mvc, session, buyer.getId()).path("due"));
        mvc.perform(get("/api/clients/" + buyer.getId()).session(session))
                .andExpect(jsonPath("$.due").value(8850));
        mvc.perform(get("/api/objects/" + buyerObject).session(session))
                .andExpect(jsonPath("$.due").value(8850));
        sameSource(before);
        sameLead(lead.getId());
        assertMoney("1062500", financeClient(mvc, session, sourceClientId).path("amount"));
        mvc.perform(get("/api/clients/" + sourceClientId).session(session))
                .andExpect(jsonPath("$.contracts[0].amount").value(1062500))
                .andExpect(jsonPath("$.contracts[0].works[0].note").isEmpty());
        assertEquals(prices.length, Files.readAllBytes(pricesFile()).length);
        assertTrue(java.util.Arrays.equals(prices, Files.readAllBytes(pricesFile())));
    }

    @Test
    void rolesMatchContractUploadAndAManagerKeepsOnlyHisClient() throws Exception {
        MockMvc mvc = mvc();
        MockHttpSession session = director(mvc);
        MvcResult source = mvc.perform(post("/api/contracts")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"number":"СВОЙ-БАЗА","amount":100,"client":{"name":"ООО База"},"object":{"address":"ул. Базы, 1"},"schedule":[{"title":"Оплата","amount":100,"kind":"final"}]}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode sourceDraft = JSON.readTree(source.getResponse().getContentAsString());
        long sourceContract = sourceDraft.path("id").asLong();
        long baseClient = sourceDraft.path("clientId").asLong();
        works.replace(sourceContract, baseClient, List.of(
                new ContractWorks.Line("Покраска", "м²", new BigDecimal("1"), new BigDecimal("100.00"))
        ), "b.docx");
        long workId = rows.findByContractIdOrderByIdAsc(sourceContract).get(0).getId();
        String body = """
                {"clientId":%d,"number":"РОП-1","object":{"address":"ул. Базы, 1"},"lines":[{"title":"Покраска","unit":"м²","quantity":2,"price":null,"source":{"contract":"СВОЙ-БАЗА","file":"b.docx","price":100,"client":"ООО База"}}]}
                """.formatted(baseClient);
        mvc.perform(post("/api/contracts/build").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/contracts/build")
                        .with(csrf())
                        .with(user("books").roles("ACCOUNTANT"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("role"));
        mvc.perform(post("/api/contracts/build")
                        .with(csrf())
                        .with(user("mira").roles("MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("role"));
        mvc.perform(get("/api/contracts/price").param("format", "json").with(user("books").roles("ACCOUNTANT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rows[?(@.title=='Покраска')].price").exists());
        mvc.perform(get("/api/contracts/price").param("format", "json").with(user("est").roles("ESTIMATOR")))
                .andExpect(status().isForbidden());
        MvcResult rop = mvc.perform(post("/api/contracts/build")
                        .with(csrf())
                        .with(user("rop").roles("ROP"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("draft"))
                .andReturn();
        long ropId = JSON.readTree(rop.getResponse().getContentAsString()).path("id").asLong();
        assertEquals(0, new BigDecimal("200.00").compareTo(contracts.findById(ropId).orElseThrow().getAmount()));
        mvc.perform(post("/api/contracts/" + ropId + "/sign")
                        .with(csrf())
                        .with(user("rop").roles("ROP"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signed\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("confirmed"));
        assertNull(contracts.findById(ropId).orElseThrow().getLeadId());
        mvc.perform(get("/api/contracts/" + ropId + "/file").param("format", "pdf").with(user("books").roles("ACCOUNTANT")))
                .andExpect(status().isOk());
        mvc.perform(get("/api/contracts/" + ropId + "/file").param("format", "docx").with(user("mira").roles("MANAGER")))
                .andExpect(status().isForbidden());
        LeadEntity ownLead = leads.save(new LeadEntity(Instant.now(), "Свой", "79004000041", "Офис", LeadSource.site));
        ClientEntity own = new ClientEntity(Instant.now(), "person", "Свой клиент", "current");
        own = clients.save(own);
        own.fill("person", "Свой клиент", "79004000041", null, null, "ул. Своего, 1", ownLead.getId());
        own = clients.save(own);
        ownLead.converted(own.getId(), Instant.now(), "mira");
        ownLead = leads.save(ownLead);
        String ownBody = """
                {"clientId":%d,"number":"СВОЙ-1","object":{"address":"ул. Своего, 1"},"lines":[{"title":"Покраска","unit":"м²","quantity":4,"price":null,"source":{"contract":"СВОЙ-БАЗА","file":"b.docx","price":100,"client":"ООО База"}}]}
                """.formatted(own.getId());
        MvcResult ownDraft = mvc.perform(post("/api/contracts/build")
                        .with(csrf())
                        .with(user("mira").roles("MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(ownBody))
                .andExpect(status().isCreated())
                .andReturn();
        long ownId = JSON.readTree(ownDraft.getResponse().getContentAsString()).path("id").asLong();
        assertEquals(0, new BigDecimal("400.00").compareTo(contracts.findById(ownId).orElseThrow().getAmount()));
        mvc.perform(post("/api/contracts/" + ownId + "/sign")
                        .with(csrf())
                        .with(user("mira").roles("MANAGER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"signed\":true}"))
                .andExpect(status().isOk());
        mvc.perform(get("/api/contracts/" + ownId + "/file").param("format", "pdf").with(user("mira").roles("MANAGER")))
                .andExpect(status().isOk());
        LeadEntity after = leads.findById(ownLead.getId()).orElseThrow();
        assertEquals(LeadStage.new_, after.getStage());
        assertEquals(own.getId(), after.getClientId());
        assertNull(after.getWorksJson());
        assertNull(after.getFloorArea());
        assertEquals(LeadStage.new_, after.getStage());
        assertNull(contracts.findById(ownId).orElseThrow().getLeadId());
        ContractWorkEntity sourceRow = rows.findById(workId).orElseThrow();
        assertEquals("Покраска", sourceRow.getTitle());
        assertEquals(0, new BigDecimal("100.00").compareTo(sourceRow.getPrice()));
        assertEquals(0, new BigDecimal("1").compareTo(sourceRow.getQuantity()));
        JsonNode baseCard = JSON.readTree(mvc.perform(get("/api/clients/" + baseClient).session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        boolean baseKept = false;
        for (JsonNode contract : baseCard.path("contracts")) {
            if ("СВОЙ-БАЗА".equals(contract.path("number").asString())) {
                assertMoney("100", contract.path("amount"));
                baseKept = true;
            }
        }
        assertTrue(baseKept);
    }

    @Test
    void savedCorrectionReplacesTheParsedFileAndKeepsConfirmedRows() throws Exception {
        byte[] prices = Files.readAllBytes(pricesFile());
        MockMvc mvc = mvc();
        MockHttpSession session = director(mvc);
        long kronverk = control(mvc, session, "КРОНВЕРК-ФИКСТ", "1062500", "Контроль Кронверк", List.of(
                new ContractWorks.Line("Откос", "м²", new BigDecimal("1"), new BigDecimal("100")),
                new ContractWorks.Line("Проём", "проём", new BigDecimal("2"), new BigDecimal("200")),
                new ContractWorks.Line("Потолок", "м²", new BigDecimal("3"), new BigDecimal("300"))
        ));
        long medicine = control(mvc, session, "МЕДИЦИНА-ФИКСТ", "10759712.45", "Контроль Медицина", List.of(
                new ContractWorks.Line("Стена", "м²", new BigDecimal("4"), new BigDecimal("400")),
                new ContractWorks.Line("Пол", "м²", new BigDecimal("5"), new BigDecimal("500"))
        ));
        LeadEntity lead = leads.save(new LeadEntity(Instant.now(), "Проверка файла", "79004000042", "Квартира", LeadSource.site));
        byte[] docx = file("""
                ДОГОВОР № 77-16-1
                1.1. Штукатурка стен
                на объекте: старый адрес разбора
                Ориентировочная стоимость работ составляет 1 000 руб. 00 коп.
                авансовый платеж в размере 50% (500 руб. 00 коп.)
                после КС-2 и КС-3 в течение 30 банковских дней
                1) Штукатурка стен по маякам объём 10
                в абзаце 1) стоимость составляет 100 руб
                ЗАКАЗЧИК
                Старый разбор
                ИНН 6450096705
                ПОДРЯДЧИК
                """);
        MvcResult uploaded = mvc.perform(multipart("/api/contracts")
                        .file(new MockMultipartFile("file", "stary.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", docx))
                        .session(session)
                        .with(csrf()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.number").value("77-16-1"))
                .andExpect(jsonPath("$.amount").value(1000))
                .andExpect(jsonPath("$.works[0].quantity").value(10))
                .andExpect(jsonPath("$.works[0].price").value(100))
                .andExpect(jsonPath("$.schedule[1].dueRule.basis").value("act"))
                .andReturn();
        long id = JSON.readTree(uploaded.getResponse().getContentAsString()).path("id").asLong();
        String correction = """
                {"number":"ИСПР-7","date":"2026-12-16","amount":480,"client":{"name":"Исправленный заказчик","inn":"7700000000"},"object":{"address":"ул. Правки, 1"},"schedule":[{"title":"Этап","amount":480,"due":"2026-12-20","kind":"stage","dueRule":{"basis":"act","businessDays":30}}],"works":[{"title":"Штукатурка стен по маякам","unit":"м²","quantity":2,"price":250,"note":"исправлено"},{"title":"Доставка","unit":"рейс","note":"дописал"}]}
                """;
        mvc.perform(patch("/api/contracts/" + id)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correction.replace("\"amount\":480", "\"amount\":null")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("amount"));
        assertEquals(0, new BigDecimal("1000").compareTo(contracts.findById(id).orElseThrow().getAmount()));
        mvc.perform(patch("/api/contracts/" + id)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(correction))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value("ИСПР-7"))
                .andExpect(jsonPath("$.amount").value(480))
                .andExpect(jsonPath("$.client.name").value("Исправленный заказчик"))
                .andExpect(jsonPath("$.object.address").value("ул. Правки, 1"))
                .andExpect(jsonPath("$.schedule[0].due").value("2026-12-20"))
                .andExpect(jsonPath("$.schedule[0].dueRule").isEmpty())
                .andExpect(jsonPath("$.works[0].quantity").value(2))
                .andExpect(jsonPath("$.works[0].price").value(250))
                .andExpect(jsonPath("$.works[0].note").value("исправлено"))
                .andExpect(jsonPath("$.works[1].title").value("Доставка"))
                .andExpect(jsonPath("$.works[1].quantity").isEmpty())
                .andExpect(jsonPath("$.works[1].price").isEmpty());
        mvc.perform(get("/api/contracts/" + id).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value("ИСПР-7"))
                .andExpect(jsonPath("$.amount").value(480))
                .andExpect(jsonPath("$.works[1].note").value("дописал"));
        ContractText.Read raw = ContractText.read(Files.readAllBytes(Path.of(properties.contractDir()).resolve(String.valueOf(id))));
        assertEquals("77-16-1", raw.number());
        assertEquals(0, new BigDecimal("1000").compareTo(raw.amount()));
        links.rememberRules(contracts.findById(id).orElseThrow());
        ContractEntity kept = contracts.findById(id).orElseThrow();
        assertEquals("ИСПР-7", kept.getNumber());
        assertEquals(0, new BigDecimal("480").compareTo(kept.getAmount()));
        assertEquals(0, new BigDecimal("2").compareTo(rows.findByContractIdOrderByIdAsc(id).get(0).getQuantity()));
        assertNull(rows.findByContractIdOrderByIdAsc(id).get(1).getQuantity());
        assertNull(rows.findByContractIdOrderByIdAsc(id).get(1).getPrice());
        assertNull(kept.getLeadId());
        sameLead(lead.getId());
        assertMoney("480", financeClient(mvc, session, contracts.findById(id).orElseThrow().getClientId()).path("amount"));
        mvc.perform(get("/api/clients/" + contracts.findById(id).orElseThrow().getClientId()).session(session))
                .andExpect(jsonPath("$.contracts[0].number").value("ИСПР-7"))
                .andExpect(jsonPath("$.contracts[0].amount").value(480))
                .andExpect(jsonPath("$.contracts[0].works[1].title").value("Доставка"))
                .andExpect(jsonPath("$.objects[0].address").value("ул. Правки, 1"));
        assertTrue(contracts.findById(id).isPresent());
        assertFalse(contracts.findById(id).orElseThrow().isCancelled());
        mvc.perform(patch("/api/contracts/" + id)
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("reason"));
        assertTrue(contracts.findById(id).isPresent());
        assertFalse(contracts.findById(id).orElseThrow().isCancelled());
        assertEquals(3, rows.findByContractIdOrderByIdAsc(kronverk).size());
        assertEquals(2, rows.findByContractIdOrderByIdAsc(medicine).size());
        assertEquals(0, new BigDecimal("1062500").compareTo(contracts.findById(kronverk).orElseThrow().getAmount()));
        assertEquals(0, new BigDecimal("10759712.45").compareTo(contracts.findById(medicine).orElseThrow().getAmount()));
        sameLead(lead.getId());
        assertTrue(java.util.Arrays.equals(prices, Files.readAllBytes(pricesFile())));
    }

    private long control(MockMvc mvc, MockHttpSession session, String number, String amount, String name, List<ContractWorks.Line> lines) throws Exception {
        MvcResult created = mvc.perform(post("/api/contracts")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"number":"%s","amount":%s,"client":{"name":"%s"},"object":{"address":"ул. Контроля, 1"},"schedule":[{"title":"Оплата","amount":%s,"kind":"final"}]}
                                """.formatted(number, amount, name, amount)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode draft = JSON.readTree(created.getResponse().getContentAsString());
        works.replace(draft.path("id").asLong(), draft.path("clientId").asLong(), lines, "kontrol.docx");
        return draft.path("id").asLong();
    }

    private static byte[] file(String text) throws Exception {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (String line : text.strip().split("\\R")) {
                document.createParagraph().createRun().setText(line);
            }
            document.write(out);
            return out.toByteArray();
        }
    }

    private void sameLead(long id) {
        LeadEntity lead = leads.findById(id).orElseThrow();
        assertEquals(LeadStage.new_, lead.getStage());
        assertNull(lead.getClientId());
        assertNull(lead.getWorksJson());
        assertNull(lead.getFloorArea());
    }

    private void sameSource(List<Snap> before) {
        for (Snap snap : before) {
            ContractWorkEntity row = rows.findById(snap.id()).orElseThrow();
            assertEquals(snap.title(), row.getTitle());
            assertEquals(snap.unit(), row.getUnit());
            assertEquals(0, snap.quantity().compareTo(row.getQuantity()));
            assertEquals(0, snap.price().compareTo(row.getPrice()));
            if (snap.cost() == null) {
                assertNull(row.getCost());
            } else {
                assertEquals(0, snap.cost().compareTo(row.getCost()));
            }
            assertNull(row.getNote());
            assertEquals(snap.file(), row.getSourceName());
            assertEquals(snap.contractId(), row.getContractId());
            assertEquals(snap.clientId(), row.getClientId());
        }
        assertMoney("1062500", JSON.valueToTree(contracts.findByNumber("ИСТОЧНИК-1").orElseThrow().getAmount()));
    }

    private static List<Snap> snap(List<ContractWorkEntity> rows) {
        List<Snap> snaps = new ArrayList<>();
        for (ContractWorkEntity row : rows) {
            snaps.add(new Snap(
                    row.getId(),
                    row.getTitle(),
                    row.getUnit(),
                    row.getQuantity(),
                    row.getPrice(),
                    row.getCost(),
                    row.getSourceName(),
                    row.getContractId(),
                    row.getClientId()
            ));
        }
        return snaps;
    }

    private JsonNode catalog(MockMvc mvc, MockHttpSession session) throws Exception {
        return JSON.readTree(mvc.perform(get("/api/contracts/price").param("format", "json").session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
    }

    private static int count(JsonNode catalog, String number) {
        int count = 0;
        for (JsonNode line : catalog.path("rows")) {
            if (number.equals(line.path("contract").asString())) {
                count++;
            }
        }
        return count;
    }

    private static boolean hasPrice(JsonNode catalog, String contract, String price) {
        for (JsonNode line : catalog.path("rows")) {
            if (contract.equals(line.path("contract").asString())
                    && new BigDecimal(price).compareTo(line.path("price").decimalValue()) == 0) {
                return true;
            }
        }
        return false;
    }

    private BigDecimal receivable(MockMvc mvc, MockHttpSession session) throws Exception {
        JsonNode finance = JSON.readTree(mvc.perform(get("/api/finance").session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        return finance.path("totals").path("receivable").decimalValue();
    }

    private JsonNode financeClient(MockMvc mvc, MockHttpSession session, long clientId) throws Exception {
        JsonNode finance = JSON.readTree(mvc.perform(get("/api/finance").session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString());
        for (JsonNode row : finance.path("clients")) {
            if (String.valueOf(clientId).equals(row.path("id").asString())) {
                return row;
            }
        }
        return null;
    }

    private String text(MockMvc mvc, MockHttpSession session, long id, String format) throws Exception {
        byte[] bytes = mvc.perform(get("/api/contracts/" + id + "/file").param("format", format).session(session))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsByteArray();
        if ("pdf".equals(format)) {
            assertEquals('%', (char) bytes[0]);
            try (PDDocument document = Loader.loadPDF(bytes)) {
                return new PDFTextStripper().getText(document);
            }
        }
        assertEquals('P', (char) bytes[0]);
        assertEquals('K', (char) bytes[1]);
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            StringBuilder text = new StringBuilder();
            for (XWPFParagraph paragraph : document.getParagraphs()) {
                text.append(paragraph.getText()).append('\n');
            }
            return text.toString();
        }
    }

    private long object(MockMvc mvc, MockHttpSession session, long clientId, String address) throws Exception {
        MvcResult created = mvc.perform(post("/api/objects")
                        .session(session)
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"clientId":%d,"address":"%s"}
                                """.formatted(clientId, address)))
                .andExpect(status().isCreated())
                .andReturn();
        return JSON.readTree(created.getResponse().getContentAsString()).path("id").asLong();
    }

    private static void assertMoney(String expected, JsonNode node) {
        assertFalse(node.isMissingNode() || node.isNull());
        assertEquals(0, new BigDecimal(expected).compareTo(node.decimalValue()), node.toString());
    }

    private static Path pricesFile() {
        Path direct = Path.of("src/main/resources/policies/prices.json");
        if (Files.exists(direct)) {
            return direct;
        }
        return Path.of("repos/mehanika-komforta/src/main/resources/policies/prices.json");
    }

    private MockHttpSession director(MockMvc mvc) throws Exception {
        MvcResult login = mvc.perform(post("/api/session")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"test-admin-secret\"}"))
                .andExpect(status().isNoContent())
                .andReturn();
        return (MockHttpSession) login.getRequest().getSession(false);
    }

    private MockMvc mvc() {
        return MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    private record Snap(
            Long id,
            String title,
            String unit,
            BigDecimal quantity,
            BigDecimal price,
            BigDecimal cost,
            String file,
            Long contractId,
            Long clientId
    ) {
    }
}
