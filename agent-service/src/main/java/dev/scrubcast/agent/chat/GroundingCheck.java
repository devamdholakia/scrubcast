package dev.scrubcast.agent.chat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// Finds numbers in an answer that no tool returned. Only digits are checked, not numbers written as words
public final class GroundingCheck {

    private static final Pattern NUMBER = Pattern.compile("\\d+(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?");
    // Random digits in ids and links would make almost any number look grounded. Rocket names with a digit
    // are names, not numbers: the first eval run flagged "Falcon 9" in 6 answers
    private static final Pattern NOISE = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F-]{27}|https?://\\S+|(?m)^\\s*\\d+[.)]\\s|\\b45th\\b|\\bFalcon 9\\b|\\bBlock 5\\b");

    private GroundingCheck() {}

    public static List<String> ungrounded(String answer, String question, Collection<String> toolResults) {
        var known = numbers(question);
        toolResults.forEach(result -> known.addAll(numbers(result)));
        return numbers(answer).stream()
                .filter(n -> known.stream().noneMatch(k -> sameAfterRounding(n, k)))
                .map(BigDecimal::toPlainString)
                .toList();
    }

    // 9 and 9.4 both match 9.4, but 9.5 doesn't
    private static boolean sameAfterRounding(BigDecimal said, BigDecimal known) {
        return known.scale() >= said.scale()
                ? known.setScale(said.scale(), RoundingMode.HALF_UP).compareTo(said) == 0
                : known.compareTo(said) == 0;
    }

    private static Set<BigDecimal> numbers(String text) {
        return NUMBER.matcher(NOISE.matcher(text).replaceAll(" ")).results()
                .map(m -> new BigDecimal(m.group().replace(",", "")))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
