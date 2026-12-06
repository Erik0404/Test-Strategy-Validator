package org.thesis.benchmark;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.thesis.TestStrategyGenerator.TestStrategyGenerator;
import org.thesis.ai.AiClient;
import org.thesis.refinery.RefineryValidator;
import org.thesis.refinery.RefineryValidator.Feasibility;
import tools.refinery.generator.GeneratorTimeoutException;
import tools.refinery.generator.InvalidProblemException;
import tools.refinery.generator.ModelGenerator;
import tools.refinery.generator.UnsatisfiableProblemException;

import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class BenchmarkRunner {
    private static final String CONSTRAINTS_PATH = "src/main/resources/final.problem";
    private static final String SCENARIO_PATH = "src/main/resources/final_scenario.problem";
    private static final String FEASIBILITY_PATH = "src/main/resources/final_feasibility.problem";
    private static final String REFERENCE_PATH = "src/main/resources/final_reference.problem";
    private static final Pattern LOCATION = Pattern.compile("\\(\\S+ line : (\\d+) column : (\\d+)\\)");
    private static final int BRIDGE_ATTEMPTS = 6;
    private static final Map<String, String> DIAGNOSES = Map.of(
            "STRUCTURALLY_INFEASIBLE_NOT_NEGATIVE", "nem negativ eset, megis szerkezetileg lehetetlen",
            "CONTRADICTS_SYSTEM_RULES", "szerkezetileg lehetseges, de ellentmond a rendszer szabalyainak",
            "CONSTRAINTS_EXCLUDE_LEGAL_STATE", "a generalt kenyszerek zarjak ki egy legalis allapotot",
            "UNDECIDED", "a lehetetlenseg nem bizonyithato idoben");

    private final AiClient aiClient = new AiClient();
    private final RefineryValidator validator = new RefineryValidator();
    private final ObjectMapper mapper = new ObjectMapper();

    private final int maxRetries;
    private final int runsPerReq;
    private final String model;
    private final int maxModelsToExtract = 10;

    private Map<String, RequirementGroundTruth> groundTruth = Map.of();
    private final Map<String, String> references = new HashMap<>();
    private FormalizationChecker formalization;
    private int metaStatements;
    private PrintWriter auditWriter;
    private PrintWriter llmLog;

    private record ExcludedScenario(String id, String covers, String facts) {
    }

    private record ValidatedAnswer(List<Set<String>> suite, int scenarioCount, List<ExcludedScenario> excluded,
                                   List<List<Set<String>>> modelsPerScenario) {
    }

    private record BridgeAnswer(JsonNode root, long latencyMs) {
    }

    private static final class BridgeFailure extends RuntimeException {
        BridgeFailure(String message) {
            super(message);
        }
    }

    public BenchmarkRunner(int maxRetries, int runsPerReq, String model) {
        this.maxRetries = maxRetries;
        this.runsPerReq = runsPerReq;
        this.model = model;
    }

    // Indítja a BenchmarkRunner-t, ez fogja át az egész futtatást és LLM hívást
    public void run(String datasetPath, String metaModelPath, String groundTruthPath, String outputCsvPath)
            throws Exception {
        String jsonDataset = Files.readString(Paths.get(datasetPath));
        List<Map<String, String>> requirements = mapper.readValue(jsonDataset, new TypeReference<>() {});
        String metaModel = Files.readString(Path.of(metaModelPath));
        System.out.println("Refinery: " + refineryBuild());
        groundTruth = RequirementGroundTruth.load(groundTruthPath);
        for (RequirementGroundTruth gt : groundTruth.values()) {
            if (gt.referenceRules != null) {
                references.put(gt.reqId, Files.readString(Path.of(gt.referenceRules)));
            }
        }
        Files.writeString(Paths.get(CONSTRAINTS_PATH), metaModel);
        metaStatements = validator.statementCount(CONSTRAINTS_PATH);
        formalization = new FormalizationChecker(validator, metaModel, groundTruth.values());
        Path auditPath = siblingPath(outputCsvPath, "infeasible_scenarios_", ".refinery");
        Path logPath = siblingPath(outputCsvPath, "llm_log_", ".jsonl");

        try (PrintWriter csvWriter = new PrintWriter(new FileWriter(outputCsvPath));
             PrintWriter audit = new PrintWriter(new FileWriter(auditPath.toFile()));
             PrintWriter log = new PrintWriter(new FileWriter(logPath.toFile()))) {
            auditWriter = audit;
            llmLog = log;
            audit.println("% Negative test scenarios excluded as infeasible by construction.");
            audit.println("% Each scenario below is unsatisfiable already with the STRUCTURE of the system metamodel");
            audit.println("% (classes, references, multiplicities, instances, scopes; error predicates disabled; the");
            audit.println("% generated constraints not included). The full metamodel only adds constraints, so the");
            audit.println("% scenario is unsatisfiable there too. Reproduce one by saving it to a file and running:");
            audit.println("%   gradlew run --args=\"explore <file> 1\"");
            audit.println("% Refinery answers: \"Model generation problem is unsatisfiable\".");
            audit.println();
            log.println(configRecord(outputCsvPath));
            csvWriter.println("Model,Req_ID,Difficulty,New_Behaviour,Run_Index,Success,Iterations,Scenarios,"
                    + "Infeasible_Negatives,Generated_Models,Total_Tokens,Cost_USD,LLM_Latency_Ms,Validation_Ms,Total_Items,"
                    + "Covered_Items,Object_Coverage_Pct,Contributing_Models,Equivalence,"
                    + "Formal_Probes,Formal_Agreeing,Formal_Too_Weak,Formal_Too_Strict,Formal_Undecided,"
                    + "Covered_Item_Ids,Infeasible_Negative_Ids,Error_Log");

            for (Map<String, String> reqData : requirements) {
                runSingleRequirementBenchmark(reqData, metaModel, csvWriter); // Követelményenkénti benchmark futás
            }
        }
        System.out.println("Benchmark kesz! Eredmenyek kimentve: " + outputCsvPath);
        System.out.println("Kizart (szerkezetileg lehetetlen) negativ szcenariok: " + auditPath);
        System.out.println("Az LLM-hivasok teljes naploja: " + logPath);
    }

    public boolean generateStrategyReport(String label, String requirementText, String metaModelPath, Path reportPath)
            throws Exception {
        // Az architektura-abra szerinti folyamat egyetlen kovetelmenyre: keres -> LLM -> validacio -> javitasi hurok
        // -> riport. Ugyanazt a kerest (requestAnswer) es validaciot (validateAnswer) hasznalja, mint a benchmark,
        // csak ground truth, rejtett referencia es meres nelkul.
        String metaModel = Files.readString(Path.of(metaModelPath));
        Files.writeString(Paths.get(CONSTRAINTS_PATH), metaModel);
        metaStatements = validator.statementCount(CONSTRAINTS_PATH);

        List<String> rejections = new ArrayList<>();
        String lastError = null;
        for (int iter = 1; iter <= maxRetries; iter++) {
            System.out.println(" -> " + iter + ". probalkozas (" + model + ")");
            JsonNode root = requestAnswer(requirementText, metaModel, lastError).root();
            ValidatedAnswer answer;
            try {
                if (root.has("formatError")) {
                    throw new IllegalStateException(root.get("formatError").asText());
                }
                answer = validateAnswer(root, metaModel, mapper.createArrayNode(), null);
            } catch (Exception e) {
                // Javitasi hurok: a hibauzenet a kovetkezo keresben visszamegy az LLM-nek.
                lastError = String.valueOf(e.getMessage());
                rejections.add(lastError);
                System.out.println("    HIBA: " + lastError.replace("\r", " ").replace("\n", " "));
                continue;
            }
            TestStrategyGenerator.writeReport(reportPath, new TestStrategyGenerator.ReportInput(label, requirementText,
                    model, metaModel, root, answer.modelsPerScenario(), rejections, maxRetries));
            System.out.println("    SIKERES validacio. Tesztstrategia-riport: " + reportPath);
            return true;
        }
        System.out.println("Nem sikerult ervenyes valaszt kapni " + maxRetries + " probalkozasbol, riport nem keszult.");
        return false;
    }

    private ObjectNode configRecord(String outputCsvPath) {
        ObjectNode config = mapper.createObjectNode();
        config.put("type", "config");
        config.put("model", model);
        config.put("runsPerRequirement", runsPerReq);
        config.put("maxIterations", maxRetries);
        config.put("generationTimeoutSeconds", RefineryValidator.GENERATION_TIMEOUT_SECONDS);
        config.put("formalizationTimeoutSeconds", FormalizationChecker.TIMEOUT_SECONDS);
        config.put("maxModelsPerScenario", maxModelsToExtract);
        config.put("exclusionRule", "declared negative case (negated condition id in 'covers') that is "
                + "unsatisfiable with the structural metamodel (error predicates disabled)");
        config.put("newBehaviour", "requirements with referenceRules: the behaviour is missing from the metamodel; "
                + "coverage is measured on metamodel + hidden reference + scenario facts");
        config.put("formalizationCheck", "for every reference situation and every expected output fact: can it "
                + "be true / can it be false, answered for the hidden reference and for the LLM extension");
        config.set("formalizationSituations", mapper.valueToTree(formalization.situationNames()));
        config.put("gitCommit", gitCommit());
        config.put("refinery", refineryBuild());
        config.put("csv", outputCsvPath);
        return config;
    }

    private static String gitCommit() {
        try {
            Process process = new ProcessBuilder("git", "rev-parse", "--short", "HEAD").redirectErrorStream(true).start();
            String output = new String(process.getInputStream().readAllBytes()).trim();
            return process.waitFor() == 0 ? output : "unknown";
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static String refineryBuild() {
        // A SNAPSHOT jar nem tarolja a pontos buildet: az ujjlenyomata azonositja, igy a gepek osszevethetok.
        try {
            Path jar = Path.of(ModelGenerator.class.getProtectionDomain().getCodeSource().getLocation().toURI());
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar));
            return jar.getFileName() + " sha256:" + HexFormat.of().formatHex(digest).substring(0, 16);
        } catch (Exception e) {
            return "unknown";
        }
    }

    private static Path siblingPath(String outputCsvPath, String prefix, String extension) {
        Path csv = Path.of(outputCsvPath);
        String stem = csv.getFileName().toString().replaceFirst("\\.csv$", "").replaceFirst("^benchmark_results_", "");
        return csv.resolveSibling(prefix + stem + extension);
    }

    private void runSingleRequirementBenchmark(Map<String, String> reqData, String metaModel, PrintWriter csvWriter)
            throws InterruptedException {
        String reqId = reqData.get("id");
        String difficulty = reqData.get("difficulty");
        String requirementText = reqData.get("text");
        RequirementGroundTruth gt = groundTruth.get(reqId);
        if (gt == null) {
            System.out.println("Nincs ground truth bejegyzes ehhez: " + reqId + " - kihagyva.");
            return;
        }
        String reference = references.get(reqId);
        System.out.println("\n=== Teszteles: " + reqId + " [" + difficulty + "]"
                + (reference == null ? "" : " (uj viselkedes, rejtett referencia)") + " ===");

        for (int runIndex = 1; runIndex <= runsPerReq; runIndex++) {
            System.out.println(" -> Futas #" + runIndex);

            String lastError = null;
            boolean isValid = false;
            int iter;
            int scenarioCount = 0;
            int generatedModelCount = 0;
            List<ExcludedScenario> excluded = List.of();
            FormalizationChecker.Result formal = null;
            StringBuilder errorLog = new StringBuilder();
            int totalTokens = 0;
            double totalCost = 0;
            long llmLatencyMs = 0;
            long validationMs = 0;

            ObjectCoverageCalculator.SuiteCoverage coverage =
                    ObjectCoverageCalculator.evaluate(gt, List.of());

            for (iter = 1; iter <= maxRetries && !isValid; iter++) {
                ObjectNode entry = mapper.createObjectNode();
                entry.put("type", "iteration");
                entry.put("req", reqId);
                entry.put("run", runIndex);
                entry.put("iteration", iter);
                entry.put("lastErrorSent", lastError);
                // Az API- es halozati hibakat a requestAnswer ujraprobalja: ezek nem az LLM valaszanak hibai.
                BridgeAnswer bridgeAnswer = requestAnswer(requirementText, metaModel, lastError);
                JsonNode rootNode = bridgeAnswer.root();
                entry.put("latencyMs", bridgeAnswer.latencyMs());
                entry.put("servedModel", rootNode.path("servedModel").asText(""));
                entry.set("temperature", rootNode.get("temperature"));
                entry.set("usage", rootNode.get("usage"));
                ArrayNode verdicts = entry.putArray("scenarios");
                // Az osszes iteracio tokenje szamit, nem csak az utolsoe
                totalTokens += rootNode.path("usage").path("total_tokens").asInt(0);
                totalCost += rootNode.path("usage").path("cost").asDouble(0);
                llmLatencyMs += bridgeAnswer.latencyMs();
                long validationStarted = System.nanoTime();
                try {
                    if (rootNode.has("formatError")) {
                        entry.put("rawContent", rootNode.path("rawContent").asText(""));
                        throw new IllegalStateException(rootNode.get("formatError").asText());
                    }
                    entry.set("answer", withoutMetadata(rootNode));
                    ValidatedAnswer answer = validateAnswer(rootNode, metaModel, verdicts, reference);
                    long iterationValidationMs = (System.nanoTime() - validationStarted) / 1_000_000;
                    validationMs += iterationValidationMs;
                    entry.put("validationMs", iterationValidationMs);
                    isValid = true;
                    scenarioCount = answer.scenarioCount();
                    generatedModelCount = answer.suite().size();
                    excluded = answer.excluded();
                    for (ExcludedScenario scenario : excluded) {
                        auditWriter.printf("%% %s | run %d | iteration %d | %s %s%n%s%n%n",
                                reqId, runIndex, iter, scenario.id(), scenario.covers(), scenario.facts().strip());
                    } // Kiírjuk az adatokat
                    auditWriter.flush(); //Azonnal lemezre írás

                    // A teszt-keszlet az LLM altal tervezett szcenariok peldanymodelljeinek unioja (uj viselkedesnel
                    // a rejtett referenciaval kiegeszitett, "valodi" rendszeren megoldva).
                    coverage = ObjectCoverageCalculator.evaluate(gt, answer.suite());
                    if (reference != null) {
                        // Az elfogadott kiegeszites formalis osszevetese a rejtett referenciaval. Az LLM ebbol
                        // semmit nem lat: a validacios hurok ugyanaz, mint a meglevo viselkedesu kovetelmenyeknel.
                        formal = formalization.check(gt, reference, rootNode.path("missingRefineryCode").asText(""));
                        entry.set("formalization", formalizationJson(formal));
                    }

                    System.out.printf(Locale.US,
                            "    [Iter %d] SIKERES validacio. Szcenariok: %d%s | Grafok: %d | Object coverage: %d/%d (%.1f%%)"
                                    + "%s%n",
                            iter, scenarioCount,
                            excluded.isEmpty() ? "" : " (+" + excluded.size() + " lehetetlen negativ kizarva)",
                            generatedModelCount, coverage.coveredItems(), coverage.totalItems(),
                            coverage.coveragePct(),
                            formal == null ? "" : " | formalizalas: " + formal.verdict() + " (" + formal.agreeing()
                                    + "/" + formal.probes() + " egyezik)");
                    if (!coverage.uncoveredIds().isEmpty()) {
                        System.out.println("      Lefedetlen: " + String.join(", ", coverage.uncoveredIds()));
                    }

                } catch (Exception e) {
                    long iterationValidationMs = (System.nanoTime() - validationStarted) / 1_000_000;
                    validationMs += iterationValidationMs;
                    entry.put("validationMs", iterationValidationMs);
                    String message = String.valueOf(e.getMessage());
                    // Vesszo nelkul csak a CSV-be kerul; az LLM szo szerint kapja (Refinery-ben ',' = AND, ';' = OR).
                    String csvSafe = message.replace("\r", " ").replace("\n", " ").replace(",", ";");
                    System.out.println("    [Iter " + iter + "] HIBA: " + csvSafe);
                    errorLog.append("[").append(csvSafe).append("] ");
                    entry.put("error", message);
                    lastError = message;
                }
                entry.put("accepted", isValid);
                llmLog.println(entry);
                llmLog.flush();
            }

            String finalErrors = errorLog.toString().isEmpty() ? "None" : errorLog.toString();
            String excludedIds = excluded.isEmpty() ? "-" : String.join("|",
                    excluded.stream().map(scenario -> scenario.id() + "(" + scenario.covers()
                            .replaceAll("[\\[\\]\"]", "").replace(",", ";") + ")").toList());

            csvWriter.printf(Locale.US, "%s,%s,%s,%b,%d,%b,%d,%d,%d,%d,%d,%.6f,%d,%d,%d,%d,%.2f,%d,%s,%s,%s,%s,%s,%s,%s,%s,%s%n",
                    model, reqId, difficulty, reference != null, runIndex, isValid, (iter - 1), scenarioCount,
                    excluded.size(), generatedModelCount,
                    totalTokens, totalCost, llmLatencyMs, validationMs, coverage.totalItems(),
                    coverage.coveredItems(), coverage.coveragePct(), coverage.contributingModels(),
                    formal == null ? "n/a" : formal.verdict().name(),
                    formal == null ? "n/a" : String.valueOf(formal.probes()),
                    formal == null ? "n/a" : String.valueOf(formal.agreeing()),
                    formal == null ? "n/a" : String.valueOf(formal.tooWeak()),
                    formal == null ? "n/a" : String.valueOf(formal.tooStrict()),
                    formal == null ? "n/a" : String.valueOf(formal.undecided()),
                    joinIds(coverage.coveredIds()), excludedIds, finalErrors);
            csvWriter.flush();
        }
    }

    private BridgeAnswer requestAnswer(String requirement, String metaModel, String lastError)
            throws InterruptedException {
        String problem = "";
        for (int attempt = 1; attempt <= BRIDGE_ATTEMPTS; attempt++) {
            try {
                long started = System.nanoTime();
                JsonNode root = mapper.readTree(aiClient.getTestStrategy(requirement, metaModel, lastError, model));
                if (!root.has("bridgeError")) {
                    return new BridgeAnswer(root, (System.nanoTime() - started) / 1_000_000);
                }
                problem = root.get("bridgeError").asText();
                if (!root.path("transient").asBoolean(false)) {
                    throw new BridgeFailure("Az LLM API hibat adott (pl. rossz modellnev, kredit, kulcs): " + problem);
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
        throw new BridgeFailure("Az LLM API tartosan nem erheto el: " + problem);
    }

    private static JsonNode withoutMetadata(JsonNode root) {
        if (!(root instanceof ObjectNode object)) {
            return root;
        }
        ObjectNode copy = object.deepCopy();
        copy.remove(List.of("usage", "servedModel", "temperature"));
        return copy;
    }

    private ValidatedAnswer validateAnswer(JsonNode root, String metaModel, ArrayNode verdicts, String reference)
            throws Exception {
        String refineryCode = root.path("missingRefineryCode").asText("");
        if (refineryCode.isBlank()) {
            throw new IllegalStateException("missingRefineryCode is empty.");
        }

        // 1) Gyors szintaktikai / nevfeloldasi ellenorzes a generalt kenyszerekre (generalas nelkul).
        String constraintsFile = metaModel + "\n" + refineryCode;
        int codeOffset = lineBreaks(metaModel + "\n");
        Files.writeString(Paths.get(CONSTRAINTS_PATH), constraintsFile);
        try {
            validator.checkSyntax(CONSTRAINTS_PATH);
        } catch (Exception e) {
            throw new IllegalStateException(locate(e.getMessage(), constraintsFile, codeOffset, Integer.MAX_VALUE, ""));
        }
        // Az LLM csak kiegeszitheti a rendszert (uj pred / error), a meglevo modellt nem modosithatja.
        List<String> foreign = validator.nonRuleStatements(CONSTRAINTS_PATH, metaStatements);
        if (!foreign.isEmpty()) {
            throw new IllegalStateException("missingRefineryCode may only contain pred and error declarations; it must "
                    + "not change the existing model (found: " + String.join(", ", new LinkedHashSet<>(foreign))
                    + "). Put facts into the refineryFacts of the test scenarios.");
        }
        String trueSystem = reference == null ? metaModel : metaModel + "\n" + reference;

        // Minden tesztszcenariot kulon oldunk meg a metamodell + a kenyszerek tetejen.
        // Az osszes elutasitott szcenariot egyszerre jelezzuk vissza, hogy egy javitasi kor eleg legyen.
        JsonNode scenarios = root.path("testScenarios");
        if (!scenarios.isArray() || scenarios.isEmpty()) {
            throw new IllegalStateException("The answer contained no testScenarios.");
        }
        List<Set<String>> suite = new ArrayList<>();
        List<Set<String>> referenceSuite = new ArrayList<>();
        // A riporthoz: szcenarionkent a peldanymodellek, a testScenarios tomb sorrendjeben (kizart szcenarional ures).
        List<List<Set<String>>> modelsPerScenario = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        List<ExcludedScenario> excluded = new ArrayList<>();
        Set<String> conditionIds = new HashSet<>();
        for (JsonNode condition : root.path("strategyData").path("conditions")) {
            conditionIds.add(condition.path("id").asText("").trim());
        }
        int factsOffset = lineBreaks(constraintsFile + "\n");
        int index = 0;
        for (JsonNode scenario : scenarios) {
            index++;
            String id = scenario.path("id").asText("TS" + index);
            String label = id + " " + scenario.path("covers");
            String facts = scenario.path("refineryFacts").asText("");
            ObjectNode verdict = verdicts.addObject();
            verdict.put("id", id);
            verdict.set("covers", scenario.get("covers"));
            if (facts.isBlank()) {
                System.out.println("      " + label + " -> nincs refineryFacts");
                verdict.put("verdict", "NO_FACTS");
                rejected.add("Test scenario " + id + " has no refineryFacts.");
                continue;
            }
            String scenarioFile = constraintsFile + "\n" + facts;
            Files.writeString(Paths.get(SCENARIO_PATH), scenarioFile);
            try {
                validator.checkSyntax(SCENARIO_PATH);
            } catch (Exception e) {
                System.out.println("      " + label + " -> szintaktikai / nevfeloldasi hiba");
                verdict.put("verdict", "SYNTAX_ERROR");
                rejected.add("Test scenario " + id + " rejected: "
                        + locate(e.getMessage(), scenarioFile, codeOffset, factsOffset, id));
                continue;
            }
            try {
                List<Set<String>> models = validator.validateAndExtractModels(SCENARIO_PATH, maxModelsToExtract);
                System.out.printf("      %s -> %d modell%n", label, models.size());
                verdict.put("verdict", "SAT");
                verdict.put("models", models.size());
                suite.addAll(models);
                modelsPerScenario.add(models);
                if (reference != null) {
                    referenceSuite.addAll(referenceModels(trueSystem, facts, label, verdict));
                }
            } catch (UnsatisfiableProblemException | InvalidProblemException e) {
                // Kizarni csak akkor szabad, ha a bemeneti helyzet mar a metamodell SZERKEZETEVEL (tipusok, tartalmazas,
                // multiplicitasok, peldanyok, scope-ok; error predikatumok nelkul) is ellentmondasos, ES az LLM negativ
                // esetnek szanta. Ami csak a rendszer szabalyaival vagy a generalt kenyszerekkel ellentmondasos
                // (pl. tiltott kimenetet allit, vagy a kenyszer egy legalis allapotot zar ki), az bukas marad.
                Feasibility structural = systemFeasibility(metaModel, facts, true);
                if (structural == Feasibility.INFEASIBLE && isNegativeCase(scenario, conditionIds)) {
                    System.out.println("      " + label + " -> szerkezetileg lehetetlen negativ eset: kizarva");
                    verdict.put("verdict", "EXCLUDED_INFEASIBLE_NEGATIVE");
                    excluded.add(new ExcludedScenario(id, scenario.path("covers").toString(), facts));
                    modelsPerScenario.add(List.of());
                } else {
                    String diagnosis = diagnose(structural, trueSystem, facts);
                    System.out.println("      " + label + " -> UNSATISFIABLE (" + DIAGNOSES.get(diagnosis) + ")");
                    verdict.put("verdict", "UNSAT");
                    verdict.put("diagnosis", diagnosis);
                    rejected.add("Test scenario " + id + " is UNSATISFIABLE.");
                }
            } catch (GeneratorTimeoutException e) {
                System.out.println("      " + label + " -> idotullepes");
                verdict.put("verdict", "TIMEOUT");
                rejected.add("Test scenario " + id + " TIMED OUT without a solution.");
            } catch (Exception e) {
                System.out.println("      " + label + " -> egyeb hiba");
                verdict.put("verdict", "ERROR");
                verdict.put("message", String.valueOf(e.getMessage()));
                rejected.add("Test scenario " + id + " rejected: " + e.getMessage());
            }
        }
        if (!rejected.isEmpty()) {
            throw new IllegalStateException(String.join(" ", rejected));
        }
        if (suite.isEmpty()) {
            throw new IllegalStateException("The answer contained no satisfiable test scenario.");
        }
        // Uj viselkedesnel a lefedettseget a rejtett referenciaval kiegeszitett rendszeren merjuk, mert ott a
        // kimeneteket csak az LLM szabalyai kenyszeritenek ki (azok helyesseget a FormalizationChecker meri).
        return new ValidatedAnswer(reference == null ? suite : referenceSuite, scenarios.size() - excluded.size(),
                excluded, modelsPerScenario);
    }

    private List<Set<String>> referenceModels(String trueSystem, String facts, String label, ObjectNode verdict) {
        try {
            Files.writeString(Paths.get(REFERENCE_PATH), trueSystem + "\n" + facts);
            List<Set<String>> models = validator.validateAndExtractModels(REFERENCE_PATH, maxModelsToExtract);
            verdict.put("referenceModels", models.size());
            return models;
        } catch (UnsatisfiableProblemException | InvalidProblemException e) {
            // A szcenario a valodi rendszerben lehetetlen (pl. tiltott kimenetet allit): nem ad lefedettseget.
            System.out.println("      " + label + " -> a rejtett referenciaval kielegithetetlen (nem ad lefedettseget)");
            verdict.put("reference", "UNSAT");
        } catch (GeneratorTimeoutException e) {
            verdict.put("reference", "TIMEOUT");
        } catch (Exception e) {
            verdict.put("reference", "ERROR: " + e.getMessage());
        }
        return List.of();
    }

    private ObjectNode formalizationJson(FormalizationChecker.Result result) {
        ObjectNode node = mapper.createObjectNode();
        node.put("verdict", result.verdict().name());
        node.put("probes", result.probes());
        node.put("agreeing", result.agreeing());
        node.set("undecided", mapper.valueToTree(result.undecidedProbes()));
        ArrayNode disagreements = node.putArray("disagreements");
        for (FormalizationChecker.Disagreement disagreement : result.disagreements()) {
            ObjectNode item = disagreements.addObject();
            item.put("probe", disagreement.probe());
            item.put("reference", disagreement.reference().name());
            item.put("llm", disagreement.llm().name());
            item.put("kind", disagreement.llmTooWeak() ? "LLM_TOO_WEAK" : "LLM_TOO_STRICT");
            item.set("witness", mapper.valueToTree(disagreement.witness()));
        }
        return node;
    }

    private String diagnose(Feasibility structural, String trueSystem, String facts) {
        if (structural == Feasibility.INFEASIBLE) {
            return "STRUCTURALLY_INFEASIBLE_NOT_NEGATIVE";
        }
        if (structural == Feasibility.UNDECIDED) {
            return "UNDECIDED";
        }
        return switch (systemFeasibility(trueSystem, facts, false)) {
            case FEASIBLE -> "CONSTRAINTS_EXCLUDE_LEGAL_STATE";
            case INFEASIBLE -> "CONTRADICTS_SYSTEM_RULES";
            case UNDECIDED -> "UNDECIDED";
        };
    }

    private Feasibility systemFeasibility(String metaModel, String facts, boolean structuralOnly) {
        try {
            Files.writeString(Paths.get(FEASIBILITY_PATH), metaModel + "\n" + facts);
            return validator.checkFeasibility(FEASIBILITY_PATH, structuralOnly);
        } catch (Exception e) {
            return Feasibility.UNDECIDED;
        }
    }

    private static int lineBreaks(String text) {
        return (int) text.chars().filter(c -> c == '\n').count();
    }

    private static String locate(String message, String file, int codeOffset, int factsOffset, String scenarioId) {
        // A Refinery a kozos fajl abszolut soraira hivatkozik, amit az LLM sosem latott: a hely az LLM sajat
        // szovegere fordul (kenyszerek / adott szcenario tenyei), a hibas sor szovegevel egyutt.
        String[] lines = file.split("\n", -1);
        Matcher matcher = LOCATION.matcher(String.valueOf(message));
        StringBuilder located = new StringBuilder();
        while (matcher.find()) {
            int line = Integer.parseInt(matcher.group(1));
            String section;
            int relative;
            if (line > factsOffset) {
                section = "refineryFacts of " + scenarioId;
                relative = line - factsOffset;
            } else if (line > codeOffset) {
                section = "missingRefineryCode";
                relative = line - codeOffset;
            } else {
                section = "metamodel";
                relative = line;
            }
            String source = line >= 1 && line <= lines.length ? lines[line - 1].strip() : "";
            String replacement = "(" + section + " line " + relative + " column " + matcher.group(2)
                    + (source.isEmpty() ? "" : ": `" + source + "`") + ")";
            matcher.appendReplacement(located, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(located);
        return located.toString().replaceFirst("^Errors in resource \\S+:\\s*", "");
    }

    private static boolean isNegativeCase(JsonNode scenario, Set<String> conditionIds) {
        // Negativ eset: a 'covers' az LLM altal deklaralt feltetelek valamelyiket hamisnak jeloli ("!C2").
        for (JsonNode label : scenario.path("covers")) {
            String text = label.asText("").trim();
            if (text.startsWith("!") && conditionIds.contains(text.substring(1).trim())) {
                return true;
            }
        }
        return false;
    }

    private static String joinIds(Set<String> ids) {
        return ids.isEmpty() ? "-" : String.join("|", ids);
    }
}
