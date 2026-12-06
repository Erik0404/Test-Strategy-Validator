package org.thesis.TestStrategyGenerator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.thesis.TestStrategyGenerator.RuleLogic.Truth;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

public class TestStrategyGenerator {
    private static final Pattern FACT = Pattern.compile("([A-Za-z_]\\w*)\\s*\\(([^()]*)\\)");
    private static final Set<String> BUILTIN = Set.of("exists", "equals");

    public record ReportInput(String label, String requirement, String model, String metaModel, JsonNode answer,
                              List<List<Set<String>>> modelsPerScenario, List<String> rejections, int maxAttempts) {
    }

    private record Scenario(String id, List<String> covers, Map<String, Truth> conditionValues, String description,
                            String facts, List<Set<String>> models) {
        boolean validated() {
            return !models.isEmpty();
        }

        boolean consistent() {
            return !conditionValues.containsValue(Truth.ERROR);
        }
    }

    public static void writeReport(Path reportPath, ReportInput input) throws IOException {
        // A riport az elfogadott (a Refinery altal validalt) LLM-valaszbol es a szcenariok peldanymodelljeibol keszul.
        List<String> remarks = new ArrayList<>();
        StrategyData data = readStrategy(input.answer().path("strategyData"), remarks);
        List<Scenario> scenarios = readScenarios(input, data, remarks);
        List<RuleLogic> logics = parseRules(data, remarks);

        StringBuilder md = new StringBuilder();
        appendHeader(md, input);
        appendStrategy(md, data);
        appendConstraints(md, input.answer().path("missingRefineryCode").asText(""));
        appendScenarios(md, scenarios, factsOf(input.metaModel()));
        appendCoverage(md, data, scenarios, logics, remarks);
        appendHistory(md, input);
        Files.writeString(reportPath, md.toString());
    }

    private static StrategyData readStrategy(JsonNode node, List<String> remarks) {
        StrategyData data = new StrategyData();
        if (node.isObject()) {
            try {
                data = new ObjectMapper()
                        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                        .configure(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY, true)
                        .treeToValue(node, StrategyData.class);
            } catch (JsonProcessingException | IllegalArgumentException e) {
                String reason = e instanceof JsonProcessingException json ? json.getOriginalMessage() : e.getMessage();
                remarks.add("The `strategyData` part of the answer does not have the expected structure (" + reason
                        + ").");
                data = new StrategyData();
            }
        } else {
            remarks.add("The answer contains no `strategyData` object.");
        }
        // A validacio a strategyData reszt nem ellenorzi, ezert hianyos is lehet: a hianyzo reszek ures listak.
        data.conditions = elements(data.conditions);
        data.expectations = elements(data.expectations);
        data.rules = data.rules == null ? new ArrayList<>() : new ArrayList<>(data.rules);
        data.rules.removeIf(Objects::isNull);
        for (Rule rule : data.rules) {
            rule.logic = rule.logic == null ? "" : rule.logic.strip();
            rule.result_ids = rule.result_ids == null ? new ArrayList<>()
                    : rule.result_ids.stream().filter(Objects::nonNull).map(String::strip).collect(Collectors.toList());
        }
        return data;
    }

    private static List<Element> elements(List<Element> list) {
        List<Element> result = list == null ? new ArrayList<>() : new ArrayList<>(list);
        result.removeIf(Objects::isNull);
        for (Element element : result) {
            element.id = element.id == null ? "" : element.id.strip();
        }
        return result;
    }

    private static List<Scenario> readScenarios(ReportInput input, StrategyData data, List<String> remarks) {
        Set<String> conditionIds = data.conditions.stream().map(condition -> condition.id).collect(Collectors.toSet());
        List<Scenario> scenarios = new ArrayList<>();
        int index = 0;
        for (JsonNode node : input.answer().path("testScenarios")) {
            String id = node.path("id").asText("TS" + (index + 1));
            JsonNode coversNode = node.path("covers");
            List<String> covers = new ArrayList<>();
            if (coversNode.isArray()) {
                coversNode.forEach(label -> covers.add(label.asText("").strip()));
            } else if (coversNode.isTextual()) {
                Stream.of(coversNode.asText().split(",")).map(String::strip).forEach(covers::add);
            }
            covers.removeIf(String::isEmpty);

            // 'covers': a szcenario altal rogzitett feltetelertekek; "C1" = teljesul, "!C1" = nem teljesul.
            // A cimkek informacios osszevonasa negyerteku: ha egy feltetel mindket modon szerepel, ERROR.
            Map<String, Truth> values = new LinkedHashMap<>();
            List<String> ignored = new ArrayList<>();
            for (String label : covers) {
                boolean negated = label.startsWith("!");
                String condition = negated ? label.substring(1).strip() : label;
                if (!conditionIds.contains(condition)) {
                    ignored.add(label);
                    continue;
                }
                values.merge(condition, negated ? Truth.FALSE : Truth.TRUE, Truth::merge);
            }
            if (!ignored.isEmpty()) {
                remarks.add("Scenario " + id + ": `covers` contains " + String.join(", ", ignored)
                        + ", which " + (ignored.size() == 1 ? "is not a condition ID; it is" : "are not condition IDs; "
                        + "they are") + " ignored.");
            }
            values.forEach((condition, value) -> {
                if (value == Truth.ERROR) {
                    remarks.add("Scenario " + id + " declares " + condition + " both as holding and as not holding "
                            + "(error); the scenario is left out of the coverage analysis.");
                }
            });
            List<Set<String>> models = index < input.modelsPerScenario().size()
                    ? input.modelsPerScenario().get(index) : List.of();
            scenarios.add(new Scenario(id, covers, values, node.path("description").asText(""),
                    node.path("refineryFacts").asText(""), models));
            index++;
        }
        return scenarios;
    }

    private static List<RuleLogic> parseRules(StrategyData data, List<String> remarks) {
        Set<String> conditionIds = data.conditions.stream().map(condition -> condition.id).collect(Collectors.toSet());
        List<RuleLogic> logics = new ArrayList<>();
        for (int i = 0; i < data.rules.size(); i++) {
            String logic = data.rules.get(i).logic;
            try {
                RuleLogic parsed = RuleLogic.parse(logic);
                logics.add(parsed);
                for (String id : parsed.conditionIds()) {
                    if (!conditionIds.contains(id)) {
                        remarks.add("Rule R" + (i + 1) + " refers to `" + id + "`, which is not a declared condition.");
                    }
                }
            } catch (IllegalArgumentException e) {
                logics.add(null);
                remarks.add(logic.isEmpty() ? "Rule R" + (i + 1) + " has no logic."
                        : "The logic of rule R" + (i + 1) + " (`" + logic + "`) could not be evaluated: "
                        + e.getMessage() + ".");
            }
        }
        return logics;
    }

    private static void appendHeader(StringBuilder md, ReportInput input) {
        md.append("# Test Strategy Report\n\n");
        md.append("- **Requirement:** ").append(oneLine(input.label())).append('\n');
        md.append("- **LLM:** ").append(oneLine(input.model())).append('\n');
        md.append("- **Generated:** ")
                .append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))).append('\n');
        md.append("- **Validation:** accepted by Refinery at attempt ").append(input.rejections().size() + 1)
                .append(" (at most ").append(input.maxAttempts()).append(" attempts)\n\n");
        for (String line : input.requirement().strip().split("\\R")) {
            md.append("> ").append(line.strip()).append('\n');
        }
        md.append('\n');
    }

    private static void appendStrategy(StringBuilder md, StrategyData data) {
        md.append("## 1. Test strategy\n\n");
        appendElements(md, "Conditions", "Condition", data.conditions);
        appendElements(md, "Expectations", "Expectation", data.expectations);
        md.append("### Rules\n\n");
        if (data.rules.isEmpty()) {
            md.append("*The answer contains no rules.*\n\n");
            return;
        }
        md.append("| Rule | IF | THEN |\n| --- | --- | --- |\n");
        for (int i = 0; i < data.rules.size(); i++) {
            Rule rule = data.rules.get(i);
            md.append("| R").append(i + 1).append(" | ").append(code(rule.logic)).append(" | ")
                    .append(cell(String.join(", ", rule.result_ids))).append(" |\n");
        }
        md.append('\n');
    }

    private static void appendElements(StringBuilder md, String title, String column, List<Element> elements) {
        md.append("### ").append(title).append("\n\n");
        if (elements.isEmpty()) {
            md.append("*The answer contains no ").append(title.toLowerCase(Locale.ROOT)).append(".*\n\n");
            return;
        }
        md.append("| ID | ").append(column).append(" | Source text |\n| --- | --- | --- |\n");
        for (Element element : elements) {
            md.append("| ").append(cell(element.id)).append(" | ").append(cell(element.description)).append(" | ")
                    .append(cell(element.source_text)).append(" |\n");
        }
        md.append('\n');
    }

    private static void appendConstraints(StringBuilder md, String refineryCode) {
        md.append("## 2. Generated constraints\n\n");
        md.append("The LLM formalized the requirement with the Refinery predicates below. They extend the system "
                + "metamodel without changing it, and Refinery accepted them together with the metamodel.\n\n");
        md.append("```refinery\n").append(refineryCode.strip()).append("\n```\n\n");
    }

    private static void appendScenarios(StringBuilder md, List<Scenario> scenarios, Set<String> metaFacts) {
        md.append("## 3. Test scenarios\n\n");
        md.append("Each scenario fixes an input situation with a few facts. Refinery completed every validated scenario "
                + "to instance models of the system (metamodel + generated constraints + scenario facts): the models "
                + "witness that the situation is a legal state of the system.\n\n");
        md.append("| Scenario | Covers | Models | Description |\n| --- | --- | --: | --- |\n");
        for (Scenario scenario : scenarios) {
            md.append("| ").append(cell(scenario.id())).append(" | ").append(cell(String.join(", ", scenario.covers())))
                    .append(" | ").append(scenario.validated() ? String.valueOf(scenario.models().size()) : "excluded")
                    .append(" | ").append(cell(scenario.description())).append(" |\n");
        }
        md.append('\n');

        for (Scenario scenario : scenarios) {
            md.append("### ").append(oneLine(scenario.id())).append("\n\n");
            md.append("Input facts:\n\n```refinery\n").append(scenario.facts().strip()).append("\n```\n\n");
            if (!scenario.validated()) {
                md.append("Excluded from the suite: this negative case contradicts the structure of the system "
                        + "metamodel, so the situation cannot occur.\n\n");
                continue;
            }
            // Egy pelda-peldanymodell: a szcenario egy lehetseges, a Refinery altal ervenyesnek talalt kiegeszitese
            // (a metamodell rogzitett tenyei es a bemeneti tenyek nelkul). Tanu arra, hogy a helyzet legalis; a
            // modellek mintak, ezert a kozos tenyeikbol nem kovetkezik, hogy azok kotelezoek is.
            Set<String> knownFacts = new HashSet<>(metaFacts);
            knownFacts.addAll(factsOf(scenario.facts()));
            Set<String> added = new TreeSet<>();
            for (String fact : scenario.models().get(0)) {
                Matcher matcher = FACT.matcher(fact);
                // A nem igaz erteku tenyek (!, ? elotag) nem illeszkednek a mintara.
                if (matcher.matches() && !BUILTIN.contains(matcher.group(1)) && !knownFacts.contains(fact)) {
                    added.add(fact);
                }
            }
            md.append("Example instance model generated by Refinery (1 of ").append(scenario.models().size())
                    .append("). Beyond the fixed part of the metamodel and the input facts it contains:\n\n```refinery\n");
            if (added.isEmpty()) {
                md.append("% nothing else\n");
            }
            added.forEach(fact -> md.append(fact).append(".\n"));
            md.append("```\n\n");
        }
    }

    private static Set<String> factsOf(String text) {
        // Tenyek kigyujtese Refinery-szovegbol: allitasonkent (a '.' vagy '}' zarja), megjegyzesek nelkul.
        // A pred / error / class / scope allitasok nem illeszkednek a teny mintajara.
        Set<String> facts = new LinkedHashSet<>();
        for (String statement : text.replaceAll("(?m)(%|//).*$", "").split("\\.(?=\\s|$)|\\}")) {
            Matcher matcher = FACT.matcher(statement.strip());
            if (matcher.matches()) {
                facts.add(matcher.group(1) + "(" + String.join(", ", arguments(statement)) + ")");
            }
        }
        return facts;
    }

    private static List<String> arguments(String fact) {
        Matcher matcher = FACT.matcher(fact.strip());
        if (!matcher.matches() || matcher.group(2).isBlank()) {
            return List.of();
        }
        return Stream.of(matcher.group(2).split(",")).map(String::strip).toList();
    }

    private static void appendCoverage(StringBuilder md, StrategyData data, List<Scenario> scenarios,
                                       List<RuleLogic> logics, List<String> remarks) {
        List<Scenario> suite = scenarios.stream().filter(Scenario::validated).filter(Scenario::consistent).toList();
        md.append("## 4. Coverage\n\n");
        md.append("Coverage is measured on the validated scenarios. The condition values are the ones the LLM declared "
                + "for a scenario in `covers` (T = holds, F = does not hold, - = not stated); Refinery verified that "
                + "every scenario is a consistent state of the system and generated the instance models that witness "
                + "it, but the declared values are not re-checked against the models. Rule logic is evaluated in "
                + "four-valued (Belnap-Dunn) logic; a scenario that declares a condition both as holding and as not "
                + "holding is inconsistent and is left out. A rule fires in a scenario when its logic is true for "
                + "these values.\n\n");

        // fires[s][r]: az r. szabaly logikaja az s. szcenario feltetelertekeivel kiertekelve (negyerteku).
        Truth[][] fires = new Truth[suite.size()][data.rules.size()];
        for (int s = 0; s < suite.size(); s++) {
            for (int r = 0; r < data.rules.size(); r++) {
                fires[s][r] = logics.get(r) == null ? Truth.UNKNOWN
                        : logics.get(r).evaluate(suite.get(s).conditionValues());
            }
        }
        appendDecisionTable(md, data, suite, fires);

        // Kriteriumok (a prompt tesztkeszlet-szabalyai szerint): minden feltetel legalabb egyszer teljesul es
        // legalabb egyszer nem; minden szabaly legalabb egyszer tuzel es legalabb egyszer nem; minden elvarast
        // legalabb egy szcenario megkovetel.
        StringBuilder summary = new StringBuilder();
        StringBuilder details = new StringBuilder();
        List<String> gaps = new ArrayList<>();
        conditionCoverage(summary, details, gaps, data, suite);
        ruleCoverage(summary, details, gaps, data, suite, fires, logics);
        expectationCoverage(summary, details, gaps, remarks, data, suite, fires);

        md.append("### 4.2 Coverage of the strategy\n\n| Criterion | Covered | Total | Coverage |\n")
                .append("| --- | --: | --: | --: |\n").append(summary).append('\n');
        if (!details.isEmpty()) {
            md.append("### 4.3 Details\n\n").append(details);
        }
        md.append("### 4.4 Gaps and remarks\n\n");
        if (gaps.isEmpty() && remarks.isEmpty()) {
            md.append("None: every condition holds and fails at least once, every rule fires and stays unfired at "
                    + "least once, and every expectation is required in at least one validated scenario.\n");
        }
        Stream.concat(gaps.stream(), remarks.stream()).forEach(line -> md.append("- ").append(oneLine(line)).append('\n'));
        md.append('\n');
    }

    private static void appendDecisionTable(StringBuilder md, StrategyData data, List<Scenario> suite,
                                            Truth[][] fires) {
        // Szcenarionkent: a feltetelertekek, a tuzelo szabalyok, az altaluk elvart kimenetek es a sort tanusito
        // peldanymodellek szama.
        md.append("### 4.1 Decision table\n\n| Scenario |");
        data.conditions.forEach(condition -> md.append(' ').append(cell(condition.id)).append(" |"));
        md.append(" Fired rules | Expected outcomes | Models |\n| --- |").append(" :-: |".repeat(data.conditions.size()))
                .append(" --- | --- | --: |\n");
        for (int s = 0; s < suite.size(); s++) {
            Scenario scenario = suite.get(s);
            md.append("| ").append(cell(scenario.id())).append(" |");
            for (Element condition : data.conditions) {
                Truth value = scenario.conditionValues().getOrDefault(condition.id, Truth.UNKNOWN);
                md.append(' ').append(value == Truth.TRUE ? "T" : value == Truth.FALSE ? "F" : "-").append(" |");
            }
            List<String> firedRules = new ArrayList<>();
            Set<String> expected = new LinkedHashSet<>();
            for (int r = 0; r < data.rules.size(); r++) {
                if (fires[s][r] == Truth.TRUE) {
                    firedRules.add("R" + (r + 1));
                    expected.addAll(data.rules.get(r).result_ids);
                }
            }
            md.append(' ').append(firedRules.isEmpty() ? "-" : String.join(", ", firedRules)).append(" | ")
                    .append(expected.isEmpty() ? "-" : cell(String.join(", ", expected))).append(" | ")
                    .append(scenario.models().size()).append(" |\n");
        }
        md.append('\n');
    }

    private static void conditionCoverage(StringBuilder summary, StringBuilder details, List<String> gaps,
                                          StrategyData data, List<Scenario> suite) {
        int holding = 0;
        int failing = 0;
        StringBuilder rows = new StringBuilder();
        for (Element condition : data.conditions) {
            String holds = ids(suite, s -> suite.get(s).conditionValues().get(condition.id) == Truth.TRUE);
            String fails = ids(suite, s -> suite.get(s).conditionValues().get(condition.id) == Truth.FALSE);
            rows.append("| ").append(cell(condition.id)).append(" | ").append(holds).append(" | ").append(fails)
                    .append(" |\n");
            if (holds.equals("-")) {
                gaps.add("Condition " + condition.id + " does not hold in any validated scenario: its positive case "
                        + "is missing.");
            } else {
                holding++;
            }
            if (fails.equals("-")) {
                gaps.add("Condition " + condition.id + " does not fail in any validated scenario: its negative case "
                        + "is missing.");
            } else {
                failing++;
            }
        }
        appendCriterion(summary, "Condition holds in a scenario", holding, data.conditions.size());
        appendCriterion(summary, "Condition does not hold in a scenario", failing, data.conditions.size());
        if (!data.conditions.isEmpty()) {
            details.append("| Condition | Holds in | Does not hold in |\n| --- | --- | --- |\n").append(rows).append('\n');
        }
    }

    private static void ruleCoverage(StringBuilder summary, StringBuilder details, List<String> gaps,
                                     StrategyData data, List<Scenario> suite, Truth[][] fires, List<RuleLogic> logics) {
        int fired = 0;
        int unfired = 0;
        StringBuilder rows = new StringBuilder();
        for (int r = 0; r < data.rules.size(); r++) {
            int rule = r;
            String firesIn = ids(suite, s -> fires[s][rule] == Truth.TRUE);
            String unfiredIn = ids(suite, s -> fires[s][rule] == Truth.FALSE);
            String unknownIn = ids(suite, s -> fires[s][rule] == Truth.UNKNOWN);
            rows.append("| R").append(r + 1).append(" | ").append(code(data.rules.get(r).logic)).append(" | ")
                    .append(firesIn).append(" | ").append(unfiredIn).append(" | ").append(unknownIn).append(" |\n");
            fired += firesIn.equals("-") ? 0 : 1;
            unfired += unfiredIn.equals("-") ? 0 : 1;
            // A nem kiertekelheto logikaju szabalyrol kulon megjegyzes szol, itt nem ismetlodik.
            if (logics.get(r) != null && firesIn.equals("-")) {
                gaps.add("Rule R" + (r + 1) + " does not fire in any validated scenario: its positive case is missing.");
            }
            if (logics.get(r) != null && unfiredIn.equals("-")) {
                gaps.add("Rule R" + (r + 1) + " fires or is undetermined in every validated scenario: its negative "
                        + "case is missing.");
            }
        }
        appendCriterion(summary, "Rule fires in a scenario (positive case)", fired, data.rules.size());
        appendCriterion(summary, "Rule does not fire in a scenario (negative case)", unfired, data.rules.size());
        if (!data.rules.isEmpty()) {
            details.append("| Rule | IF | Fires in | Does not fire in | Undetermined in |\n| --- | --- | --- | --- | --- |\n")
                    .append(rows).append('\n');
        }
    }

    private static void expectationCoverage(StringBuilder summary, StringBuilder details, List<String> gaps,
                                            List<String> remarks, StrategyData data, List<Scenario> suite,
                                            Truth[][] fires) {
        int required = 0;
        StringBuilder rows = new StringBuilder();
        for (Element expectation : data.expectations) {
            // Egy elvarast az a szcenario kovetel meg, amelyben egy ra hivatkozo szabaly tuzel.
            List<String> rules = new ArrayList<>();
            boolean[] requiredIn = new boolean[suite.size()];
            for (int r = 0; r < data.rules.size(); r++) {
                if (data.rules.get(r).result_ids.contains(expectation.id)) {
                    rules.add("R" + (r + 1));
                    for (int s = 0; s < suite.size(); s++) {
                        requiredIn[s] |= fires[s][r] == Truth.TRUE;
                    }
                }
            }
            String scenarios = ids(suite, s -> requiredIn[s]);
            rows.append("| ").append(cell(expectation.id)).append(" | ")
                    .append(rules.isEmpty() ? "-" : String.join(", ", rules)).append(" | ").append(scenarios)
                    .append(" |\n");
            if (rules.isEmpty()) {
                gaps.add("Expectation " + expectation.id + " is not referenced by any rule.");
            } else if (scenarios.equals("-")) {
                gaps.add("Expectation " + expectation.id + " is not required in any validated scenario.");
            } else {
                required++;
            }
        }
        appendCriterion(summary, "Expectation is required in a scenario", required, data.expectations.size());
        if (!data.expectations.isEmpty()) {
            details.append("| Expectation | Required by | Required in |\n| --- | --- | --- |\n").append(rows).append('\n');
        }
        Set<String> declared = data.expectations.stream().map(expectation -> expectation.id).collect(Collectors.toSet());
        for (int r = 0; r < data.rules.size(); r++) {
            for (String id : data.rules.get(r).result_ids) {
                if (!declared.contains(id)) {
                    remarks.add("Rule R" + (r + 1) + " refers to `" + id + "`, which is not a declared expectation.");
                }
            }
        }
    }

    private static void appendCriterion(StringBuilder md, String name, int covered, int total) {
        md.append("| ").append(name).append(" | ").append(covered).append(" | ").append(total).append(" | ")
                .append(total == 0 ? "n/a" : String.format(Locale.US, "%.0f %%", 100.0 * covered / total))
                .append(" |\n");
    }

    private static String ids(List<Scenario> suite, IntPredicate filter) {
        String joined = IntStream.range(0, suite.size()).filter(filter).mapToObj(s -> cell(suite.get(s).id()))
                .collect(Collectors.joining(", "));
        return joined.isEmpty() ? "-" : joined;
    }

    private static void appendHistory(StringBuilder md, ReportInput input) {
        md.append("## 5. Validation history\n\n");
        if (input.rejections().isEmpty()) {
            md.append("Refinery accepted the first answer of the LLM; no repair round was needed.\n");
            return;
        }
        md.append("| Attempt | Result |\n| --- | --- |\n");
        for (int i = 0; i < input.rejections().size(); i++) {
            md.append("| ").append(i + 1).append(" | rejected, feedback sent back to the LLM |\n");
        }
        md.append("| ").append(input.rejections().size() + 1).append(" | accepted |\n\n");
        for (int i = 0; i < input.rejections().size(); i++) {
            md.append("Feedback after attempt ").append(i + 1).append(":\n\n```text\n")
                    .append(input.rejections().get(i).strip()).append("\n```\n\n");
        }
    }

    private static String oneLine(String text) {
        return text == null ? "" : text.replace("\r", "").replace("\n", " ").strip();
    }

    private static String cell(String text) {
        // Markdown-tablazat cellaja: egy sor, a '|' karakter escape-elve.
        return oneLine(text).replace("|", "\\|");
    }

    private static String code(String text) {
        return oneLine(text).isEmpty() ? "-" : "`" + cell(text) + "`";
    }

    public static class StrategyData {
        public String requirement_text;
        public List<Element> conditions;
        public List<Element> expectations;
        public List<Rule> rules;
    }

    public static class Element {
        public String id, description, source_text;
    }

    public static class Rule {
        public String logic;
        public List<String> result_ids;
    }
}