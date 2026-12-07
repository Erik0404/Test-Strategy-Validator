package org.thesis;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.thesis.benchmark.BaselineRunner;
import org.thesis.benchmark.BenchmarkRunner;
import org.thesis.benchmark.CoverageComparator;
import org.thesis.benchmark.ManualSuiteRunner;
import org.thesis.refinery.RefineryValidator;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public class Main {

    private static final String META_MODEL = "src/main/resources/temp.problem";
    private static final String GROUND_TRUTH = "src/main/resources/coverage/ground_truth.json";
    private static final String DATASET = "src/main/resources/benchmark_requirements.json";
    private static final Path RESULTS = Path.of("results");
    private static final String PLOT_SCRIPT = "analysis/run_plots.py";
    private static final String DEFAULT_MODEL = "deepseek/deepseek-v4.1-flash";
    private static final int DEFAULT_RUNS = 5;
    private static final String STAMP = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
    private static final Pattern BENCHMARK_NAME = Pattern.compile("benchmark_results_(.+)\\.csv");
    private static String figureLanguage = "both";

    public static void main(String[] args) throws Exception {
        // --lang=hu|en|both barhol megadhato; a tobbi argumentum sorrendje valtozatlan.
        List<String> positional = new ArrayList<>();
        for (String arg : args) {
            if (arg.startsWith("--lang=")) {
                figureLanguage = arg.substring("--lang=".length()).toLowerCase();
            } else {
                positional.add(arg);
            }
        }
        if (!List.of("hu", "en", "both").contains(figureLanguage)) {
            throw new IllegalArgumentException("--lang csak hu, en vagy both lehet.");
        }
        args = positional.toArray(String[]::new);
        String mode = args.length > 0 ? args[0].toLowerCase() : "manual";
        Files.createDirectories(RESULTS);

        switch (mode) {
            case "manual" -> runManual();
            case "generate" -> runGenerate(args);
            case "benchmark" -> runBenchmark(args);
            case "compare" -> runCompare(benchmarkArgument(args));
            case "plots" -> runPlots(benchmarkArgument(args));
            case "explore" -> runExplore(args);
            case "solver" -> runSolverOnly(args);
            case "baseline" -> runPlainLlm(args);
            case "baseline-reeval" -> {
                if (args.length < 2) {
                    throw new IllegalArgumentException("Hasznalat: baseline-reeval <results/plain_llm_log_*.jsonl>");
                }
                new BaselineRunner().reevaluatePlainLlm(args[1], META_MODEL, GROUND_TRUTH);
            }
            case "all" -> {
                runManual();
                Path benchmark = runBenchmark(args);
                runCompare(benchmark);
                runPlots(benchmark);
            }
            default -> {
                System.out.println("""
                        Hasznalat: Main <mode>
                          generate   - generate <kovetelmeny> [modell]: a teljes folyamat EGY kovetelmenyre (LLM -> validacio
                                       -> javitasi hurok), a vegen tesztstrategia-riporttal (results/TestStrategy_*.md).
                                       <kovetelmeny>: azonosito a benchmark_requirements.json-bol (pl. REQ_02), egy
                                       szovegfajl eleresi utja, vagy maga a kovetelmeny szovege idezojelben
                          manual     - a kezzel irt (golden) teszt-keszletek futtatasa es lefedettsegmerese (nincs LLM hivas)
                          benchmark  - benchmark [modell] [futas/kovetelmeny]: az LLM altal generalt teszt-keszletek
                                       merese (LLM hivasokkal); alapertelmezes: deepseek/deepseek-v4.1-flash, 5 futas
                          compare    - compare [benchmark-csv]: a kezi es a generalt eredmeny osszevetese
                          plots      - plots [benchmark-csv]: szakdolgozatba illo abrak es tablazatok (Python)
                          explore    - explore <szcenario-fajl> [modellek szama]: a metamodell + szcenario
                                       megoldasainak kiirasa, pontosan azokkal a tenyekkel, amiket a meres lat
                          solver     - solver [modellek szama]: alapmeres LLM nelkul, a Refinery a rendszerleirasbol
                                       iranyitas nelkul general modelleket (alapertelmezes: 100), es merjuk a lefedettseget
                          baseline   - baseline [modell] [futas/kovetelmeny]: alapmeres metamodell nelkul, az LLM csak a
                                       kovetelmenyt kapja; a tesztesetek lehetosege, az elvart kimenetek helyessege es a
                                       lefedettseg ugyanugy merve, mint a benchmarkban
                          baseline-reeval - baseline-reeval <naplo>: a baseline naplozott valaszainak ujraertekelese
                                       uj LLM-hivas nelkul (csak ahol a tesztesetek tenyei valtoztak), *_reeval.csv
                          all        - all [modell] [futas/kovetelmeny]: manual + benchmark + compare + plots
                          --lang=hu|en|both  az abrak nyelve (plots / all), alapertelmezes: both
                        Minden kimenet idobelyeggel (es a modell nevevel) a results/ mappaba kerul; compare es plots
                        alapbol a legfrissebb benchmark_results_*.csv fajlt hasznalja.""");
            }
        }
    }

    private static Path runManual() throws Exception {
        System.out.println("### 1. lepes: kezi (golden) teszt-keszlet lefedettsege ###");
        Path csv = RESULTS.resolve("manual_coverage_" + STAMP + ".csv");
        Path report = RESULTS.resolve("ManualCoverageReport_" + STAMP + ".md");
        new ManualSuiteRunner(10).run(GROUND_TRUTH, META_MODEL, csv.toString(), report.toString());
        return csv;
    }

    private static void runGenerate(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Hasznalat: generate <kovetelmeny-azonosito | szovegfajl | \"kovetelmeny szovege\"> [modell]");
        }
        String model = args.length > 2 ? args[2] : DEFAULT_MODEL;
        // A kovetelmeny harom modon adhato meg: azonosito a keszletbol, szovegfajl, vagy maga a szoveg.
        String label = "custom";
        String requirement = args[1];
        List<Map<String, String>> dataset = new ObjectMapper().readValue(Files.readString(Path.of(DATASET)),
                new TypeReference<>() {});
        Map<String, String> known = dataset.stream()
                .filter(entry -> args[1].equalsIgnoreCase(entry.get("id"))).findFirst().orElse(null);
        if (known != null) {
            label = known.get("id");
            requirement = known.get("text");
        } else if (isFile(args[1])) {
            label = Path.of(args[1]).getFileName().toString().replaceFirst("\\.[^.]+$", "");
            requirement = Files.readString(Path.of(args[1])).strip();
        } else if (!args[1].strip().contains(" ")) {
            // Egyetlen szo nem kovetelmenyszoveg: elirt azonosito vagy hianyzo fajl, ne menjen el az LLM-nek.
            throw new IllegalArgumentException("Ismeretlen kovetelmeny: '" + args[1] + "' (nem azonosito a "
                    + DATASET + " fajlban, es nem letezo fajl). Ismert azonositok: "
                    + String.join(", ", dataset.stream().map(entry -> entry.get("id")).toList()));
        }
        System.out.println("### Tesztstrategia generalasa (" + label + ", " + model + ") ###");
        System.out.println(requirement);
        String tag = (label + "_" + model).replaceAll("[^A-Za-z0-9._-]+", "-");
        Path report = RESULTS.resolve("TestStrategy_" + STAMP + "_" + tag + ".md");
        // Legfeljebb 3 probalkozas: ugyanaz a javitasi hurok, mint a benchmarkban.
        new BenchmarkRunner(3, 1, model).generateStrategyReport(label, requirement, META_MODEL, report);
    }

    private static boolean isFile(String argument) {
        try {
            return Files.isRegularFile(Path.of(argument));
        } catch (InvalidPathException e) {
            return false;
        }
    }

    private static Path runBenchmark(String[] args) throws Exception {
        String model = args.length > 1 ? args[1] : DEFAULT_MODEL;
        int runs = args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_RUNS;
        System.out.println("### 2. lepes: LLM altal generalt teszt-keszletek (" + model + ", " + runs + " futas) ###");
        String modelTag = model.replaceAll("[^A-Za-z0-9.-]+", "-");
        Path csv = RESULTS.resolve("benchmark_results_" + STAMP + "_" + modelTag + ".csv");
        // 3 javitasi iteracio engedelyezett, kovetelmenyenkent 'runs' fuggetlen futas
        new BenchmarkRunner(3, runs, model).run(DATASET, META_MODEL, GROUND_TRUTH, csv.toString());
        return csv;
    }

    private static void runCompare(Path benchmark) throws Exception {
        System.out.println("### 3. lepes: kezi vs. generalt osszevetes ###");
        Path output = RESULTS.resolve("coverage_comparison_" + tagOf(benchmark) + ".csv");
        new CoverageComparator().report(GROUND_TRUTH, manualCsv().toString(), benchmark.toString(), output.toString());
    }

    private static void runPlots(Path benchmark) throws Exception {
        System.out.println("### 4. lepes: abrak es tablazatok ###");
        List<String> arguments = List.of(PLOT_SCRIPT,
                "--benchmark", benchmark.toString(),
                "--manual", manualCsv().toString(),
                "--ground-truth", GROUND_TRUTH,
                "--lang", figureLanguage,
                "--out", RESULTS.resolve("figures_" + tagOf(benchmark)).toString());

        for (String python : List.of("py", "python", "python3")) {
            List<String> command = new ArrayList<>();
            command.add(python);
            command.addAll(arguments);
            Process process;
            try {
                process = new ProcessBuilder(command).inheritIO().start();
            } catch (IOException notInstalled) {
                continue;
            }
            int exitCode = process.waitFor();
            if (exitCode != 0) {
                throw new IllegalStateException("Az abrakeszito szkript hibaval allt le (kilepesi kod: " + exitCode + ").");
            }
            return;
        }
        throw new IllegalStateException("Nem talalhato Python (py / python / python3). Telepits Python 3.10+ verziot.");
    }

    private static Path benchmarkArgument(String[] args) throws IOException {
        if (args.length > 1) {
            return Path.of(args[1]);
        }
        Path latest = latest("benchmark_results_");
        if (latest == null) {
            throw new IllegalStateException("Nincs benchmark_results_*.csv a " + RESULTS + " mappaban - futtasd elobb a 'benchmark' modot.");
        }
        return latest;
    }

    private static Path manualCsv() throws Exception {
        Path latest = latest("manual_coverage_");
        return latest != null ? latest : runManual();
    }

    private static Path latest(String prefix) throws IOException {
        try (Stream<Path> files = Files.list(RESULTS)) {
            return files
                    .filter(path -> path.getFileName().toString().startsWith(prefix))
                    .filter(path -> path.getFileName().toString().endsWith(".csv"))
                    .max(Comparator.comparing(path -> path.getFileName().toString()))
                    .orElse(null);
        }
    }

    private static String tagOf(Path benchmark) {
        String name = benchmark.getFileName().toString();
        Matcher matcher = BENCHMARK_NAME.matcher(name);
        if (matcher.matches()) {
            return matcher.group(1);
        }
        return name.endsWith(".csv") ? name.substring(0, name.length() - 4) : name;
    }

    private static void runSolverOnly(String[] args) throws Exception {
        int maxModels = args.length > 1 ? Integer.parseInt(args[1]) : 100;
        System.out.println("### Alapmeres: csak Refinery, " + maxModels + " modell ###");
        Path csv = RESULTS.resolve("solver_only_" + STAMP + ".csv");
        new BaselineRunner().runSolverOnly(DATASET, META_MODEL, GROUND_TRUTH, csv.toString(), maxModels);
    }

    private static void runPlainLlm(String[] args) throws Exception {
        String model = args.length > 1 ? args[1] : DEFAULT_MODEL;
        int runs = args.length > 2 ? Integer.parseInt(args[2]) : DEFAULT_RUNS;
        System.out.println("### Alapmeres: csak LLM (" + model + ", " + runs + " futas) ###");
        String modelTag = model.replaceAll("[^A-Za-z0-9.-]+", "-");
        Path csv = RESULTS.resolve("plain_llm_" + STAMP + "_" + modelTag + ".csv");
        new BaselineRunner().runPlainLlm(DATASET, META_MODEL, GROUND_TRUTH, csv.toString(), model, runs);
    }

    private static void runExplore(String[] args) throws Exception {
        Path target = Path.of(META_MODEL);
        if (args.length > 1) {
            target = Path.of("src/main/resources/explore_run.problem");
            Files.writeString(target, Files.readString(Path.of(META_MODEL)) + "\n" + Files.readString(Path.of(args[1])));
        }
        int count = args.length > 2 ? Integer.parseInt(args[2]) : 2;

        List<Set<String>> models = new RefineryValidator().validateAndExtractModels(target.toString(), count);
        for (int i = 0; i < models.size(); i++) {
            System.out.println("\n--- Model " + (i + 1) + " ---");
            models.get(i).stream().sorted().forEach(fact -> System.out.println("  " + fact));
        }
    }
}
