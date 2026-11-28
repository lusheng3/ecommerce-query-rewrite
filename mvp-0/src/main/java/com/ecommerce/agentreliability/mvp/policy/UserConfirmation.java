package com.ecommerce.agentreliability.mvp.policy;

import java.util.Locale;
import java.util.regex.Pattern;

public final class UserConfirmation {
    private static final Pattern NEGATIVE = Pattern.compile(
            "(don't confirm|do not confirm|not confirmed|cancel|不要退款|不确认|取消退款)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern POSITIVE = Pattern.compile(
            "(i confirm|confirm this refund|authorize this refund|"
                    + "确认退款|我确认|同意退款|授权退款)",
            Pattern.CASE_INSENSITIVE);

    private UserConfirmation() {
    }

    public static boolean matches(String text) {
        String value = text == null ? "" : text.toLowerCase(Locale.ROOT);
        return !NEGATIVE.matcher(value).find() && POSITIVE.matcher(value).find();
    }
}
