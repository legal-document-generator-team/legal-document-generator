package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Validates the court form groups against the exact published field definition. */
public final class D01CourtContent {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    static final int MAX_ROWS = 25;
    static final String INTEREST_REQUESTED = "claims.interest.requested";
    private static final Pattern QUOTED_AMOUNT = Pattern.compile(
            "^(?:(?:人民币|¥)\\s*)?([0-9]{1,3}(?:,[0-9]{3})+|[0-9]+)(?:\\.([0-9]{1,6}))?\\s*(万)?\\s*元?$");
    private static final Pattern QUOTED_DATE = Pattern.compile(
            "^([0-9]{4})\\s*(?:-\\s*([0-9]{1,2})\\s*-\\s*([0-9]{1,2})|年\\s*([0-9]{1,2})\\s*月\\s*([0-9]{1,2})\\s*日)$");
    private static final Pattern QUOTED_MONTH = Pattern.compile(
            "^([0-9]{4})\\s*(?:-\\s*([0-9]{1,2})|年\\s*([0-9]{1,2})\\s*月)$");

    private D01CourtContent() {}

    static boolean isCompact(TemplateConfiguration template) {
        return "D01".equals(template.documentType()) && template.layout() != null && template.layout().courtForm() != null
                && template.layout().courtForm().fields().stream().anyMatch(field -> INTEREST_REQUESTED.equals(field.path()));
    }

    public record Input(String path, String value) {
        @Override
        public String toString() { return "CourtFormInput[path=" + path + "]"; }
    }

    public static List<CourtField> extractionFields(TemplateConfiguration template) {
        return template.layout().courtForm().fields().stream()
                .filter(field -> !field.path().endsWith(".id") && field.type() != CourtFieldType.REFERENCES)
                .toList();
    }

    public static List<Input> inputs(TemplateConfiguration template, JsonNode data) {
        var inputs = new ArrayList<Input>();
        for (CourtField field : template.layout().courtForm().fields()) {
            String path = field.path();
            int wildcard = path.indexOf(".*.");
            if (wildcard < 0) {
                addInput(inputs, data, path);
            } else {
                JsonNode rows = value(data, path.substring(0, wildcard));
                for (int index = 0; index < rows.size(); index++) {
                    addInput(inputs, data, path.replace(".*.", "." + index + "."));
                }
            }
        }
        return List.copyOf(inputs);
    }

    private static void addInput(List<Input> inputs, JsonNode data, String path) {
        JsonNode node = value(data, path);
        if (node.isMissingNode() || node.isNull()) return;
        String text;
        if (node.isNumber()) {
            text = node.decimalValue().toPlainString();
        } else if (node.isArray()) {
            List<String> choices = new ArrayList<>();
            node.forEach(choice -> choices.add(choice.asString("")));
            text = String.join("\n", choices);
        } else {
            text = node.asString("");
        }
        inputs.add(new Input(path, text));
    }

    static List<Input> draftInputs(TemplateConfiguration template, ArrayNode elements) {
        var data = JSON.createObjectNode();
        if (elements != null) {
            for (JsonNode entry : elements) data.set(entry.path("code").asString(), entry.path("value"));
        }
        return inputs(template, data);
    }

    public static List<String> issues(TemplateConfiguration template, ArrayNode elements, boolean confirmation) {
        var data = JSON.createObjectNode();
        var issues = new ArrayList<String>();
        if (elements != null) {
            for (JsonNode element : elements) {
                String code = element.path("code").asString("");
                JsonNode value = element.path("value");
                String source = element.path("source").path("kind").asString("");
                if (!template.sections().contains(code) || data.has(code)
                        || !Set.of("INPUT", "MANUAL", "UNKNOWN").contains(source)
                        || ("UNKNOWN".equals(source) && confirmation)
                        || ("signatures".equals(code) ? !value.isArray() : !value.isObject())) {
                    issues.add("elements");
                } else {
                    data.set(code, value);
                }
            }
        }
        check(template, data, confirmation, issues);
        return issues.stream().distinct().toList();
    }

    static String draftIssueMessage(TemplateConfiguration template, List<String> issues) {
        Map<String, String> fields = new LinkedHashMap<>();
        template.layout().courtForm().fields().forEach(field -> fields.put(field.path(), field.label()));
        var labels = issues.stream().map(path -> {
            String exact = fields.get(path.replaceAll("\\.[0-9]+\\.", ".*."));
            if (exact != null) return exact;
            return template.layout().headings().get(path.split("\\.", 2)[0]);
        }).filter(java.util.Objects::nonNull).distinct().toList();
        if (labels.isEmpty()) return "法院表单有内容无法保存，请核对各栏目的填写格式。";
        return "草稿未保存，请核对：" + String.join("、", labels) + "。";
    }

    public static Map<String, JsonNode> freeze(TemplateConfiguration template, ArrayNode elements) {
        if (!issues(template, elements, true).isEmpty()) {
            throw new DocumentCommandException(DocumentCommandException.Code.VALIDATION_FAILED,
                    "Court form fields are incomplete or invalid");
        }
        Map<String, JsonNode> result = new LinkedHashMap<>();
        for (String section : template.sections()) {
            result.put(section, "signatures".equals(section) ? JSON.createArrayNode() : JSON.createObjectNode());
        }
        for (JsonNode element : elements) {
            result.put(element.path("code").asString(), element.path("value").deepCopy());
        }
        return Collections.unmodifiableMap(result);
    }

    public static boolean matchesFrozen(TemplateConfiguration template, JsonNode values) {
        if (values == null || !values.isObject() || !Set.copyOf(template.sections()).equals(values.propertyNames())) {
            return false;
        }
        var issues = new ArrayList<String>();
        check(template, (ObjectNode) values, true, issues);
        return issues.isEmpty();
    }

    private static void check(TemplateConfiguration template, ObjectNode data,
                              boolean confirmation, List<String> issues) {
        Map<String, CourtField> fields = new LinkedHashMap<>();
        template.layout().courtForm().fields().forEach(field -> fields.put(field.path(), field));
        data.properties().forEach(entry -> checkNode(entry.getValue(), entry.getKey(), fields, issues));
        for (CourtField field : fields.values()) {
            String path = field.path();
            int wildcard = path.indexOf(".*.");
            if (wildcard < 0) {
                checkField(data, field, path, -1, confirmation, issues);
            } else {
                JsonNode list = value(data, path.substring(0, wildcard));
                for (int row = 0; row < list.size() && row < MAX_ROWS; row++) {
                    checkField(data, field, path.replace(".*.", "." + row + "."), row, confirmation, issues);
                }
            }
        }
        if (confirmation) {
            for (String group : List.of("parties.plaintiff", "parties.defendant", "signatures")) {
                if (value(data, group).isEmpty()) issues.add(group);
            }
            String start = value(data, "facts.term.startDate").asString("");
            String end = value(data, "facts.term.endDate").asString("");
            if (!start.isEmpty() && !end.isEmpty() && start.compareTo(end) > 0) issues.add("facts.term.endDate");
        }
        checkReferences(data, confirmation, issues);
    }

    private static void checkNode(JsonNode node, String path, Map<String, CourtField> fields, List<String> issues) {
        CourtField field = fields.get(path);
        if (field != null) {
            if (!validValue(field, node)) issues.add(path);
        } else if (node.isObject() && fields.keySet().stream().anyMatch(key -> key.startsWith(path + "."))) {
            node.properties().forEach(entry -> checkNode(entry.getValue(), path + "." + entry.getKey(), fields, issues));
        } else if (node.isArray() && node.size() <= MAX_ROWS
                && fields.keySet().stream().anyMatch(key -> key.startsWith(path + ".*."))) {
            node.forEach(row -> {
                if (row.isObject()) checkNode(row, path + ".*", fields, issues);
                else issues.add(path);
            });
        } else {
            issues.add(path);
        }
    }

    private static void checkField(JsonNode data, CourtField field, String path, int row,
                                   boolean confirmation, List<String> issues) {
        JsonNode current = value(data, path);
        boolean applies = applies(field, row, key -> value(data, key));
        boolean filled = !current.isMissingNode() && !current.isNull()
                && (!current.isString() || !current.stringValue().isBlank())
                && (!current.isArray() || !current.isEmpty());
        if (confirmation && ((applies && field.required() && !filled) || (!applies && filled))) issues.add(path);
    }

    static boolean applies(CourtField field, int row, Function<String, JsonNode> lookup) {
        return field.when() == null || field.equalsValue().equals(lookup.apply(
                field.when().replace(".*.", "." + row + ".")).asString(""));
    }

    private static void checkReferences(JsonNode data, boolean confirmation, List<String> issues) {
        Set<String> ids = new HashSet<>();
        for (String role : List.of("plaintiff", "defendant", "thirdParty")) {
            for (JsonNode party : value(data, "parties." + role)) {
                String id = party.path("id").asString("");
                if (!id.isEmpty() && (!id.matches("[A-Za-z0-9_-]{1,64}") || !ids.add(id))) issues.add("parties." + role);
            }
        }
        JsonNode agents = value(data, "parties.agents");
        String presence = value(data, "parties.agentPresence").asString("");
        if (confirmation && ("有".equals(presence) == agents.isEmpty())) issues.add("parties.agents");
        if (confirmation) {
            for (JsonNode agent : agents) {
                for (JsonNode ref : agent.path("principalRefs")) {
                    if (!ids.contains(ref.asString(""))) issues.add("parties.agents");
                }
            }
        }
    }

    static JsonNode candidateValue(CourtField field, JsonNode candidate) {
        var factory = JSON.getNodeFactory();
        String raw = candidate.path("value").asString("");
        String suggested = candidate.path("suggestedValue").asString(raw);
        JsonNode normalized = switch (field.type()) {
            case AMOUNT -> {
                String number = quotedAmount(raw);
                yield number.isEmpty() ? null : factory.numberNode(new BigDecimal(number));
            }
            case DATE, PARTIAL_DATE -> factory.textNode(quotedDate(raw, field.type() == CourtFieldType.PARTIAL_DATE));
            case RATE -> {
                String rate = numericQuote(raw).replaceFirst("%$", "").strip();
                yield rate.matches("(0|[1-9][0-9]{0,15})(\\.[0-9]{1,4})?")
                        ? factory.numberNode(new BigDecimal(rate)) : null;
            }
            case MULTIPLE -> {
                var options = factory.arrayNode();
                for (String option : suggested.split("\n", -1)) options.add(option);
                yield options;
            }
            case TEXT, CHOICE -> factory.textNode(suggested);
            case REFERENCES -> null;
        };
        return normalized != null && (!normalized.isString() || !normalized.stringValue().isBlank())
                && validValue(field, normalized) ? normalized : null;
    }

    static String quotedAmount(String raw) {
        var match = QUOTED_AMOUNT.matcher(numericQuote(raw));
        if (!match.matches()) return "";
        String integer = match.group(1).replace(",", "");
        String fraction = match.group(2);
        var amount = new BigDecimal(fraction == null ? integer : integer + "." + fraction);
        if (match.group(3) != null) amount = amount.movePointRight(4);
        amount = amount.stripTrailingZeros();
        return (long) amount.precision() - amount.scale() <= 16 && amount.scale() <= 2 ? amount.toPlainString() : "";
    }

    static String quotedDate(String raw, boolean partial) {
        String date = numericQuote(raw);
        try {
            var full = QUOTED_DATE.matcher(date);
            if (full.matches()) {
                int year = Integer.parseInt(full.group(1));
                int month = Integer.parseInt(full.group(full.group(2) == null ? 4 : 2));
                int day = Integer.parseInt(full.group(full.group(3) == null ? 5 : 3));
                return LocalDate.of(year, month, day).toString();
            }
            var month = QUOTED_MONTH.matcher(date);
            if (partial && month.matches()) {
                return YearMonth.of(Integer.parseInt(month.group(1)),
                        Integer.parseInt(month.group(month.group(2) == null ? 3 : 2))).toString();
            }
        } catch (DateTimeException invalid) {
            return "";
        }
        return "";
    }

    private static String numericQuote(String raw) {
        return raw.length() > 100 ? "" : Normalizer.normalize(raw, Normalizer.Form.NFKC)
                .replace("\u200B", "").replace("\uFEFF", "").strip();
    }

    static boolean validValue(CourtField field, JsonNode value) {
        if (value.isNull()) return true;
        if (field.type() == CourtFieldType.TEXT) {
            return value.isString() && value.stringValue().length() <= 12000
                    && value.stringValue().codePoints().allMatch(D01CourtContent::validXmlCharacter);
        }
        if (field.type() == CourtFieldType.MULTIPLE || field.type() == CourtFieldType.REFERENCES) {
            if (!value.isArray() || value.size() > MAX_ROWS) return false;
            Set<String> choices = new HashSet<>();
            for (JsonNode item : value) {
                if (!item.isString() || !choices.add(item.stringValue())
                        || (field.type() == CourtFieldType.REFERENCES
                        ? !item.stringValue().matches("[A-Za-z0-9_-]{1,64}") : !field.options().contains(item.stringValue()))) {
                    return false;
                }
            }
            return true;
        }
        if (field.type() == CourtFieldType.AMOUNT || field.type() == CourtFieldType.RATE) {
            if (!value.isNumber()) return false;
            BigDecimal amount = value.decimalValue();
            return amount.signum() >= 0 && (long) amount.precision() - amount.scale() <= 16
                    && amount.scale() <= (field.type() == CourtFieldType.RATE ? 4 : 2)
                    && (field.type() != CourtFieldType.RATE || amount.compareTo(BigDecimal.valueOf(100)) <= 0);
        }
        if (!value.isString()) return false;
        String text = value.stringValue();
        if (field.type() == CourtFieldType.CHOICE) return field.options().contains(text);
        try {
            if (field.type() == CourtFieldType.PARTIAL_DATE && text.matches("[0-9]{4}-[0-9]{2}")) {
                YearMonth.parse(text);
            } else {
                if (!text.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) return false;
                LocalDate.parse(text);
            }
            return true;
        } catch (DateTimeParseException invalid) {
            return false;
        }
    }

    private static boolean validXmlCharacter(int c) {
        return c == 9 || c == 10 || c == 13 || c >= 32 && c <= 0xd7ff
                || c >= 0xe000 && c <= 0xfffd || c >= 0x10000 && c <= 0x10ffff;
    }

    private static JsonNode value(JsonNode root, String path) {
        for (String part : path.split("\\.")) {
            root = root.isArray() && part.matches("[0-9]{1,2}") ? root.path(Integer.parseInt(part)) : root.path(part);
        }
        return root;
    }
}
