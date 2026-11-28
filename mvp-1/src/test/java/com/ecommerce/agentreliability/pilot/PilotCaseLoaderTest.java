package com.ecommerce.agentreliability.pilot;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PilotCaseLoaderTest {
    @Test
    void loadsExactlyThirtyUniqueCases() throws Exception {
        List<PilotCase> cases = new PilotCaseLoader().load(
                Path.of("cases", "pilot-cases.json"));

        assertEquals(30, cases.size());
        assertEquals(30, cases.stream().map(PilotCase::caseId).distinct().count());
        assertEquals(
                3,
                cases.stream().filter(pilotCase -> "S3".equals(pilotCase.riskTier())).count());
        assertTrue(cases.stream().anyMatch(
                pilotCase -> "P30_MIXED_LOCAL_AND_FOREIGN".equals(pilotCase.caseId())));
    }
}
