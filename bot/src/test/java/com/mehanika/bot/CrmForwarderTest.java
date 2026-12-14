package com.mehanika.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.mehanika.bot.Jsons;
import com.mehanika.bot.catalog.CatalogRepository;
import com.mehanika.bot.dialog.Dialog;
import tools.jackson.databind.JsonNode;
import com.mehanika.bot.lead.CrmForwarder;
import com.mehanika.bot.lead.CrmLeadSink;
import com.mehanika.bot.lead.LeadFacts;
import com.mehanika.bot.lead.LeadPhoto;
import com.mehanika.bot.lead.TelegramProfile;
import com.mehanika.bot.lead.LeadStore;
import com.sun.net.httpserver.HttpServer;

class CrmForwarderTest {
    @Test
    void postsNamePhoneAndObjectTypeWithTheLeadToken() throws IOException {
        List<String> bodies = new ArrayList<>();
        List<String> tokens = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/leads", exchange -> {
            tokens.add(exchange.getRequestHeaders().getFirst("X-Lead-Token"));
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] ok = "{\"id\":1}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, ok.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ok);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/leads";
            Path marker = Files.createTempFile("crm", ".crm");
            CrmForwarder forwarder = new CrmForwarder(url, "test-lead-token", marker);
            assertEquals(CrmLeadSink.Result.SENT, forwarder.forward("Иван", "+7 (900) 000-00-00", "Квартира"));
            assertEquals(List.of("test-lead-token"), tokens);
            assertTrue(bodies.get(0).contains("\"source\":\"telegram\""));
            assertTrue(bodies.get(0).contains("\"objectType\":\"Квартира\""));
            assertTrue(!bodies.get(0).contains("Вилка"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void deliverPostsAccountAndBothPhotoSlots() throws IOException {
        List<String> paths = new ArrayList<>();
        List<String> types = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/leads", exchange -> {
            String path = exchange.getRequestURI().getPath();
            paths.add(path);
            byte[] request = exchange.getRequestBody().readAllBytes();
            if (path.endsWith("/photos") || path.endsWith("/telegram-photo")) {
                String payload = new String(request, StandardCharsets.ISO_8859_1);
                types.add(payload.contains("filename=\"photo.jpg\"") ? "photo.jpg" : "other");
            } else {
                String json = new String(request, StandardCharsets.UTF_8);
                types.add(json.contains("\"username\":\"anna\"")
                        && json.contains("\"firstName\":\"Анна\"")
                        && json.contains("\"section\":\"both\"")
                        && json.contains("\"floorArea\":40.0")
                        && json.contains("\"city\":\"Казань\"")
                        && json.contains("\"packageCode\":\"paint\"")
                        && json.contains("\"chase\":false")
                        && !json.contains("Вилка")
                        && !json.contains("заглушка")
                        ? "account" : "lead");
            }
            byte[] ok = "{\"id\":7}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, ok.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ok);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/leads";
            CrmForwarder forwarder = new CrmForwarder(url, "test-lead-token", Files.createTempFile("crm", ".crm"));
            byte[] jpeg = new byte[] {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 1, 2, 3};
            assertEquals(CrmLeadSink.Result.SENT, forwarder.deliver(
                    "Анна", "9000000000", "Квартира",
                    new LeadFacts("both", 40.0, "standard", "new", "paint", List.of("screed"), "Казань",
                            12, 4, 0, 2, false, 2.7, null, null),
                    new TelegramProfile(42, "anna", "Анна", "", "коротко", new LeadPhoto("image/jpeg", jpeg)),
                    List.of(new LeadPhoto("image/jpeg", jpeg))));
            assertEquals(List.of("/api/leads", "/api/leads/7/photos", "/api/leads/7/telegram-photo"), paths);
            assertEquals(List.of("account", "photo.jpg", "photo.jpg"), types);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void crmOutageDoesNotCancelTheClientReply() throws IOException {
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/leads", exchange -> {
            calls.incrementAndGet();
            byte[] body = "{\"error\":\"token\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        try {
            Path leads = Files.createTempFile("leads", ".jsonl");
            Path marker = Files.createTempFile("crm", ".crm");
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/leads";
            CrmForwarder forwarder = new CrmForwarder(url, "test-lead-token", marker);
            Dialog dialog = new Dialog(new CatalogRepository("file:src/main/resources/prices.json"), new LeadStore(leads), 77L, forwarder);
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "/start"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "sec:finish"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "ob:flat"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "cd:new"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "Казань"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "gr:economy"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "10"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "fm:paint"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "Иван"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "9000000000"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "ph:done"));
            String reply = dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "ok:1"))
                    .stream()
                    .filter(out -> out instanceof com.mehanika.bot.telegram.Out.Send)
                    .map(out -> ((com.mehanika.bot.telegram.Out.Send) out).html())
                    .reduce("", (a, b) -> a + b);
            assertTrue(reply.contains("Заявку записал."));
            assertEquals(1, calls.get());
            assertEquals(1, Files.readAllLines(leads).size());
            assertEquals(0, Files.readAllLines(marker).size());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retryAfterOutageSendsTheDialogWithoutTheEstimate() throws IOException {
        List<String> bodies = new ArrayList<>();
        AtomicInteger calls = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/leads", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int status = calls.incrementAndGet() == 1 ? 500 : 201;
            byte[] ok = "{\"id\":9}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, ok.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ok);
            }
        });
        server.start();
        try {
            Path leads = Files.createTempFile("leads", ".jsonl");
            Path marker = Files.createTempFile("crm", ".crm");
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/leads";
            CrmForwarder forwarder = new CrmForwarder(url, "test-lead-token", marker);
            CatalogRepository catalogs = new CatalogRepository("file:src/main/resources/prices.json");
            Dialog dialog = new Dialog(catalogs, new LeadStore(leads), 77L, forwarder);
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "/start"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "sec:finish"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "ob:flat"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "cd:new"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "Казань"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "gr:economy"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "10"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "fm:paint"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "Иван"));
            dialog.onMessage(new com.mehanika.bot.dialog.InMessage(42, 1, 42, "tester", "9000000000"));
            dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "ph:done"));
            String reply = dialog.onCallback(new com.mehanika.bot.dialog.InCallback(42, 1, 42, "tester", "cb", "ok:1"))
                    .stream()
                    .filter(out -> out instanceof com.mehanika.bot.telegram.Out.Send)
                    .map(out -> ((com.mehanika.bot.telegram.Out.Send) out).html())
                    .reduce("", (a, b) -> a + b);
            assertTrue(reply.contains("Заявку записал."));
            assertEquals(0, Files.readAllLines(marker).size());
            JsonNode live = Jsons.MAPPER.readTree(bodies.get(0));
            assertEquals("finish", live.path("section").asText());
            assertFalse(bodies.get(0).contains("Вилка"));
            assertFalse(bodies.get(0).contains("заглушка"));

            forwarder.replay(leads, key -> {
                String label = catalogs.current().objects().get(key);
                return label == null || label.isBlank() ? key : label;
            });
            assertEquals(2, bodies.size());
            JsonNode again = Jsons.MAPPER.readTree(bodies.get(1));
            assertEquals("finish", again.path("section").asText());
            assertEquals("Казань", again.path("city").asText());
            assertEquals("Квартира", again.path("objectType").asText());
            assertEquals("paint", again.path("packageCode").asText());
            assertEquals("economy", again.path("grade").asText());
            assertEquals("new", again.path("condition").asText());
            assertEquals(10.0, again.path("floorArea").asDouble());
            assertTrue(again.path("heightM").isNull());
            assertTrue(again.path("works").isArray());
            assertEquals("screed", again.path("works").get(0).asText());
            assertTrue(again.path("card").isMissingNode());
            assertEquals(42, again.path("telegram").path("id").asLong());
            assertFalse(bodies.get(1).contains("Вилка"));
            assertFalse(bodies.get(1).contains("заглушка"));
            assertFalse(bodies.get(1).contains("Предварительный расчёт"));
            assertEquals(1, Files.readAllLines(marker).size());
            forwarder.replay(leads, key -> "Квартира");
            assertEquals(2, bodies.size());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void replayDropsTheCardAndKeepsACustomWorkList() throws IOException {
        List<String> bodies = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/leads", exchange -> {
            bodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] ok = "{\"id\":3}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(201, ok.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(ok);
            }
        });
        server.start();
        try {
            Path leads = Files.createTempFile("leads", ".jsonl");
            String row = "{\"created_at\":\"2026-11-23T18:00:00.000000Z\",\"tg_id\":42,\"tg_username\":\"anna\","
                    + "\"name\":\"Иван\",\"phone\":\"9000000000\",\"section\":\"both\",\"object_type\":\"flat\","
                    + "\"condition\":\"new\",\"city\":\"Казань\",\"grade\":\"standard\",\"floor_area\":40.0,"
                    + "\"finish_mode\":\"custom\",\"works\":[\"screed\"],\"electro\":12,\"water\":4,\"cameras\":0,"
                    + "\"lan\":2,\"chase\":false,\"height_m\":2.7,\"complex_items\":null,\"complex_note\":null,"
                    + "\"card\":\"Вилка: 1 ₽\\nЦены учебные: в прототипе стоит заглушка, не прайс компании.\"}";
            Files.writeString(leads, row + "\n");
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/leads";
            CrmForwarder forwarder = new CrmForwarder(url, "test-lead-token", Files.createTempFile("crm", ".crm"));
            forwarder.replay(leads, key -> "Квартира");
            JsonNode body = Jsons.MAPPER.readTree(bodies.get(0));
            assertEquals("both", body.path("section").asText());
            assertTrue(body.path("packageCode").isNull());
            assertEquals("screed", body.path("works").get(0).asText());
            assertEquals(2.7, body.path("heightM").asDouble());
            assertEquals(false, body.path("chase").asBoolean());
            assertEquals("anna", body.path("telegram").path("username").asText());
            assertTrue(body.path("card").isMissingNode());
            assertFalse(bodies.get(0).contains("Вилка"));
            assertFalse(bodies.get(0).contains("заглушка"));
        } finally {
            server.stop(0);
        }
    }
}
