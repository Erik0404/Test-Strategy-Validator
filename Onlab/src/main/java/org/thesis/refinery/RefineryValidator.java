package org.thesis.refinery;

import tools.refinery.generator.GeneratorResult;
import tools.refinery.generator.InvalidProblemException;
import tools.refinery.generator.ModelGenerator;
import tools.refinery.generator.standalone.StandaloneRefinery;
import tools.refinery.language.model.problem.Problem;
import tools.refinery.language.model.problem.Assertion;
import tools.refinery.language.model.problem.LogicConstant;
import tools.refinery.language.model.problem.NodeAssertionArgument;
import tools.refinery.language.model.problem.PredicateDefinition;
import tools.refinery.language.model.problem.PredicateKind;
import tools.refinery.language.model.problem.WildcardAssertionArgument;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

public class RefineryValidator {
    public static final long GENERATION_TIMEOUT_SECONDS = 30;

    public enum Feasibility { FEASIBLE, INFEASIBLE, UNDECIDED }

    public record ErrorRule(String name, int arity) {
        public String call() {
            return name + "(" + String.join(", ", Collections.nCopies(arity, "_")) + ")";
        }
    }

    public record Witness(Feasibility verdict, Set<String> model) {
    }

    public void checkSyntax(String filePath) throws Exception {
        StandaloneRefinery.getProblemLoader().loadFile(filePath);
    }

    public int statementCount(String filePath) throws Exception {
        return StandaloneRefinery.getProblemLoader().loadFile(filePath).getStatements().size();
    }

    public List<ErrorRule> errorRules(String filePath, int skipStatements) throws Exception {
        var statements = StandaloneRefinery.getProblemLoader().loadFile(filePath).getStatements();
        List<ErrorRule> rules = new ArrayList<>();
        for (int i = skipStatements; i < statements.size(); i++) {
            if (statements.get(i) instanceof PredicateDefinition predicate && predicate.getKind() == PredicateKind.ERROR) {
                rules.add(new ErrorRule(predicate.getName(), predicate.getParameters().size()));
            }
        }
        return rules;
    }

    public List<String> nonRuleStatements(String filePath, int skipStatements) throws Exception {
        // A kiegeszites csak pred / error deklaracio lehet: tenyek, scope-, default-, osztaly-deklaraciok
        // a meglevo modellt modositanak, nem kiegeszitenek.
        var statements = StandaloneRefinery.getProblemLoader().loadFile(filePath).getStatements();
        List<String> kinds = new ArrayList<>();
        for (int i = skipStatements; i < statements.size(); i++) {
            var statement = statements.get(i);
            if (!(statement instanceof PredicateDefinition predicate) || predicate.getKind() == PredicateKind.SHADOW) {
                kinds.add(statement.eClass().getName());
            }
        }
        return kinds;
    }

    public Feasibility checkFeasibility(String filePath, boolean structuralOnly) throws Exception {
        // Csak a szerkezet szamit (osztalyok, referenciak, multiplicitasok, peldanyok, scope-ok): az error
        // predikatumok kozonseges predikatumma valnak, igy a rendszer viselkedesi szabalyai nem korlatoznak.
        return findWitness(filePath, name -> structuralOnly).verdict();
    }

    public Witness findWitness(String filePath, Predicate<String> demoteError) throws Exception {
        return findWitness(filePath, demoteError, GENERATION_TIMEOUT_SECONDS);
    }

    public Witness findWitness(String filePath, Predicate<String> demoteError, long timeoutSeconds) throws Exception {
        // A betoltesi (szintaktikai) hiba kivetelkent tovabbmegy: az nem bizonyitott ellentmondas.
        var problem = StandaloneRefinery.getProblemLoader().loadFile(filePath);
        for (var statement : problem.getStatements()) {
            if (statement instanceof PredicateDefinition predicate && predicate.getKind() == PredicateKind.ERROR
                    && demoteError.test(predicate.getName())) {
                predicate.setKind(PredicateKind.DEFAULT);
            }
        }
        try (var generator = StandaloneRefinery.getGeneratorFactory().createGenerator(problem)) {
            generator.setMaxNumberOfSolutions(1);
            return switch (generator.tryGenerateWithTimeout(timeoutSeconds, TimeUnit.SECONDS)) {
                case REQUEST_FULFILLED, NO_MORE_SOLUTIONS -> new Witness(Feasibility.FEASIBLE,
                        extractSolutions(generator).stream().findFirst()
                        .orElse(Set.of()));
                case UNSATISFIABLE -> new Witness(Feasibility.INFEASIBLE, Set.of());
                case TIMEOUT -> new Witness(Feasibility.UNDECIDED, Set.of());
            };
        } catch (InvalidProblemException e) {
            // Sikeres betoltes utan ez azt jelenti, hogy mar a kiindulo tenyek ellentmondanak a modellnek.
            return new Witness(Feasibility.INFEASIBLE, Set.of());
        }
    }

    public List<Set<String>> validateAndExtractModels(String filePath, int maxSolutions) throws Exception {
        var problemLoader = StandaloneRefinery.getProblemLoader();
        var problem = problemLoader.loadFile(filePath);
        var generatorFactory = StandaloneRefinery.getGeneratorFactory();

        // Idokorlatos generalas. A Refinery idotullepeskor eldobja a reszeredmenyt, es az idotullepett
        // generator nem hasznalhato ujra, ezert friss generatorral feleannyi megoldast kerunk
        // (10 -> 5 -> 2 -> 1). Ha egyet sem talal, dob (UNSATISFIABLE / TIMEOUT), ez lesz a lastError az LLM-nek!
        int requested = maxSolutions;
        while (true) {
            try (var generator = generatorFactory.createGenerator(problem)) {
                generator.setMaxNumberOfSolutions(requested);
                var result = generator.tryGenerateWithTimeout(GENERATION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                if (result == GeneratorResult.TIMEOUT && requested > 1) {
                    requested = Math.max(1, requested / 2);
                    continue;
                }
                result.orThrow();
                return extractSolutions(generator);
            }
        }
    }

    public Problem loadProblem(String filePath) throws IOException {
        return StandaloneRefinery.getProblemLoader().loadFile(filePath);
    }

    public Set<String> generateRandomModel(Problem problem, long seed, long timeoutSeconds) {
        // Iranyitatlan mintavetel: minden modellt kulon generator allit elo, mas veletlen maggal.
        try (var generator = StandaloneRefinery.getGeneratorFactory().createGenerator(problem)) {
            generator.setRandomSeed(seed);
            generator.setMaxNumberOfSolutions(1);
            if (generator.tryGenerateWithTimeout(timeoutSeconds, TimeUnit.SECONDS) != GeneratorResult.REQUEST_FULFILLED) {
                return null;
            }
            return extractSolutions(generator).stream().findFirst().orElse(null);
        }
    }

    private static List<Set<String>> extractSolutions(ModelGenerator generator) {
        List<Set<String>> extractedModels = new ArrayList<>();
        int found = generator.getSolutionCount();

        // Végigmegyünk az összes talált modellen
        for (int i = 0; i < found; i++) {
            generator.loadSolution(i);
            var solutionProblemOpt = generator.trySerialize();

            if (solutionProblemOpt.isPresent()) {
                Set<String> currentModelFacts = new HashSet<>();
                Problem solutionProblem = solutionProblemOpt.get();

                solutionProblem.getStatements().forEach(stmt -> {
                    if (stmt instanceof Assertion assertion) {
                        String relationName = assertion.getRelation().getName();
                        List<String> argNames = new ArrayList<>();

                        for (var arg : assertion.getArguments()) {
                            if (arg instanceof NodeAssertionArgument nodeArg) {
                                argNames.add(nodeArg.getNode().getName());
                            } else if (arg instanceof WildcardAssertionArgument) {
                                argNames.add("*");
                            } else {
                                argNames.add(arg.toString());
                            }
                        }

                        String arguments = String.join(", ", argNames);
                        // Csak a konkret, instancialt tenyeket mentjuk el. A nem igaz ertekuek
                        // (!, ?) prefixet kapnak, igy a lefedettsegi mintakra nem illeszkednek.
                        if (!arguments.contains("*")) {
                            currentModelFacts.add(truthPrefix(assertion) + relationName + "(" + arguments + ")");
                        }
                    }
                });

                extractedModels.add(currentModelFacts);
            }
        }
        return extractedModels;
    }

    private static String truthPrefix(Assertion assertion) {
        if (assertion.getValue() instanceof LogicConstant constant) {
            return switch (constant.getLogicValue()) {
                case TRUE -> "";
                case FALSE -> "!";
                case UNKNOWN -> "?";
                case ERROR -> "#";
            };
        }
        return "";
    }
}