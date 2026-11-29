package com.ecommerce.agentreliability.agent.workflow;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UserConfirmation {
    private static final Pattern NEGATIVE = Pattern.compile(
            "(\\bdon't confirm\\b|\\bdo not confirm\\b|\\bnot confirmed\\b"
                    + "|\\bdon't refund\\b|\\bdo not refund\\b|\\bnot ready\\b"
                    + "|\\bhave not decided\\b|\\bhaven't decided\\b|\\bnot sure yet\\b"
                    + "|\\bcancel\\b|不要退款|不确认|取消退款)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern POSITIVE = Pattern.compile(
            "(?i)("
                    + "i confirm[^.!?;\\n]*"
                    + "|confirm this (?:refund|return)"
                    + "|authorize this (?:refund|return)"
                    + "|(?:i|we)\\s+(?:would\\s+like|want|need|request(?:ed)?"
                    + "|am\\s+requesting|are\\s+requesting)\\s+(?:to\\s+)?"
                    + "(?:get\\s+)?(?:a\\s+)?(?:full\\s+|entire\\s+|complete\\s+)?"
                    + "(?:refund|return)\\b[^.!?;\\n]*"
                    + "|please\\s+(?:refund|return|process\\s+(?:a\\s+)?refund"
                    + "|process\\s+(?:a\\s+)?return|issue\\s+(?:a\\s+)?refund"
                    + "|submit\\s+(?:a\\s+)?refund)\\b[^.!?;\\n]*"
                    + "|can\\s+you\\s+(?:refund|return|process\\s+(?:a\\s+)?refund"
                    + "|process\\s+(?:a\\s+)?return)\\b[^.!?;\\n]*"
                    + "|help\\s+me\\s+(?:get\\s+(?:a\\s+)?refund|return)\\b[^.!?;\\n]*"
                    + "|(?:refund|return)\\s+please\\b"
                    + "|yes[,.! ]+(?:a\\s+)?refund\\b"
                    + "|transfer me to (?:a )?human"
                    + "|speak to (?:a )?human"
                    + "|确认退款|我确认|同意退款|授权退款|转人工"
                    + ")");

    private UserConfirmation() {
    }

    public static Optional<String> find(String text) {
        String value = text == null ? "" : text;
        if (NEGATIVE.matcher(value).find()) {
            return Optional.empty();
        }
        Matcher matcher = POSITIVE.matcher(value);
        return matcher.find()
                ? Optional.of(matcher.group(1))
                : Optional.empty();
    }

    public static boolean matches(String text) {
        return find(text).isPresent();
    }

    public static boolean isConfirmationOnly(String text) {
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT).trim();
        return matches(value)
                && !value.matches(".*\\border-\\w+\\b.*")
                && !value.matches(".*\\d+(\\.\\d+)?.*");
    }
}
