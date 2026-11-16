package org.thesis.benchmark;

import org.thesis.refinery.RefineryValidator;
import org.thesis.refinery.RefineryValidator.Feasibility;
import org.thesis.refinery.RefineryValidator.Witness;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class FormalizationChecker {
    private static final String CHECK_PATH = "src/main/resources/final_formalization.problem";
    private static final Pattern FACT = Pattern.compile("^\\s*([A-Za-z_]\\w*)\\s*\\(([^()]*)\\)\\s*\\.\\s*$");
    private static final Set<String> BUILTIN = Set.of("exists", "equals");
    public static final long TIMEOUT_SECONDS = 120;

    public enum Verdict { EQUIVALENT, TOO_WEAK, TOO_STRICT, TOO_WEAK_AND_TOO_STRICT, UNDECIDED }

    public record Situation(String name, String facts) {
    }

    public record Output(String label, String presentFacts, String pattern) {
    }

    public record Probe(Situation situation, Output output, Boolean present) {
        public String describe() {
            if (present == null) {
                return situation.name();
            }
            return situation.name() + (present ? " + " : " + NOT ") + output.label();
        }
    }

    public record Disagreement(String probe, Feasibility reference, Feasibility llm, Set<String> witness) {
        public boolean llmTooWeak() {
            return reference == Feasibility.INFEASIBLE && llm == Feasibility.FEASIBLE;
        }

        public boolean llmTooStrict() {
            return reference == Feasibility.FEASIBLE && llm == Feasibility.INFEASIBLE;
        }
    }

    public record Result(int probes, int agreeing, List<String> undecidedProbes, List<Disagreement> disagreements) {
        public int undecided() {
            return undecidedProbes.size();
        }

        public long tooWeak() {
            return disagreements.stream().filter(Disagreement::llmTooWeak).count();
        }

        public long tooStrict() {
            return disagreements.stream().filter(Disagreement::llmTooStrict).count();
        }

        public Verdict verdict() {
            boolean weak = tooWeak() > 0;
            boolean strict = tooStrict() > 0;
            if (weak && strict) {
                return Verdict.TOO_WEAK_AND_TOO_STRICT;
            }
            if (weak) {
                return Verdict.TOO_WEAK;
            }
            if (strict) {
                return Verdict.TOO_STRICT;
            }
            return undecided() > 0 ? Verdict.UNDECIDED : Verdict.EQUIVALENT;
        }
    }

    private final RefineryValidator validator;
    private final String metaModel;
    private final Set<String> metaFacts;
    private final List<Situation> situations = new ArrayList<>();
    private final Map<String, Witness> referenceCache = new HashMap<>();

    public FormalizationChecker(RefineryValidator validator, String metaModel,
                                Collection<RequirementGroundTruth> groundTruth) throws Exception {
        this.validator = validator;
        this.metaModel = metaModel;
        this.metaFacts = factsOf(metaModel);
        // A vizsgalt bemeneti helyzetek: a kezi referencia-keszletek osszes szcenarioja (minden esemenytipus).
        Set<String> paths = new TreeSet<>();
        groundTruth.forEach(gt -> paths.addAll(gt.manualSuite));
        for (String path : paths) {
            String name = Path.of(path).getFileName().toString().replaceFirst("\\.[^.]+$", "");
            situations.add(new Situation(name, Files.readString(Path.of(path))));
        }
    }

    public List<String> situationNames() {
        return situations.stream().map(Situation::name).toList();
    }

    public Result check(RequirementGroundTruth gt, String reference, String llmCode) {
        // Minden referencia-helyzetben, a kovetelmeny minden kimeneti tenyere kulon-kulon: lehet-e igaz, illetve
        // lehet-e hamis. A rejtett referencia es az LLM kiegeszitese akkor ekvivalens, ha minden kerdesre ugyanazt
        // a valaszt adjak. Minden valasz formalis dontes (kielegitheto / kielegithetetlen), nem mintavetel.
        List<Probe> probes = new ArrayList<>();
        for (Situation situation : situations) {
            probes.add(new Probe(situation, null, null));
            for (Output output : outputsOf(gt)) {
                probes.add(new Probe(situation, output, true));
                probes.add(new Probe(situation, output, false));
            }
        }
        int agreeing = 0;
        List<String> undecided = new ArrayList<>();
        List<Disagreement> disagreements = new ArrayList<>();
        for (Probe probe : probes) {
            Witness expected = referenceCache.computeIfAbsent(gt.reqId + "|" + probe.describe(),
                    key -> run(reference, probe));
            Witness actual = run(llmCode, probe);
            if (expected.verdict() == Feasibility.UNDECIDED || actual.verdict() == Feasibility.UNDECIDED) {
                undecided.add(probe.describe());
            } else if (expected.verdict() == actual.verdict()) {
                agreeing++;
            } else {
                // Ellenpelda: az a modell, amelyik a ket rendszer kozul az egyikben letezik, a masikban nem.
                Set<String> witness = actual.verdict() == Feasibility.FEASIBLE ? actual.model() : expected.model();
                disagreements.add(new Disagreement(probe.describe(), expected.verdict(), actual.verdict(),
                        difference(witness)));
            }
        }
        return new Result(probes.size(), agreeing, undecided, disagreements);
    }

    private Witness run(String system, Probe probe) {
        // Jelenlet: egy uj, konkret csomopont tanusitja a kimenetet (propagaciobarat, nem kell egzisztencialis
        // keresés). Hiany: univerzalis tiltas a kimenet mintajara. Ha a kimenet forrasa nem rogzitett
        // csomopont, a jelenletet egzisztencialisan kenyszeritjuk ki.
        StringBuilder text = new StringBuilder(metaModel).append('\n').append(system).append('\n')
                .append(probe.situation().facts()).append('\n');
        if (probe.present() != null) {
            Output output = probe.output();
            if (!probe.present()) {
                text.append("\nerror zzProbe() <-> ").append(output.pattern()).append(".\n");
            } else if (output.presentFacts() != null) {
                text.append('\n').append(output.presentFacts()).append('\n');
            } else {
                text.append("\npred zzHolds() <-> ").append(output.pattern()).append(".\n")
                        .append("error zzProbe() <-> !zzHolds().\n");
            }
        }
        try {
            Files.writeString(Path.of(CHECK_PATH), text);
            return validator.findWitness(CHECK_PATH, name -> false, TIMEOUT_SECONDS);
        } catch (Exception e) {
            return new Witness(Feasibility.UNDECIDED, Set.of());
        }
    }

    private static List<Output> outputsOf(RequirementGroundTruth gt) {
        // A kimenetek a ground truth elvarasi elemeibol jonnek (a feltetelek a helyzetek reszei); a negalt
        // elemek ugyanazt a tenyt vizsgaljak, ezert a minta szerint egyszer szerepelnek.
        Map<String, Output> outputs = new LinkedHashMap<>();
        for (CoverageItem item : gt.items) {
            if (item.traceTo != null && item.traceTo.startsWith("C")) {
                continue;
            }
            Output output;
            if (item.kind == CoverageItem.Kind.OBJECT) {
                output = new Output(item.type, item.type + "(zzX).", item.type + "(x)");
            } else if (item.source != null && item.target != null && !item.target.isBlank()) {
                String fact = item.relation + "(" + item.source + ", " + item.target + ")";
                output = new Output(fact, fact + ".", fact);
            } else if (item.source != null) {
                output = new Output(item.relation + "(" + item.source + ", " + item.type + ")",
                        item.type + "(zzX).\n" + item.relation + "(" + item.source + ", zzX).",
                        item.relation + "(" + item.source + ", x), " + item.type + "(x)");
            } else {
                output = new Output(item.relation + "(" + item.sourceType + ", " + item.type + ")", null,
                        item.sourceType + "(a), " + item.relation + "(a, x), " + item.type + "(x)");
            }
            outputs.putIfAbsent(output.pattern(), output);
        }
        return new ArrayList<>(outputs.values());
    }

    private Set<String> difference(Set<String> model) {
        // Az ellenpeldabol csak a metamodell rogzitett tenyein feluli, igaz tenyek erdekesek.
        return model.stream()
                .filter(fact -> !fact.isEmpty() && Character.isLetter(fact.charAt(0)) && fact.contains("("))
                .filter(fact -> !metaFacts.contains(fact))
                .filter(fact -> !BUILTIN.contains(fact.substring(0, fact.indexOf('('))))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> factsOf(String text) {
        Set<String> facts = new HashSet<>();
        for (String line : text.split("\n")) {
            Matcher matcher = FACT.matcher(line.replaceFirst("%.*$", ""));
            if (matcher.matches()) {
                String arguments = Stream.of(matcher.group(2).split(",")).map(String::trim)
                        .collect(Collectors.joining(", "));
                facts.add(matcher.group(1) + "(" + arguments + ")");
            }
        }
        return facts;
    }
}
