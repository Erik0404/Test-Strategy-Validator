package org.thesis.TestStrategyGenerator;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RuleLogic {
    private static final Pattern TOKEN = Pattern.compile("\\s*(\\|\\||&&|[!()|&]|[A-Za-z_]\\w*)");

    public enum Truth {
        TRUE, FALSE, UNKNOWN, ERROR;

        public Truth not() {
            return this == TRUE ? FALSE : this == FALSE ? TRUE : this;
        }

        public Truth and(Truth other) {
            // Belnap-Dunn konjunkcio: also hatar az igazsag-rendezesben (FALSE < UNKNOWN, ERROR < TRUE).
            if (this == FALSE || other == FALSE) {
                return FALSE;
            }
            if (this == TRUE || this == other) {
                return other;
            }
            return other == TRUE ? this : FALSE;
        }

        public Truth or(Truth other) {
            // Belnap-Dunn diszjunkcio: felso hatar az igazsag-rendezesben.
            if (this == TRUE || other == TRUE) {
                return TRUE;
            }
            if (this == FALSE || this == other) {
                return other;
            }
            return other == FALSE ? this : TRUE;
        }

        public Truth merge(Truth other) {
            // Informacios osszevonas: UNKNOWN a semleges elem, egymasnak ellentmondo ertekekbol ERROR lesz.
            if (this == UNKNOWN || this == other) {
                return other;
            }
            return other == UNKNOWN ? this : ERROR;
        }
    }

    private final List<String> tokens = new ArrayList<>();
    private final Set<String> conditionIds = new LinkedHashSet<>();
    private final Function<Map<String, Truth>, Truth> expression;
    private int position;

    private RuleLogic(String logic) {
        String text = logic == null ? "" : logic.strip();
        Matcher matcher = TOKEN.matcher(text);
        int end = 0;
        while (end < text.length()) {
            matcher.region(end, text.length());
            if (!matcher.lookingAt()) {
                throw new IllegalArgumentException("unexpected character '" + text.charAt(end) + "'");
            }
            tokens.add(matcher.group(1));
            end = matcher.end();
        }
        expression = disjunction();
        if (position < tokens.size()) {
            throw new IllegalArgumentException("unexpected '" + tokens.get(position) + "'");
        }
    }

    public static RuleLogic parse(String logic) {
        // Nyelvtan: kifejezes := tag ('||' tag)*, tag := tenyezo ('&&' tenyezo)*,
        // tenyezo := '!' tenyezo | '(' kifejezes ')' | feltetel-azonosito. Az AND / OR / NOT szavak is elfogadottak.
        return new RuleLogic(logic);
    }

    public Truth evaluate(Map<String, Truth> conditionValues) {
        // Negyerteku (Belnap-Dunn) logika: a nem rogzitett feltetel UNKNOWN, az ellentmondasosan rogzitett ERROR.
        // Igy pl. "C1 && C2" hamis, ha C1 hamis, akkor is, ha C2 ismeretlen.
        return expression.apply(conditionValues);
    }

    public Set<String> conditionIds() {
        return conditionIds;
    }

    private Function<Map<String, Truth>, Truth> disjunction() {
        Function<Map<String, Truth>, Truth> result = conjunction();
        while (accept("||", "|", "OR")) {
            Function<Map<String, Truth>, Truth> left = result;
            Function<Map<String, Truth>, Truth> right = conjunction();
            result = values -> left.apply(values).or(right.apply(values));
        }
        return result;
    }

    private Function<Map<String, Truth>, Truth> conjunction() {
        Function<Map<String, Truth>, Truth> result = negation();
        while (accept("&&", "&", "AND")) {
            Function<Map<String, Truth>, Truth> left = result;
            Function<Map<String, Truth>, Truth> right = negation();
            result = values -> left.apply(values).and(right.apply(values));
        }
        return result;
    }

    private Function<Map<String, Truth>, Truth> negation() {
        if (accept("!", "NOT")) {
            Function<Map<String, Truth>, Truth> inner = negation();
            return values -> inner.apply(values).not();
        }
        if (accept("(")) {
            Function<Map<String, Truth>, Truth> inner = disjunction();
            if (!accept(")")) {
                throw new IllegalArgumentException("missing ')'");
            }
            return inner;
        }
        if (position >= tokens.size()) {
            throw new IllegalArgumentException("unexpected end of the expression");
        }
        String id = tokens.get(position++);
        if (!Character.isLetter(id.charAt(0)) && id.charAt(0) != '_') {
            throw new IllegalArgumentException("unexpected '" + id + "'");
        }
        conditionIds.add(id);
        return values -> values.getOrDefault(id, Truth.UNKNOWN);
    }

    private boolean accept(String... options) {
        if (position < tokens.size()) {
            for (String option : options) {
                if (option.equalsIgnoreCase(tokens.get(position))) {
                    position++;
                    return true;
                }
            }
        }
        return false;
    }
}
