package com.giut.server.competition.controller;

import com.giut.server.competition.service.CompetitionExtractionJobService;
import com.giut.server.competition.service.CompetitionSubmissionService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class CompetitionSubmissionControllerToggleTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CompetitionSubmissionController.class)
            .withBean(CompetitionSubmissionService.class, () -> mock(CompetitionSubmissionService.class))
            .withBean(CompetitionExtractionJobService.class, () -> mock(CompetitionExtractionJobService.class));

    @Test
    void missingPropertyDoesNotRegisterTheSubmissionApi() {
        runner.run(context -> assertThat(context).doesNotHaveBean(CompetitionSubmissionController.class));
    }

    @Test
    void enabledPropertyRegistersTheSubmissionApi() {
        runner.withPropertyValues("app.ai-extraction.jobs.submission-enabled=true")
                .run(context -> assertThat(context).hasSingleBean(CompetitionSubmissionController.class));
    }
}
