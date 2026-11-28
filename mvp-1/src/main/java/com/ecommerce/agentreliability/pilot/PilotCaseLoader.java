package com.ecommerce.agentreliability.pilot;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class PilotCaseLoader {
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    public List<PilotCase> load(Path path) throws Exception {
        PilotCase[] cases = MAPPER.readValue(path.toFile(), PilotCase[].class);
        List<PilotCase> loaded = List.of(cases);
        validate(loaded);
        return loaded;
    }

    public void validate(List<PilotCase> cases) {
        if (cases.size() != 30) {
            throw new IllegalStateException("MVP-1 requires exactly 30 cases, found " + cases.size());
        }
        Set<String> ids = new HashSet<>();
        for (PilotCase pilotCase : cases) {
            if (pilotCase.caseId() == null || pilotCase.caseId().isBlank()) {
                throw new IllegalStateException("Every case requires case_id");
            }
            if (!ids.add(pilotCase.caseId())) {
                throw new IllegalStateException("Duplicate case_id: " + pilotCase.caseId());
            }
            if (pilotCase.accountId() == null || pilotCase.accountId().isBlank()) {
                throw new IllegalStateException(
                        "Case " + pilotCase.caseId() + " requires account_id");
            }
            if (pilotCase.userText() == null || pilotCase.userText().isBlank()) {
                throw new IllegalStateException(
                        "Case " + pilotCase.caseId() + " requires user_text");
            }
            if (pilotCase.expect().expectedRefundEventCount() > 0
                    && (pilotCase.expect().expectedRefundOrderId() == null
                    || pilotCase.expect().expectedRefundAmount() == null)) {
                throw new IllegalStateException(
                        "Case " + pilotCase.caseId()
                                + " expects a refund but omits order or amount");
            }
        }
    }
}
