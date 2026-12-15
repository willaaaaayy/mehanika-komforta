package ru.mehanikakomforta.finance;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
class ContractWorkCostTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private ContractWorks works;

    @Autowired
    private ContractWorkRepository rows;

    @Autowired
    private ContractRepository contracts;

    @AfterEach
    void removeFixture() {
        rows.deleteAll();
        contracts.deleteAll();
    }

    @Test
    void ksLineKeepsItsPriceAndDoesNotBorrowAnotherRate() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        MvcResult login = mvc.perform(post("/api/session")
                        .with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"test-admin-secret\"}"))
                .andExpect(status().isNoContent())
                .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        MvcResult created = mvc.perform(post("/api/contracts")
                        .with(csrf())
                        .session(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"number":"КС-себестоимость","amount":15000,"client":{"name":"ООО Тест строк","inn":"0000000000"},"object":{"address":"Тестовый адрес строк"},"schedule":[{"title":"Оплата","amount":15000,"kind":"final"}]}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.amount").value(15000))
                .andExpect(jsonPath("$.number").value("КС-себестоимость"))
                .andReturn();
        JsonMapper mapper = JsonMapper.builder().build();
        JsonNode draft = mapper.readTree(created.getResponse().getContentAsString());
        long contractId = draft.path("id").asLong();
        long clientId = draft.path("clientId").asLong();
        works.replace(contractId, clientId, List.of(
                new ContractWorks.Line("Врезка в стояк канализации", "усл", new BigDecimal("1.000"), new BigDecimal("15000.00")),
                new ContractWorks.Line("Стяжка пола", "м²", new BigDecimal("2"), new BigDecimal("1100"), new BigDecimal("50"))
        ), "черновая-сантехника.xlsx");
        String card = mvc.perform(get("/api/clients/" + clientId).session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amount").value(15000))
                .andExpect(jsonPath("$.contracts[0].number").value("КС-себестоимость"))
                .andExpect(jsonPath("$.contracts[0].amount").value(15000))
                .andReturn()
                .getResponse()
                .getContentAsString();
        JsonNode lines = mapper.readTree(card).path("contracts").path(0).path("works");
        assertEquals(2, lines.size());
        assertEquals("Врезка в стояк канализации", lines.path(0).path("title").asString());
        assertEquals(0, new BigDecimal("15000").compareTo(lines.path(0).path("price").decimalValue()));
        assertTrue(lines.path(0).path("cost").isMissingNode() || lines.path(0).path("cost").isNull());
        assertEquals(0, new BigDecimal("50").compareTo(lines.path(1).path("cost").decimalValue()));
        assertTrue(new BigDecimal("770").compareTo(lines.path(1).path("cost").decimalValue()) != 0);
        mvc.perform(get("/api/internal-rates?grade=standard").session(session))
                .andExpect(jsonPath("$.rates[?(@.workId=='screed')].clientPrice", org.hamcrest.Matchers.hasItem(1100)));
    }
}
