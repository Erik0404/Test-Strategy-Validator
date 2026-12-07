package org.thesis.benchmark;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.thesis.TestStrategyGenerator.RuleLogic;
import org.thesis.TestStrategyGenerator.RuleLogic.Truth;
import org.thesis.ai.AiClient;
import org.thesis.refinery.RefineryValidator;
import org.thesis.refinery.RefineryValidator.Feasibility;
import tools.refinery.generator.InvalidProblemException;
import tools.refinery.generator.UnsatisfiableProblemException;

import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BaselineRunner {
    private static final int[] CHECKPOINTS = {1, 2, 5, 10, 20, 50, 100};
    private static final long SOLVER_TIMEOUT_SECONDS = 60;
    private static final long CHECK_TIMEOUT_SECONDS = 120;
    private static final int MODELS_PER_TEST_CASE = 10;
    private static final int BRIDGE_ATTEMPTS = 6;
    private static final Path WORK_DIR = Path.of("build", "baseline");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z][A-Za-z0-9]*");
    private static final Pattern NEGATION = Pattern.compile("(?i)(?:^\\s*!)|\\b(?:not|no|without)\\b");
    private static final Pattern SITUATION_CLASS = Pattern.compile(
            "^\\s*class\\s+(\\w+)\\s+extends\\s+(Event|Speed|StoppingWindowStatus|DoorState|EmergencyCause)\\b",
            Pattern.MULTILINE);
    private static final Pattern EVENT_BODY = Pattern.compile("^\\s*class\\s+(\\w+)\\s+extends\\s+Event\\s*\\{([^}]*)\\}",
            Pattern.MULTILINE);
    private static final Pattern CONTAINS = Pattern.compile("contains\\s+(\\w+)\\s*\\[");
    private static final Pattern MESSAGE_CLASS = Pattern.compile("^\\s*class\\s+(\\w+)\\s+extends\\s+\\w*Bubble\\b",
            Pattern.MULTILINE);
    private static final Pattern PORT_FACT = Pattern.compile("^\\s*(Port|ModulePort)\\((\\w+)\\)\\.", Pattern.MULTILINE);
    private static final Map<String, String> COMPONENT_PORTS = Map.of(
            "TrainControlComponent", "trainControlPort",
            "PassengerDisplayComponent", "passengerDisplayPort",
            "OperationScreen", "screenPort");
    private static final String PLAIN_HEADER = "Model,Req_ID,Difficulty,New_Behaviour,Run_Index,Format_OK,Conditions,"
            + "Expectations,Rules,Test_Cases,Expressible,Feasible,Impossible,Undecided,Expected_Outputs,Outputs_Correct,"
            + "Outputs_Wrong,Outputs_Undecided,Outputs_Unknown_Name,Declared_Condition_Pct,Declared_Rule_Pct,"
            + "Declared_Expectation_Pct,Generated_Models,Total_Items,Covered_Items,Object_Coverage_Pct,Total_Tokens,"
            + "Cost_USD,LLM_Latency_Ms,Validation_Ms,Covered_Item_Ids,Note";

    private final ObjectMapper mapper = new ObjectMapper();
    private final RefineryValidator validator = new RefineryValidator();
    private final AiClient aiClient = new AiClient();

    private record Generation(List<Set<String>> models, long millis, String status) {
    }

    private record Vocabulary(Set<String> events, Set<String> situationClasses, Set<String> messages,
                              Set<String> ports, Set<String> modulePorts, Map<String, Set<String>> containers) {
    }

    public void runSolverOnly(String datasetPath, String metaModelPath, String groundTruthPath, String outputCsvPath,
                              int maxModels) throws Exception {
        String metaModel = Files.readString(Path.of(metaModelPath));
        Map<String, RequirementGroundTruth> groundTruth = RequirementGroundTruth.load(groundTruthPath);
        // A rendszerleiras kovetelmenyenkent ugyanaz (kiveve az uj viselkedest), ezert a generalast csak egyszer futtatjuk.
        Map<String, Generation> cache = new HashMap<>();

        try (PrintWriter csv = new PrintWriter(new FileWriter(outputCsvPath))) {
            StringBuilder header = new StringBuilder("Req_ID,New_Behaviour,Requested_Models,Generated_Models,"
                    + "Generation_Ms,Status,Total_Items");
            for (int checkpoint : CHECKPOINTS) {
                header.append(",Coverage_At_").append(checkpoint);
            }
            csv.println(header + ",Final_Coverage_Pct,Saturation_Models,Covered_Item_Ids,Uncovered_Item_Ids");

            for (String reqId : requirementIds(datasetPath)) {
                RequirementGroundTruth gt = groundTruth.get(reqId);
                if (gt == null) {
                    continue;
                }
                String system = trueSystem(metaModel, gt);
                Generation generation = cache.get(system);
                if (generation == null) {
                    System.out.println("[solver] " + reqId + ": legfeljebb " + maxModels + " modell generalasa...");
                    generation = generate(system, maxModels);
                    cache.put(system, generation);
                }
                List<Set<String>> models = generation.models();
                ObjectCoverageCalculator.SuiteCoverage full = ObjectCoverageCalculator.evaluate(gt, models);

                StringBuilder row = new StringBuilder(String.format(Locale.US, "%s,%b,%d,%d,%d,%s,%d", reqId,
                        gt.referenceRules != null, maxModels, models.size(), generation.millis(), generation.status(),
                        full.totalItems()));
                for (int checkpoint : CHECKPOINTS) {
                    List<Set<String>> prefix = models.subList(0, Math.min(checkpoint, models.size()));
                    row.append(String.format(Locale.US, ",%.2f",
                            ObjectCoverageCalculator.evaluate(gt, prefix).coveragePct()));
                }
                int saturation = 0;
                for (int k = 1; k <= models.size(); k++) {
                    if (ObjectCoverageCalculator.evaluate(gt, models.subList(0, k)).coveredItems() == full.coveredItems()) {
                        saturation = k;
                        break;
                    }
                }
                row.append(String.format(Locale.US, ",%.2f,%d,%s,%s", full.coveragePct(), saturation,
                        String.join(";", full.coveredIds()), String.join(";", full.uncoveredIds())));
                csv.println(row);
                csv.flush();
                System.out.printf(Locale.US, "[solver] %s: %d modell, %.1f%% lefedettseg (telitodes: %d modell)%n",
                        reqId, models.size(), full.coveragePct(), saturation);
            }
        }
    }

    public void runPlainLlm(String datasetPath, String metaModelPath, String groundTruthPath, String outputCsvPath,
                            String model, int runs) throws Exception {
        String metaModel = Files.readString(Path.of(metaModelPath));
        Map<String, RequirementGroundTruth> groundTruth = RequirementGroundTruth.load(groundTruthPath);
        List<Map<String, String>> requirements = mapper.readValue(Files.readString(Path.of(datasetPath)),
                new TypeReference<>() {});
        Vocabulary vocabulary = vocabulary(metaModel);
        Path csvPath = Path.of(outputCsvPath);
        Path logPath = csvPath.resolveSibling(csvPath.getFileName().toString()
                .replaceFirst("^plain_llm_", "plain_llm_log_").replaceFirst("\\.csv$", ".jsonl"));

        try (PrintWriter csv = new PrintWriter(new FileWriter(outputCsvPath));
             PrintWriter log = new PrintWriter(new FileWriter(logPath.toFile()))) {
            csv.println(PLAIN_HEADER);

            for (Map<String, String> requirement : requirements) {
                String reqId = requirement.get("id");
                RequirementGroundTruth gt = groundTruth.get(reqId);
                if (gt == null) {
                    continue;
                }
                String system = trueSystem(metaModel, gt);
                for (int run = 1; run <= runs; run++) {
                    System.out.println("[baseline] " + reqId + " / " + run + ". futas");
                    ObjectNode entry = mapper.createObjectNode();
                    entry.put("req", reqId);
                    entry.put("run", run);
                    long started = System.nanoTime();
                    JsonNode root = requestPlain(requirement.get("text"), model);
                    long latencyMs = (System.nanoTime() - started) / 1_000_000;
                    entry.put("latencyMs", latencyMs);
                    entry.set("usage", root.path("usage"));
                    entry.put("servedModel", root.path("servedModel").asText(model));
                    int tokens = root.path("usage").path("total_tokens").asInt(0);
                    double cost = root.path("usage").path("cost").asDouble(0);

                    String prefix = String.format(Locale.US, "%s,%s,%s,%b,%d", model, reqId,
                            requirement.getOrDefault("difficulty", ""), gt.referenceRules != null, run);
                    if (root.has("formatError") || !root.path("testCases").isArray()) {
                        entry.put("formatError", root.path("formatError").asText("missing testCases"));
                        entry.put("rawContent", root.path("rawContent").asText(""));
                        log.println(mapper.writeValueAsString(entry));
                        log.flush();
                        // 17 nulla a Conditions .. Generated_Models oszlopokba
                        csv.printf(Locale.US, "%s,false,%s,%d,0,0.00,%d,%.6f,%d,0,,format error%n",
                                prefix, String.join(",", Collections.nCopies(17, "0")), gt.totalItems(),
                                tokens, cost, latencyMs);
                        csv.flush();
                        continue;
                    }
                    csv.println(evaluateAnswer(prefix, gt, system, vocabulary, root, tokens, cost, latencyMs, entry));
                    csv.flush();
                    log.println(mapper.writeValueAsString(entry));
                    log.flush();
                }
            }
        }
        System.out.println("[baseline] Eredmeny: " + outputCsvPath + ", naplo: " + logPath);
    }

    public void reevaluatePlainLlm(String logPath, String metaModelPath, String groundTruthPath) throws Exception {
        // A naplozott valaszokat a jelenlegi lekepezessel ertekeli ujra, uj LLM-hivas nelkul. Ahol egyik teszteset
        // tenyei sem valtoztak, a korabbi sort es naplobejegyzest valtozatlanul atvesszuk.
        String metaModel = Files.readString(Path.of(metaModelPath));
        Map<String, RequirementGroundTruth> groundTruth = RequirementGroundTruth.load(groundTruthPath);
        Vocabulary vocabulary = vocabulary(metaModel);
        Path oldLog = Path.of(logPath);
        String oldName = oldLog.getFileName().toString();
        Path oldCsv = oldLog.resolveSibling(oldName.replaceFirst("^plain_llm_log_", "plain_llm_")
                .replaceFirst("\\.jsonl$", ".csv"));
        Path newLog = oldLog.resolveSibling(oldName.replaceFirst("\\.jsonl$", "_reeval.jsonl"));
        Path newCsv = oldCsv.resolveSibling(oldCsv.getFileName().toString().replaceFirst("\\.csv$", "_reeval.csv"));

        Map<String, String> oldRows = new HashMap<>();
        List<String> oldLines = Files.readAllLines(oldCsv);
        for (String row : oldLines.subList(1, oldLines.size())) {
            String[] cells = row.split(",", -1);
            oldRows.put(cells[1] + "#" + cells[4], row);
        }
        int rechecked = 0;
        try (PrintWriter csv = new PrintWriter(new FileWriter(newCsv.toFile()));
             PrintWriter log = new PrintWriter(new FileWriter(newLog.toFile()))) {
            csv.println(PLAIN_HEADER);
            for (String line : Files.readAllLines(oldLog)) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode old = mapper.readTree(line);
                String reqId = old.path("req").asText();
                int run = old.path("run").asInt();
                String oldRow = oldRows.get(reqId + "#" + run);
                JsonNode root = old.path("answer");
                if (!root.path("testCases").isArray() || sameFacts(root, old.path("testCaseVerdicts"), vocabulary)) {
                    csv.println(oldRow);
                    log.println(line);
                    continue;
                }
                rechecked++;
                System.out.println("[baseline-reeval] " + reqId + " / " + run + ". futas ujraertekelese");
                RequirementGroundTruth gt = groundTruth.get(reqId);
                ObjectNode entry = mapper.createObjectNode();
                entry.put("req", reqId);
                entry.put("run", run);
                entry.put("latencyMs", old.path("latencyMs").asLong());
                entry.set("usage", old.path("usage"));
                entry.put("servedModel", old.path("servedModel").asText());
                entry.put("reevaluated", true);
                String prefix = String.join(",", Arrays.copyOfRange(oldRow.split(",", -1), 0, 5));
                csv.println(evaluateAnswer(prefix, gt, trueSystem(metaModel, gt), vocabulary, root,
                        old.path("usage").path("total_tokens").asInt(0), old.path("usage").path("cost").asDouble(0),
                        old.path("latencyMs").asLong(), entry));
                csv.flush();
                log.println(mapper.writeValueAsString(entry));
                log.flush();
            }
        }
        System.out.println("[baseline-reeval] " + rechecked + " futas ujraertekelve. Eredmeny: " + newCsv
                + ", naplo: " + newLog);
    }

    private static boolean sameFacts(JsonNode root, JsonNode verdicts, Vocabulary vocabulary) {
        int index = 0;
        for (JsonNode testCase : root.path("testCases")) {
            String facts = situationFacts(testCase.path("situation"), vocabulary);
            if (!(facts == null ? "" : facts).equals(verdicts.path(index++).path("facts").asText(""))) {
                return false;
            }
        }
        return true;
    }

    private String evaluateAnswer(String prefix, RequirementGroundTruth gt, String system, Vocabulary vocabulary,
                                  JsonNode root, int tokens, double cost, long latencyMs, ObjectNode entry) {
        entry.set("answer", root);
        long validationStarted = System.nanoTime();
        List<Set<String>> suite = new ArrayList<>();
        int[] counts = new int[9];
        ArrayNode verdicts = entry.putArray("testCaseVerdicts");
        for (JsonNode testCase : root.path("testCases")) {
            ObjectNode verdict = verdicts.addObject();
            verdict.put("id", testCase.path("id").asText());
            checkTestCase(testCase, system, vocabulary, suite, counts, verdict);
        }
        long validationMs = (System.nanoTime() - validationStarted) / 1_000_000;
        ObjectCoverageCalculator.SuiteCoverage coverage = ObjectCoverageCalculator.evaluate(gt, suite);
        double[] declared = declaredCoverage(root.path("strategyData"), root.path("testCases"));
        entry.put("validationMs", validationMs);
        entry.put("coveragePct", coverage.coveragePct());

        JsonNode strategy = root.path("strategyData");
        return String.format(Locale.US, "%s,true,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d,%.2f,%.2f,%.2f,%d,%d,%d,%.2f,"
                        + "%d,%.6f,%d,%d,%s,",
                prefix, strategy.path("conditions").size(), strategy.path("expectations").size(),
                strategy.path("rules").size(), root.path("testCases").size(),
                counts[0], counts[1], counts[2], counts[3], counts[4], counts[5], counts[6], counts[7],
                counts[8], declared[0], declared[1], declared[2], suite.size(), coverage.totalItems(),
                coverage.coveredItems(), coverage.coveragePct(), tokens, cost, latencyMs, validationMs,
                String.join(";", coverage.coveredIds()));
    }

    private void checkTestCase(JsonNode testCase, String system, Vocabulary vocabulary, List<Set<String>> suite,
                               int[] counts, ObjectNode verdict) {
        // counts: 0 kifejezheto, 1 lehetseges, 2 lehetetlen, 3 eldontetlen, 4 elvart kimenet, 5 helyes, 6 hibas,
        // 7 eldontetlen kimenet, 8 ismeretlen nev
        String facts = situationFacts(testCase.path("situation"), vocabulary);
        verdict.put("facts", facts == null ? "" : facts);
        int outputs = testCase.path("expected").size();
        counts[4] += outputs;
        if (facts == null) {
            verdict.put("situation", "NOT_EXPRESSIBLE");
            return;
        }
        counts[0]++;
        try {
            List<Set<String>> models = generateWith(system + "\n" + facts, MODELS_PER_TEST_CASE);
            suite.addAll(models);
            counts[1]++;
            verdict.put("situation", "FEASIBLE");
            verdict.put("models", models.size());
        } catch (UnsatisfiableProblemException | InvalidProblemException e) {
            // Az InvalidProblemException itt azt jelenti, hogy mar a helyzet tenyei ellentmondanak a modellnek.
            counts[2]++;
            verdict.put("situation", "IMPOSSIBLE");
            return;
        } catch (Exception e) {
            counts[3]++;
            verdict.put("situation", "UNDECIDED");
            verdict.put("error", String.valueOf(e.getMessage()));
            return;
        }

        ArrayNode outputVerdicts = verdict.putArray("outputs");
        for (JsonNode expected : testCase.path("expected")) {
            ObjectNode outputVerdict = outputVerdicts.addObject();
            String port = portName(expected.path("port").asText(""), vocabulary);
            String message = firstKnown(expected.path("message").asText(""), vocabulary.messages());
            boolean received = expected.path("received").asBoolean(true);
            outputVerdict.put("port", port == null ? expected.path("port").asText("") : port);
            outputVerdict.put("message", message == null ? expected.path("message").asText("") : message);
            outputVerdict.put("received", received);
            if (port == null || message == null) {
                counts[8]++;
                outputVerdict.put("verdict", "UNKNOWN_NAME");
                continue;
            }
            String relation = vocabulary.modulePorts().contains(port) ? "moduleAllowedBubbles" : "allowedBubbles";
            // Az elvaras akkor helyes, ha az ellenkezoje a rendszerben nem allhat elo (a probafeltetel kielegithetetlen).
            String probe = received
                    ? "error evalProbe() <-> " + relation + "(" + port + ", b), " + message + "(b).\n"
                    : "pred evalReceived() <-> " + relation + "(" + port + ", b), " + message + "(b).\n"
                      + "error evalProbe() <-> !evalReceived().\n";
            Feasibility result = feasibility(system + "\n" + facts + "\n" + probe);
            switch (result) {
                case INFEASIBLE -> {
                    counts[5]++;
                    outputVerdict.put("verdict", "CORRECT");
                }
                case FEASIBLE -> {
                    counts[6]++;
                    outputVerdict.put("verdict", "WRONG");
                }
                default -> {
                    counts[7]++;
                    outputVerdict.put("verdict", "UNDECIDED");
                }
            }
        }
    }

    private static String situationFacts(JsonNode situation, Vocabulary vocabulary) {
        // Esettanulmany-specifikus lekepezes: a helyzetben megnevezett esemeny- es allapotosztalyokbol tenyek lesznek,
        // az esemenyt a vonathoz kotjuk; a tobbi kapcsolatot (pl. melyik esemeny tartalmazza az allapotot) a Refinery egesziti ki.
        List<String> items = new ArrayList<>();
        if (situation.isArray()) {
            situation.forEach(item -> items.add(item.asText("")));
        } else if (situation.isTextual()) {
            items.add(situation.asText());
        }
        Set<String> classes = new LinkedHashSet<>();
        for (String item : items) {
            if (NEGATION.matcher(item).find()) {
                continue;
            }
            String known = firstKnown(item, vocabulary.situationClasses());
            if (known != null) {
                classes.add(known);
            }
        }
        if (classes.isEmpty()) {
            return null;
        }
        // Ha a helyzet nem nevez meg esemenyt, de a megnevezett allapotokat csak egyfele esemeny tartalmazhatja
        // (pl. ZeroSpeed csak Arrival-ben lehet), azt is felvesszuk. A Refinery is erre jutna, igy viszont a
        // vizsgalatok idokorlaton belul eldolnek.
        List<String> ordered = new ArrayList<>();
        if (classes.stream().noneMatch(vocabulary.events()::contains)) {
            Set<String> candidates = new LinkedHashSet<>(vocabulary.events());
            classes.forEach(cls -> candidates.retainAll(vocabulary.containers().getOrDefault(cls, Set.of())));
            if (candidates.size() == 1) {
                ordered.addAll(candidates);
            }
        }
        ordered.addAll(classes);
        StringBuilder facts = new StringBuilder();
        int index = 0;
        for (String cls : ordered) {
            String node = "evalObj" + (++index);
            facts.append(cls).append('(').append(node).append(").\n");
            if (vocabulary.events().contains(cls)) {
                facts.append("trainEvent(t1, ").append(node).append(").\n");
            }
        }
        return facts.toString();
    }

    private static String portName(String text, Vocabulary vocabulary) {
        Set<String> allPorts = new LinkedHashSet<>(vocabulary.ports());
        allPorts.addAll(vocabulary.modulePorts());
        String port = firstKnown(text, allPorts);
        if (port != null) {
            return port;
        }
        String component = firstKnown(text, COMPONENT_PORTS.keySet());
        return component == null ? null : COMPONENT_PORTS.get(component);
    }

    private static String firstKnown(String text, Set<String> known) {
        Matcher matcher = IDENTIFIER.matcher(text);
        while (matcher.find()) {
            if (known.contains(matcher.group())) {
                return matcher.group();
            }
        }
        return null;
    }

    private static double[] declaredCoverage(JsonNode strategy, JsonNode testCases) {
        // A sajat strategiara vett C/DC: feltetel mindket ertekkel, szabaly teljesulve es nem teljesulve, elvart kimenet eloirva.
        List<Map<String, Truth>> labels = new ArrayList<>();
        for (JsonNode testCase : testCases) {
            Map<String, Truth> values = new HashMap<>();
            for (JsonNode label : testCase.path("covers")) {
                String text = label.asText("").strip();
                boolean negative = text.startsWith("!") || text.toUpperCase(Locale.ROOT).startsWith("NOT ");
                String id = text.replaceFirst("^(!|(?i:not)\\s+)", "").strip();
                values.merge(id, negative ? Truth.FALSE : Truth.TRUE, Truth::merge);
            }
            if (!values.containsValue(Truth.ERROR)) {
                labels.add(values);
            }
        }
        int conditions = strategy.path("conditions").size();
        int conditionHits = 0;
        for (JsonNode condition : strategy.path("conditions")) {
            String id = condition.path("id").asText();
            conditionHits += labels.stream().anyMatch(values -> values.get(id) == Truth.TRUE) ? 1 : 0;
            conditionHits += labels.stream().anyMatch(values -> values.get(id) == Truth.FALSE) ? 1 : 0;
        }
        int rules = 0;
        int ruleHits = 0;
        Set<String> required = new LinkedHashSet<>();
        for (JsonNode rule : strategy.path("rules")) {
            RuleLogic logic;
            try {
                logic = RuleLogic.parse(rule.path("logic").asText(""));
            } catch (IllegalArgumentException e) {
                continue;
            }
            rules++;
            boolean fired = false;
            boolean unfired = false;
            for (Map<String, Truth> values : labels) {
                Truth value = logic.evaluate(values);
                fired |= value == Truth.TRUE;
                unfired |= value == Truth.FALSE;
            }
            ruleHits += (fired ? 1 : 0) + (unfired ? 1 : 0);
            if (fired) {
                rule.path("result_ids").forEach(result -> required.add(result.asText()));
            }
        }
        int expectations = strategy.path("expectations").size();
        long expectationHits = 0;
        for (JsonNode expectation : strategy.path("expectations")) {
            expectationHits += required.contains(expectation.path("id").asText()) ? 1 : 0;
        }
        return new double[]{
                conditions == 0 ? 0 : 50.0 * conditionHits / conditions,
                rules == 0 ? 0 : 50.0 * ruleHits / rules,
                expectations == 0 ? 0 : 100.0 * expectationHits / expectations};
    }

    private JsonNode requestPlain(String requirement, String model) throws InterruptedException {
        String problem = "";
        for (int attempt = 1; attempt <= BRIDGE_ATTEMPTS; attempt++) {
            try {
                JsonNode root = mapper.readTree(aiClient.getPlainStrategy(requirement, model));
                if (!root.has("bridgeError")) {
                    return root;
                }
                problem = root.get("bridgeError").asText();
                if (!root.path("transient").asBoolean(false)) {
                    throw new IllegalStateException("Az LLM API hibat adott: " + problem);
                }
            } catch (IOException e) {
                problem = "az AI bridge nem erheto el (" + e.getMessage() + ")";
            }
            if (attempt < BRIDGE_ATTEMPTS) {
                long waitSeconds = 10L << (attempt - 1);
                System.out.println("    [API] " + problem + " - ujraprobalas " + waitSeconds + " s mulva");
                Thread.sleep(waitSeconds * 1000);
            }
        }
        throw new IllegalStateException("Az LLM API tartosan nem erheto el: " + problem);
    }

    private Generation generate(String system, int maxModels) throws IOException {
        Path file = workFile("solver_only_");
        long started = System.nanoTime();
        try {
            Files.writeString(file, system);
            var problem = validator.loadProblem(file.toString());
            List<Set<String>> models = new ArrayList<>();
            int failed = 0;
            for (int seed = 1; seed <= maxModels; seed++) {
                long sampleStarted = System.nanoTime();
                Set<String> model = validator.generateRandomModel(problem, seed, SOLVER_TIMEOUT_SECONDS);
                if (model == null) {
                    failed++;
                } else {
                    models.add(model);
                }
                System.out.printf(Locale.US, "[solver]   minta %d: %s, %.1f s%n", seed, model == null ? "nincs modell"
                        : "modell", (System.nanoTime() - sampleStarted) / 1e9);
            }
            long distinct = models.stream().distinct().count();
            return new Generation(models, (System.nanoTime() - started) / 1_000_000,
                    "distinct=" + distinct + ";failed=" + failed);
        } catch (Exception e) {
            return new Generation(List.of(), (System.nanoTime() - started) / 1_000_000,
                    e.getClass().getSimpleName());
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private List<Set<String>> generateWith(String problem, int maxModels) throws Exception {
        Path file = workFile("baseline_");
        try {
            Files.writeString(file, problem);
            return validator.validateAndExtractModels(file.toString(), maxModels);
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private Feasibility feasibility(String problem) {
        try {
            Path file = workFile("baseline_probe_");
            try {
                Files.writeString(file, problem);
                return validator.findWitness(file.toString(), name -> false, CHECK_TIMEOUT_SECONDS).verdict();
            } finally {
                Files.deleteIfExists(file);
            }
        } catch (Exception e) {
            return Feasibility.UNDECIDED;
        }
    }

    private static Path workFile(String prefix) throws IOException {
        // A Refinery fajlbol tolt, az ideiglenes problemak a projekt build mappajaba kerulnek, nem a kozos TEMP-be.
        Files.createDirectories(WORK_DIR);
        return Files.createTempFile(WORK_DIR, prefix, ".problem");
    }

    private static String trueSystem(String metaModel, RequirementGroundTruth gt) throws IOException {
        // Az uj viselkedesnel a valodi rendszer a metamodell es a referenciaszabalyok egyutt.
        return gt.referenceRules == null ? metaModel
                : metaModel + "\n" + Files.readString(Path.of(gt.referenceRules));
    }

    private List<String> requirementIds(String datasetPath) throws IOException {
        List<Map<String, String>> requirements = mapper.readValue(Files.readString(Path.of(datasetPath)),
                new TypeReference<>() {});
        return requirements.stream().map(requirement -> requirement.get("id")).toList();
    }

    private static Vocabulary vocabulary(String metaModel) {
        Set<String> events = new LinkedHashSet<>();
        Set<String> situationClasses = new LinkedHashSet<>();
        Map<String, String> parents = new HashMap<>();
        Matcher situation = SITUATION_CLASS.matcher(metaModel);
        while (situation.find()) {
            situationClasses.add(situation.group(1));
            parents.put(situation.group(1), situation.group(2));
            if (situation.group(2).equals("Event")) {
                events.add(situation.group(1));
            }
        }
        // Melyik esemenytipus melyik allapotosztalyt tartalmazhatja (a tartalmazott tipus vagy annak alosztalyai).
        Map<String, Set<String>> containers = new HashMap<>();
        Matcher event = EVENT_BODY.matcher(metaModel);
        while (event.find()) {
            Matcher contained = CONTAINS.matcher(event.group(2));
            while (contained.find()) {
                String type = contained.group(1);
                for (String cls : situationClasses) {
                    if (cls.equals(type) || type.equals(parents.get(cls))) {
                        containers.computeIfAbsent(cls, key -> new LinkedHashSet<>()).add(event.group(1));
                    }
                }
            }
        }
        Set<String> messages = new LinkedHashSet<>();
        Matcher message = MESSAGE_CLASS.matcher(metaModel);
        while (message.find()) {
            messages.add(message.group(1));
        }
        Set<String> ports = new LinkedHashSet<>();
        Set<String> modulePorts = new LinkedHashSet<>();
        Matcher port = PORT_FACT.matcher(metaModel);
        while (port.find()) {
            (port.group(1).equals("ModulePort") ? modulePorts : ports).add(port.group(2));
        }
        return new Vocabulary(events, situationClasses, messages, ports, modulePorts, containers);
    }
}
