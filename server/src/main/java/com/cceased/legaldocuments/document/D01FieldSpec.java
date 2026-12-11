package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.template.JdbcTemplatePublicationService;
import com.cceased.legaldocuments.template.TemplateConfiguration;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtField;
import com.cceased.legaldocuments.template.TemplateConfiguration.CourtFieldType;
import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Bound D01 rule metadata. Requiredness, conditions and options come from the template. */
final class D01FieldSpec {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private static final Pattern ROW = Pattern.compile("\\.([0-9]{1,2})\\.");
    private static final Set<String> OPERATIONS = Set.of("addDays", "sum", "compareDate");
    private static final Set<String> EXISTING_RULES = Set.of("PROVISION_ON_LOAN_DATE", "TERM_START_FROM_LOAN_DATE",
            "DEADLINE_BEFORE_AS_OF", "PAST_DEADLINE_WITH_BALANCE", "NO_AGREED_RATE_OR_INTEREST_CLAIM",
            "ADD_PRINCIPAL_AND_INTEREST_CLAIMS", "ROLE_MATCHES_PARTY_NAME", "LOAN_LESS_PAID_PRINCIPAL");
    private static final Rules EMPTY_RULES = new Rules(null, Map.of(), null, null, false);

    enum Group { PARTIES, CLAIMS, FACTS, SECURITY, SIGNATURES }
    record Derivation(String rule, String operation, List<String> dependsOn, boolean enabled) {}
    record DefaultValue(String value, boolean enabled) {}
    record Rules(String hint, Map<String, List<String>> aliases, Derivation derive, DefaultValue defaultValue,
                 boolean ask) {}
    record Field(CourtField definition, Group group, Rules rules) {
        String path() { return definition.path(); }
    }
    record Target(Field field, int row) {}
    private record Config(String templateDigest, String v6TemplateDigest, String v7TemplateDigest, Map<String, Rules> fields, Map<String, Rules> v6Fields) {}

    static final class Failure extends IllegalArgumentException {
        private final String code;

        Failure(String code, String message) {
            super(message);
            this.code = code;
        }

        String code() { return code; }
    }

    private final TemplateConfiguration template;
    private final String digest;
    private final Map<String, Field> fields;

    private D01FieldSpec(TemplateConfiguration template, String digest, Map<String, Field> fields) {
        this.template = template;
        this.digest = digest;
        this.fields = Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    static D01FieldSpec load(TemplateConfiguration template) throws IOException {
        String resource = template.versionNo() >= 5 ? "/templates/d01-v5-field-spec.json" : "/templates/d01-v3-field-spec.json";
        try (var input = D01FieldSpec.class.getResourceAsStream(resource)) {
            if (input == null) throw new IOException("The D01 field specification is missing");
            return load(template, input);
        }
    }

    static D01FieldSpec load(TemplateConfiguration template, InputStream input) throws IOException {
        var config = JSON.readValue(input, Config.class);
        if (!"D01".equals(template.documentType()) || template.layout() == null || template.layout().courtForm() == null) {
            throw invalid("D01 court template required");
        }
        String digest = JdbcTemplatePublicationService.configurationDigest(template);
        String bound = config == null ? null : switch (template.versionNo()) {
            case 6 -> config.v6TemplateDigest();
            case 7 -> config.v7TemplateDigest();
            default -> config.templateDigest();
        };
        if (!digest.equals(bound)) {
            throw new Failure("TEMPLATE_DIGEST_MISMATCH", "规格需要重新绑定");
        }
        var definitions = D01Derivations.fields(template);
        var overrides = new LinkedHashMap<String, Rules>();
        if (config.fields() != null) overrides.putAll(config.fields());
        if (template.versionNo() >= 6 && config.v6Fields() != null) overrides.putAll(config.v6Fields());
        for (String path : overrides.keySet()) {
            if (!definitions.containsKey(path)) throw invalid("Unknown field " + path);
        }
        var fields = new LinkedHashMap<String, Field>();
        definitions.forEach((path, field) -> fields.put(path,
                new Field(field, group(path), checkedRules(field, overrides.getOrDefault(path, EMPTY_RULES), definitions))));
        var visited = new HashSet<String>();
        for (String path : fields.keySet()) visit(path, fields, visited, new HashSet<>());
        return new D01FieldSpec(template, digest, fields);
    }

    private static Rules checkedRules(CourtField field, Rules rules, Map<String, CourtField> definitions) {
        if (rules == null) throw invalid("Missing rules " + field.path());
        var aliases = new LinkedHashMap<String, List<String>>();
        var seen = new LinkedHashMap<String, String>();
        field.options().forEach(choice -> bindAlias(seen, choice, choice, field.path()));
        if (rules.aliases() != null) rules.aliases().forEach((choice, alternatives) -> {
            if (!field.options().contains(choice) || alternatives == null) throw invalid("Invalid alias " + field.path());
            alternatives.forEach(alias -> bindAlias(seen, alias, choice, field.path()));
            aliases.put(choice, List.copyOf(alternatives));
        });
        var derive = rules.derive();
        if (derive != null) {
            if (derive.rule() == null || !derive.rule().matches("[A-Z][A-Z_]+")
                    || (derive.operation() == null ? !EXISTING_RULES.contains(derive.rule())
                    : !OPERATIONS.contains(derive.operation()))
                    || derive.dependsOn() == null || derive.dependsOn().isEmpty()
                    || !definitions.keySet().containsAll(derive.dependsOn())) {
                throw invalid("Invalid derivation " + field.path());
            }
            derive = new Derivation(derive.rule(), derive.operation(), List.copyOf(derive.dependsOn()), derive.enabled());
        }
        var fallback = rules.defaultValue();
        if (fallback != null && (field.required() || field.type() != CourtFieldType.CHOICE
                || !Set.copyOf(field.options()).equals(Set.of("是", "否")) || !field.options().contains(fallback.value()))) {
            throw invalid("Invalid default " + field.path());
        }
        return new Rules(rules.hint(), Collections.unmodifiableMap(aliases), derive, fallback, rules.ask());
    }

    private static void bindAlias(Map<String, String> seen, String alias, String choice, String path) {
        if (alias == null || optionKey(alias).isEmpty()) throw invalid("Empty alias " + path);
        String previous = seen.putIfAbsent(optionKey(alias), choice);
        if (previous != null && !previous.equals(choice)) throw invalid("Ambiguous alias " + path);
    }

    private static void visit(String path, Map<String, Field> fields, Set<String> visited, Set<String> active) {
        if (visited.contains(path)) return;
        if (!active.add(path)) throw invalid("Derivation dependency cycle " + path);
        var rule = fields.get(path).rules().derive();
        if (rule != null) rule.dependsOn().forEach(dependency -> visit(dependency, fields, visited, active));
        active.remove(path);
        visited.add(path);
    }

    private static Group group(String path) {
        if (path.startsWith("parties.")) return Group.PARTIES;
        if (path.startsWith("claims.")) return Group.CLAIMS;
        if (path.startsWith("signatures.")) return Group.SIGNATURES;
        if (path.startsWith("facts.guarantee.") || path.startsWith("facts.securityContract.")
                || path.startsWith("facts.maximumSecurity.") || path.startsWith("facts.registration.")
                || path.startsWith("facts.otherSecurity.")) return Group.SECURITY;
        return Group.FACTS;
    }

    static String optionKey(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).replaceAll("(?U)\\s", "");
    }

    private static Failure invalid(String detail) { return new Failure("INVALID_FIELD_SPEC", detail); }

    TemplateConfiguration template() { return template; }
    String digest() { return digest; }
    List<Field> fields() { return List.copyOf(fields.values()); }

    Target resolve(String path) {
        if (path == null || path.contains("*")) return null;
        var row = ROW.matcher(path);
        if (!row.find()) {
            var field = fields.get(path);
            return field == null ? null : new Target(field, -1);
        }
        String index = row.group(1);
        if ((index.length() > 1 && index.startsWith("0")) || Integer.parseInt(index) >= D01CourtContent.MAX_ROWS) return null;
        var field = fields.get(row.replaceFirst(".*."));
        return field == null ? null : new Target(field, Integer.parseInt(index));
    }
}
