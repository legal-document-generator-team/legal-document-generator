package com.cceased.legaldocuments.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Rejects raw model payloads that do not conform to the agreed element-list contract
 * (SPEC-03 / AC03). A validator is single-use: it consumes one raw string and returns
 * either a parsed list of {@link ModelResult.CandidateElement} or a terminal failure result.
 *
 * <p>Never feeds an unparseable or malformed payload into the rest of the pipeline — callers
 * are expected to wrap the outcome into a {@link ModelResult#structureError} when this returns
 * a {@link ValidationFailure}. The {@code ObjectMapper} is injected so tests can drive a strict
 * parser and production can use the project-configured one.</p>
 */
public final class ModelStructureValidator {

    private final ObjectMapper mapper;

    public ModelStructureValidator(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "ObjectMapper");
    }

    /** Outcome of one validation attempt. Either {@link Elements} or {@link ValidationFailure}. */
    public sealed interface Outcome permits Elements, ValidationFailure {}

    public record Elements(List<ModelResult.CandidateElement> list) implements Outcome {
        public Elements {
            list = List.copyOf(list);
        }
    }

    public record ValidationFailure(String failureCode, String detail) implements Outcome {
        public ValidationFailure {
            Objects.requireNonNull(failureCode, "failureCode");
            Objects.requireNonNull(detail, "detail");
        }
    }

    /**
     * Parse {@code rawPayload} into candidate elements.
     *
     * @param rawPayload    the provider's raw output; must be the serialized element list
     *                      (or an object with an {@code elements} array)
     * @param factText      the fact text the model read from — used for Utf-16 offset sanity
     *                      (null skips the check; still requires the offset invariants)
     */
    public Outcome validate(String rawPayload, String factText) {
        if (rawPayload == null || rawPayload.isBlank()) {
            return new ValidationFailure("EMPTY_MODEL_OUTPUT", "模型返回空内容");
        }
        JsonNode root;
        try {
            root = mapper.readTree(rawPayload);
        } catch (Exception e) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT",
                    "模型输出无法解析为 JSON：" + e.getMessage());
        }

        JsonNode array = extractArray(root);
        if (array == null) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT",
                    "模型输出顶层必须是数组或含 elements 数组的对象");
        }
        if (!array.isArray()) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT", "elements 必须是 JSON 数组");
        }

        List<ModelResult.CandidateElement> elements = new ArrayList<>();
        for (int i = 0; i < array.size(); i++) {
            Outcome elementOutcome = validateElement(array.get(i), factText);
            if (elementOutcome instanceof ValidationFailure vf) {
                return vf;
            }
            elements.add(((Elements) elementOutcome).list().get(0));
        }
        return new Elements(elements);
    }

    /** Accepts either a bare array or { "elements": [...] }. */
    private JsonNode extractArray(JsonNode root) {
        if (root.isArray()) return root;
        JsonNode elements = root.get("elements");
        if (elements != null && elements.isArray()) return elements;
        return null;
    }

    private Outcome validateElement(JsonNode node, String factText) {
        if (node == null || node.isNull()) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT", "数组中第 null 元素");
        }
        if (!node.isObject()) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT", "每个元素必须是 JSON 对象");
        }
        JsonNode code = node.get("code");
        if (code == null || !code.isTextual() || code.asText().isBlank()) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT",
                    "元素缺少 code 或 code 为非字符串/空串");
        }
        JsonNode valueNode = node.get("value");
        String value = valueNode == null ? "" : valueNode.asText();

        ModelResult.CandidateElement.Source source;
        JsonNode sourceNode = node.get("source");
        if (sourceNode == null) {
            source = ModelResult.CandidateElement.Source.unknown();
        } else if (!sourceNode.isObject()) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT", "source 必须是对象");
        } else {
            JsonNode kindNode = sourceNode.get("kind");
            if (kindNode == null || !kindNode.isTextual()) {
                return new ValidationFailure("INVALID_MODEL_OUTPUT",
                        "source.kind 缺失或非字符串");
            }
            ModelResult.CandidateElement.Source.Kind kind;
            try {
                kind = ModelResult.CandidateElement.Source.Kind.valueOf(kindNode.asText());
            } catch (IllegalArgumentException ex) {
                return new ValidationFailure("INVALID_MODEL_OUTPUT",
                        "source.kind 值不合法：" + kindNode.asText());
            }
            JsonNode start = sourceNode.get("startUtf16");
            JsonNode end = sourceNode.get("endUtf16");
            Integer s = start == null || start.isNull() ? null : start.asInt();
            Integer e = end == null || end.isNull() ? null : end.asInt();
            try {
                source = new ModelResult.CandidateElement.Source(kind, s, e);
            } catch (IllegalArgumentException ex) {
                return new ValidationFailure("INVALID_MODEL_OUTPUT", ex.getMessage());
            }
            // Sanity check: offsets within fact text length, if known.
            if (kind == ModelResult.CandidateElement.Source.Kind.INPUT
                    && factText != null && factText.length() > 0 && s != null && e != null) {
                int limit = factText.codePointCount(0, factText.length()) + 1;
                if (s > limit || e > limit) {
                    return new ValidationFailure("SOURCE_POSITION_OUT_OF_RANGE",
                            "source 位置超出 factText 范围");
                }
            }
        }
        try {
            return new Elements(List.of(
                    new ModelResult.CandidateElement(code.asText(), value, source)));
        } catch (IllegalArgumentException ex) {
            return new ValidationFailure("INVALID_MODEL_OUTPUT", ex.getMessage());
        }
    }
}
