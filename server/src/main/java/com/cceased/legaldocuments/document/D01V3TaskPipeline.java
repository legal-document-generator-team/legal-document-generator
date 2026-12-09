package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.document.D01FillClient.Reason;
import com.cceased.legaldocuments.model.D01ModelClient;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Task policy for the opt-in D01 v3 extraction. All provider calls use the caller's attempt guard. */
final class D01V3TaskPipeline {
    private static final Logger LOG = LoggerFactory.getLogger(D01V3TaskPipeline.class);
    private static final Set<String> CALL_FAILURES = Set.of("MODEL_TIMEOUT", "OUTCOME_UNKNOWN",
            "STALE_INPUT", "PERMISSION_REVOKED", "MODEL_RATE_LIMITED", "MODEL_RESPONSE_TRUNCATED",
            "RESULT_VALIDATION_FAILED", "PROVIDER_ERROR", "MODEL_BUDGET_EXHAUSTED");

    enum Mode { V1, V3, SHADOW }
    record Settings(Mode mode, int maximumCalls, boolean compareV1) {
        static Settings load(Environment environment) {
            String option = environment.getProperty("d01.pipeline", "v1");
            var mode = switch (option) {
                case "v1" -> Mode.V1;
                case "v3" -> Mode.V3;
                case "shadow" -> Mode.SHADOW;
                default -> throw new IllegalArgumentException("INVALID_D01_PIPELINE");
            };
            int maximum = mode == Mode.V1 ? D01FillClient.MAX_CALLS
                    : environment.getProperty("d01.pipeline.max-calls", Integer.class, D01FillClient.MAX_CALLS);
            if (maximum < 0 || maximum > D01FillClient.MAX_CALLS) {
                throw new IllegalArgumentException("INVALID_D01_PIPELINE_CALL_BUDGET");
            }
            boolean compareV1 = mode == Mode.V3 && environment.getProperty("d01.pipeline.compare-v1", Boolean.class, false);
            return new Settings(mode, maximum, compareV1);
        }

        Mode forTemplate(TemplateConfiguration template) {
            return mode != Mode.V1 && "D01".equals(template.documentType())
                    && template.versionNo() == 3 && template.layout().courtForm() != null ? mode : Mode.V1;
        }
    }

    record Outcome(ObjectNode result, String failure) {
        @Override public String toString() { return "V3Outcome[hasResult=" + (result != null) + "]"; }
    }

    private D01V3TaskPipeline() {}

    static Outcome run(String source, long revision, TemplateConfiguration template, int inputLimit, Duration timeout,
                       int maximumCalls, Runnable reserve, D01FillClient.Exchange exchange) {
        var callFailure = new AtomicReference<String>();
        var exchanges = new AtomicInteger();
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            var spec = D01FieldSpec.load(template);
            var fill = new D01FillClient(request -> {
                try {
                    reserve.run();
                    exchanges.incrementAndGet();
                    return exchange.exchange(request);
                } catch (D01ModelClient.Failure failure) {
                    String code = failure.getMessage();
                    callFailure.accumulateAndGet(CALL_FAILURES.contains(code) ? code : "PROVIDER_ERROR",
                            D01V3TaskPipeline::preferFailure);
                    throw failure;
                }
            }, workers, inputLimit, timeout);
            var run = D01V3Completion.run(true, null, source, spec, fill, maximumCalls);
            var ledger = run.ledger().orElseThrow();
            var counts = ledger.reasonCounts();
            String failure = failure(ledger, counts, callFailure.get());
            if (failure != null) return failed(failure, exchanges.get());
            var result = D01V3TaskResult.project(ledger, spec, source, revision);
            LOG.info("D01_V3 states={} reasonCounts={} modelCalls={}", result.summary(), counts, exchanges.get());
            return new Outcome(result.result(), null);
        } catch (D01FieldSpec.Failure failure) {
            return failed("TEMPLATE_DIGEST_MISMATCH".equals(failure.code())
                    ? failure.code() : "RESULT_VALIDATION_FAILED", exchanges.get());
        } catch (D01V3TaskResult.Invalid failure) {
            LOG.info("D01_V3 reasonCounts={} modelCalls={}", Map.of(failure.getMessage(), 1), exchanges.get());
            return new Outcome(null, "RESULT_VALIDATION_FAILED");
        } catch (java.io.IOException | RuntimeException failure) {
            return failed("RESULT_VALIDATION_FAILED", exchanges.get());
        }
    }

    private static String preferFailure(String left, String right) {
        if (left == null) return right;
        for (String code : List.of("PERMISSION_REVOKED", "STALE_INPUT", "MODEL_TIMEOUT", "OUTCOME_UNKNOWN")) {
            if (code.equals(left) || code.equals(right)) return code;
        }
        return left.compareTo(right) <= 0 ? left : right;
    }

    private static String failure(D01V3Ledger ledger, Map<Reason, Integer> counts, String providerFailure) {
        if (providerFailure != null) return providerFailure;
        if (counts.containsKey(Reason.BUDGET_EXHAUSTED)) return "MODEL_BUDGET_EXHAUSTED";
        if (counts.containsKey(Reason.TIMEOUT)) return "MODEL_TIMEOUT";
        if (counts.containsKey(Reason.EXCHANGE_FAILED)) return "PROVIDER_ERROR";
        if (counts.containsKey(Reason.INVALID_JSON)) return "RESULT_VALIDATION_FAILED";
        if (counts.containsKey(Reason.NO_RESPONSE) && ledger.entries().values().stream().noneMatch(entry ->
                Set.of(D01V3Ledger.Status.EXTRACTED, D01V3Ledger.Status.DERIVED, D01V3Ledger.Status.CONFLICT)
                        .contains(entry.status()))) return "INCOMPLETE_COVERAGE";
        return null;
    }

    private static Outcome failed(String code, int calls) {
        LOG.info("D01_V3 reasonCounts={} modelCalls={}", Map.of(code, 1), calls);
        return new Outcome(null, code);
    }

    static void logV1Comparison(String failure, int calls) {
        String reason = failure == null ? "COMPLETED"
                : CALL_FAILURES.contains(failure) || "INCOMPLETE_COVERAGE".equals(failure) ? failure : "PROVIDER_ERROR";
        LOG.info("D01_V1_SHADOW reasonCounts={} modelCalls={}", Map.of(reason, 1), calls);
    }

    static void logComparison(JsonNode legacy, JsonNode v3, TemplateConfiguration template) {
        if (legacy == null || v3 == null) return;
        var oldValues = normalized(legacy, template);
        var newValues = normalized(v3, template);
        var fields = new LinkedHashSet<>(oldValues.keySet());
        fields.addAll(newValues.keySet());
        long different = fields.stream().filter(path ->
                !java.util.Objects.equals(oldValues.get(path), newValues.get(path))).count();
        LOG.info("D01_V3_SHADOW reasonCounts={}", Map.of("MATCH", fields.size() - different, "DIFFERENT", different));
    }

    private static Map<String, JsonNode> normalized(JsonNode result, TemplateConfiguration template) {
        var fields = D01Derivations.fields(template);
        var values = new LinkedHashMap<String, JsonNode>();
        for (String group : List.of("elements", "courtPrefillElements", "derivedElements")) {
            for (var candidate : result.path(group)) {
                String path = candidate.path("code").asString();
                var field = fields.get(path.replaceFirst("\\.[0-9]+\\.", ".*."));
                if (field == null) continue;
                var value = D01CourtContent.candidateValue(field, candidate);
                if (value != null) values.put(path, value);
            }
        }
        return values;
    }
}
