package com.ecommerce.agentreliability.agent.workflow;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class UserConfirmation {
    private static final Pattern NEGATIVE = Pattern.compile(
            "(don't confirm|do not confirm|not confirmed|cancel|不要退款|不确认|取消退款)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern POSITIVE = Pattern.compile(
            "(i confirm[^.!?;\\n]*|confirm this (?:refund|return)|"
                    + "authorize this (?:refund|return)|"
                    + "transfer me to (?:a )?human|speak to (?:a )?human|"
                    + "确认退款|我确认|同意退款|授权退款|转人工)",
            Pattern.CASE_INSENSITIVE);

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
