package com.mehanika.bot.lead;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.mehanika.bot.BotSettings;
import com.mehanika.bot.Jsons;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

@Component
public class CrmForwarder implements CrmLeadSink {
    private static final Logger log = LoggerFactory.getLogger(CrmForwarder.class);

    private final String url;
    private final String token;
    private final Path marker;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    private final Object lock = new Object();

    @Autowired
    public CrmForwarder(BotSettings settings) {
        this(settings.crmUrl(), settings.leadToken(), markerNear(settings.leadsPath()));
    }

    public CrmForwarder(String url, String token, Path marker) {
        this.url = url == null ? "" : url.trim();
        this.token = token == null ? "" : token.trim();
        this.marker = marker;
    }

    @Override
    public CrmLeadSink.Result forward(String name, String phone, String objectType) {
        return postLead(name, phone, objectType, null, null).result();
    }

    @Override
    public CrmLeadSink.Result deliver(String name, String phone, String objectType, LeadFacts facts, TelegramProfile profile, List<LeadPhoto> photos) {
        Posted posted = postLead(name, phone, objectType, facts, profile);
        if (posted.result() != CrmLeadSink.Result.SENT || posted.id() < 0) {
            return posted.result();
        }
        if (photos != null) {
            for (LeadPhoto photo : photos) {
                upload(posted.id(), "/photos", photo);
            }
        }
        if (profile != null) {
            upload(posted.id(), "/telegram-photo", profile.photo());
        }
        return CrmLeadSink.Result.SENT;
    }

    private Posted postLead(String name, String phone, String objectType, LeadFacts facts, TelegramProfile profile) {
        if (url.isBlank() || token.isBlank()) {
            return new Posted(CrmLeadSink.Result.UNAVAILABLE, -1);
        }
        String cleanName = name == null ? "" : name.strip();
        String cleanPhone = phone == null ? "" : phone.strip();
        String cleanObject = objectType == null ? "" : objectType.strip();
        if (cleanName.length() < 2 || cleanPhone.isBlank() || cleanObject.length() < 2) {
            return new Posted(CrmLeadSink.Result.REJECTED, -1);
        }
        ObjectNode body = Jsons.MAPPER.createObjectNode();
        body.put("name", cleanName);
        body.put("phone", cleanPhone);
        body.put("objectType", cleanObject);
        body.put("source", "telegram");
        if (facts != null) {
            putText(body, "section", facts.section());
            putDecimal(body, "floorArea", facts.floorArea());
            putText(body, "grade", facts.grade());
            putText(body, "condition", facts.condition());
            putText(body, "packageCode", facts.packageCode());
            putList(body, "works", facts.works());
            putText(body, "city", facts.city());
            putInt(body, "electro", facts.electro());
            putInt(body, "water", facts.water());
            putInt(body, "cameras", facts.cameras());
            putInt(body, "lan", facts.lan());
            putBoolean(body, "chase", facts.chase());
            putDecimal(body, "heightM", facts.heightM());
            putList(body, "complexItems", facts.complexItems());
            putText(body, "complexNote", facts.complexNote());
        }
        if (profile != null) {
            ObjectNode telegram = body.putObject("telegram");
            telegram.put("id", profile.id());
            telegram.put("username", username(profile.username()));
            telegram.put("firstName", clip(profile.firstName(), 64));
            telegram.put("lastName", clip(profile.lastName(), 64));
            telegram.put("bio", clip(profile.bio(), 70));
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(3))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("X-Lead-Token", token)
                    .POST(HttpRequest.BodyPublishers.ofString(Jsons.MAPPER.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            if (status >= 200 && status < 300) {
                long id = -1;
                try {
                    id = Jsons.MAPPER.readTree(response.body()).path("id").asLong(-1);
                } catch (RuntimeException ignored) {
                    id = -1;
                }
                log.info("crm lead forwarded");
                return new Posted(CrmLeadSink.Result.SENT, id);
            }
            if (status >= 400 && status < 500) {
                log.warn("crm forward rejected (http {})", status);
                return new Posted(CrmLeadSink.Result.REJECTED, -1);
            }
            log.warn("crm forward unavailable (http {})", status);
            return new Posted(CrmLeadSink.Result.UNAVAILABLE, -1);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("crm forward unavailable ({})", ex.getClass().getSimpleName());
            return new Posted(CrmLeadSink.Result.UNAVAILABLE, -1);
        } catch (Exception ex) {
            log.warn("crm forward unavailable ({})", ex.getClass().getSimpleName());
            return new Posted(CrmLeadSink.Result.UNAVAILABLE, -1);
        }
    }

    private void upload(long leadId, String suffix, LeadPhoto photo) {
        if (photo == null || photo.bytes() == null || photo.bytes().length == 0 || photo.bytes().length > LeadPhoto.MAX_BYTES) {
            return;
        }
        String type = LeadPhoto.sniff(photo.bytes());
        if (type == null) {
            return;
        }
        String boundary = "----Mehanika" + Long.toHexString(System.nanoTime());
        byte[] head = ("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"file\"; filename=\"" + LeadPhoto.filename(type) + "\"\r\n"
                + "Content-Type: " + type + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] tail = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[head.length + photo.bytes().length + tail.length];
        System.arraycopy(head, 0, body, 0, head.length);
        System.arraycopy(photo.bytes(), 0, body, head.length, photo.bytes().length);
        System.arraycopy(tail, 0, body, head.length + photo.bytes().length, tail.length);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/" + leadId + suffix))
                    .timeout(Duration.ofSeconds(20))
                    .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                    .header("X-Lead-Token", token)
                    .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                    .build();
            HttpResponse<Void> response = http.send(request, HttpResponse.BodyHandlers.discarding());
            int status = response.statusCode();
            if (status < 200 || status >= 300) {
                log.warn("crm photo failed (http {})", status);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("crm photo failed ({})", ex.getClass().getSimpleName());
        } catch (Exception ex) {
            log.warn("crm photo failed ({})", ex.getClass().getSimpleName());
        }
    }

    private static void putText(ObjectNode body, String field, String value) {
        if (value == null) {
            body.putNull(field);
        } else {
            body.put(field, value);
        }
    }

    private static void putDecimal(ObjectNode body, String field, Double value) {
        if (value == null) {
            body.putNull(field);
        } else {
            body.put(field, value);
        }
    }

    private static void putInt(ObjectNode body, String field, Integer value) {
        if (value == null) {
            body.putNull(field);
        } else {
            body.put(field, value);
        }
    }

    private static void putBoolean(ObjectNode body, String field, Boolean value) {
        if (value == null) {
            body.putNull(field);
        } else {
            body.put(field, value);
        }
    }

    private static void putList(ObjectNode body, String field, List<String> values) {
        if (values == null) {
            body.putNull(field);
            return;
        }
        var array = body.putArray(field);
        for (String value : values) {
            array.add(value);
        }
    }

    private static String username(String value) {
        String cleaned = clip(value, 33);
        if (cleaned.startsWith("@")) {
            cleaned = cleaned.substring(1).strip();
        }
        return clip(cleaned, 32);
    }

    private static String clip(String value, int max) {
        String cleaned = value == null ? "" : value.strip();
        if (cleaned.length() <= max) {
            return cleaned;
        }
        int end = max;
        if (Character.isHighSurrogate(cleaned.charAt(end - 1))) {
            end--;
        }
        return cleaned.substring(0, Math.max(0, end));
    }

    private record Posted(CrmLeadSink.Result result, long id) {
    }

    @Override
    public void remember(String createdAt) {
        if (createdAt == null || createdAt.isBlank() || marker == null) {
            return;
        }
        synchronized (lock) {
            try {
                if (marker.getParent() != null) {
                    Files.createDirectories(marker.getParent());
                }
                Files.writeString(marker, createdAt + "\n", StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } catch (IOException ex) {
                log.warn("crm forward marker failed ({})", ex.getClass().getSimpleName());
            }
        }
    }

    public void replay(Path leadsFile, Function<String, String> objectLabel) {
        if (url.isBlank() || token.isBlank() || leadsFile == null || !Files.isRegularFile(leadsFile)) {
            return;
        }
        Set<String> sent = readMarker();
        try {
            for (String line : Files.readAllLines(leadsFile, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode row;
                try {
                    row = Jsons.MAPPER.readTree(line);
                } catch (RuntimeException ex) {
                    continue;
                }
                String createdAt = row.path("created_at").asText("");
                if (createdAt.isBlank() || sent.contains(createdAt)) {
                    continue;
                }
                String key = row.path("object_type").asText("");
                String label = objectLabel == null ? key : objectLabel.apply(key);
                CrmLeadSink.Result result = deliver(
                        row.path("name").asText(""),
                        row.path("phone").asText(""),
                        label == null || label.isBlank() ? key : label,
                        factsFrom(row),
                        profileFrom(row),
                        List.of());
                if (result == CrmLeadSink.Result.UNAVAILABLE) {
                    return;
                }
                remember(createdAt);
                sent.add(createdAt);
            }
        } catch (IOException ex) {
            log.warn("crm replay failed ({})", ex.getClass().getSimpleName());
        }
    }

    private Set<String> readMarker() {
        Set<String> sent = new HashSet<>();
        if (marker == null || !Files.isRegularFile(marker)) {
            return sent;
        }
        try {
            for (String line : Files.readAllLines(marker, StandardCharsets.UTF_8)) {
                if (!line.isBlank()) {
                    sent.add(line.strip());
                }
            }
        } catch (IOException ex) {
            log.warn("crm forward marker failed ({})", ex.getClass().getSimpleName());
        }
        return sent;
    }

    private static LeadFacts factsFrom(JsonNode row) {
        String finishMode = textOrNull(row.get("finish_mode"));
        String packageCode = "paint".equals(finishMode) || "turnkey".equals(finishMode) ? finishMode : null;
        return new LeadFacts(
                textOrNull(row.get("section")),
                decimalOrNull(row.get("floor_area")),
                textOrNull(row.get("grade")),
                textOrNull(row.get("condition")),
                packageCode,
                listOrNull(row.get("works")),
                textOrNull(row.get("city")),
                intOrNull(row.get("electro")),
                intOrNull(row.get("water")),
                intOrNull(row.get("cameras")),
                intOrNull(row.get("lan")),
                boolOrNull(row.get("chase")),
                decimalOrNull(row.get("height_m")),
                listOrNull(row.get("complex_items")),
                textOrNull(row.get("complex_note")));
    }

    private static TelegramProfile profileFrom(JsonNode row) {
        JsonNode id = row.get("tg_id");
        if (id == null || !id.isNumber()) {
            return null;
        }
        long tgId = id.longValue();
        if (tgId <= 0) {
            return null;
        }
        return new TelegramProfile(tgId, textOrNull(row.get("tg_username")), "", "", "", null);
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isTextual()) {
            return null;
        }
        String value = node.asText();
        return value.isBlank() ? null : value;
    }

    private static Double decimalOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isNumber()) {
            return null;
        }
        return node.doubleValue();
    }

    private static Integer intOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isNumber()) {
            return null;
        }
        return node.intValue();
    }

    private static Boolean boolOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isBoolean()) {
            return null;
        }
        return node.booleanValue();
    }

    private static List<String> listOrNull(JsonNode node) {
        if (node == null || node.isNull() || !node.isArray()) {
            return null;
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (item != null && item.isTextual()) {
                values.add(item.asText());
            }
        }
        return values;
    }

    private static Path markerNear(String leadsPath) {
        Path leads = Path.of(leadsPath == null || leadsPath.isBlank() ? "data/leads.jsonl" : leadsPath);
        Path parent = leads.getParent();
        Path name = Path.of(leads.getFileName() + ".crm");
        return parent == null ? name : parent.resolve(name);
    }
}
