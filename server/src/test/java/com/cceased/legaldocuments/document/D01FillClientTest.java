package com.cceased.legaldocuments.document;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.*;

class D01FillClientTest {
    static final JsonMapper JSON = JsonMapper.builder().build();

    static ObjectNode answer(String path) {
        return JSON.createObjectNode().put("path", path).put("found", true);
    }

    static String reply(D01FillClient.Request request, ObjectNode... answers) {
        var result = JSON.createObjectNode().putArray("fields");
        var answered = new java.util.HashSet<String>();
        for (var answer : answers) {
            result.add(answer);
            answered.add(answer.path("path").asString());
        }
        request.fields().stream().map(D01FillClient.Field::path)
                .filter(path -> !path.contains("*") && !answered.contains(path))
                .forEach(path -> result.addObject().put("path", path).put("found", false));
        return JSON.createObjectNode().set("fields", result).toString();
    }

    @Test
    void fillsAllGroupsConcurrentlyUsingOnlyBoundFieldsAndFiveRequests() throws Exception {
        var starts = new CountDownLatch(5);
        var requested = java.util.Collections.synchronizedList(new ArrayList<D01FillClient.Request>());
        try (var threads = Executors.newFixedThreadPool(5)) {
            var client = new D01FillClient(request -> {
                requested.add(request);
                starts.countDown();
                if (!starts.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Groups did not overlap");
                return switch (request.group()) {
                    case PARTIES -> reply(request,
                            answer("parties.defendant.0.name").put("quote", "虚构甲"),
                            answer("parties.defendant.1.name").put("quote", "虚构乙"));
                    case FACTS -> {
                        assertEquals("facts.contract.signDate", request.fields().stream()
                                .filter(field -> field.path().equals("facts.contract.signDate")).findFirst().orElseThrow().path());
                        var relative = answer("facts.provision.date");
                        relative.putObject("relative").put("quote", "借款当日").put("anchor", "facts.contract.signDate");
                        yield reply(request, relative,
                                answer("facts.loan.agreedAmount").put("quote", "30,000元"),
                                answer("facts.loan.provisionMethod").put("quote", "银行转账").put("option", "银行转账"));
                    }
                    case CLAIMS -> reply(request, answer("claims.litigationCosts").put("quote", "虚构的诉讼费请求"));
                    default -> reply(request);
                };
            }, threads, 12000, Duration.ofSeconds(10));
            var budget = new D01FillClient.CallBudget(6);
            var result = client.fill("虚构甲、虚构乙，借款30,000 元，借款当日通过银行转账支付。",
                    D01FieldSpecTest.spec(3), budget);
            assertEquals(5, budget.used());
            assertTrue(result.issues().isEmpty());
            assertEquals(2, result.items().stream().filter(i -> Boolean.TRUE.equals(i.found())
                    && i.path().startsWith("parties.defendant.")).count());
            assertTrue(result.items().stream().anyMatch(i -> i.relative() != null));
            assertTrue(result.items().stream().anyMatch(i -> "虚构的诉讼费请求".equals(i.quote())));
            for (var request : requested) {
                assertEquals(D01FieldSpecTest.V3, request.templateDigest());
                assertFalse(request.toString().contains(request.source()));
                assertTrue(request.responseSchema().path("properties").has("fields"));
                assertTrue(request.fields().stream().noneMatch(f -> f.path().equals("facts.basis.law")));
            }
        }
    }

    @Test
    void accountsForMalformedJsonMissingAnswersDuplicatePathsAndBudget() throws Exception {
        var client = new D01FillClient(request -> switch (request.group()) {
            case CLAIMS -> "{\"fields\":[";
            case FACTS -> """
                    {"fields":[{"path":"facts.provision.date","found":false},{"path":"facts.provision.date","found":false},
                               {"path":"facts.term.endDate","found":true},
                               {"path":"claims.totalAmount","found":false},
                               {"path":"fake.raw.case.text","found":false}]}
                    """;
            default -> reply(request);
        }, Runnable::run, 100, Duration.ofSeconds(2));
        var budget = new D01FillClient.CallBudget(3);
        var result = client.fill("虚构案情。", D01FieldSpecTest.spec(2), budget);
        assertEquals(3, budget.used());
        var reasons = result.issues().stream().map(D01FillClient.Issue::reason).toList();
        assertTrue(reasons.containsAll(List.of(D01FillClient.Reason.INVALID_JSON, D01FillClient.Reason.DUPLICATE_FIELD,
                D01FillClient.Reason.NO_RESPONSE, D01FillClient.Reason.INVALID_ITEM, D01FillClient.Reason.FIELD_OUTSIDE_REQUEST,
                D01FillClient.Reason.FIELD_NOT_FOUND, D01FillClient.Reason.BUDGET_EXHAUSTED)));
        assertTrue(result.issues().stream().noneMatch(i -> i.path().contains("fake")));
        assertFalse(result.items().stream().anyMatch(i -> i.path().equals("facts.provision.date")));
        assertThrows(IllegalArgumentException.class, () -> client.fill("甲".repeat(101), D01FieldSpecTest.spec(2), budget));
    }
}
