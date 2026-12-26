package com.giut.server.competition.service;

import com.giut.server.competition.dto.response.AdminCompetitionResponse;
import com.giut.server.competition.entity.CompetitionIngestionFailure;
import com.giut.server.competition.repository.CompetitionIngestionFailureRepository;
import com.giut.server.global.alert.DiscordAlertService;
import com.giut.server.global.exception.ConflictException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class AiCompetitionBatchServiceTest {
    private static final jakarta.validation.ValidatorFactory VALIDATORS = Validation.buildDefaultValidatorFactory();
    private static final String ITEM = """
            {"title":"%s", "activityKind":"HACKATHON", "category":["IT_DEVELOP"], "targetParticipants":"ALL",
             "applicationStartAt":"2026-11-01", "applicationEndAt":"2026-12-01",
             "urls":[{"type":"OFFICIAL","url":"https://example.com/%s"}]}
            """;

    private final ObjectMapper objectMapper = JsonMapper.builder().build();
    private final Validator validator = VALIDATORS.getValidator();
    private CompetitionService competitionService;
    private CompetitionIngestionFailureRepository failureRepository;
    private DiscordAlertService discordAlertService;
    private AiCompetitionBatchService service;

    @AfterAll
    static void closeValidators() {
        VALIDATORS.close();
    }

    @BeforeEach
    void setUp() {
        competitionService = mock(CompetitionService.class);
        failureRepository = mock(CompetitionIngestionFailureRepository.class);
        discordAlertService = mock(DiscordAlertService.class);
        service = new AiCompetitionBatchService(competitionService, failureRepository, objectMapper, validator,
                new AiIngestionAlertService(discordAlertService, true));
    }

    @Test
    void unexpectedItemErrorIsRecordedAndLaterItemsContinue() {
        AdminCompetitionResponse saved = mock(AdminCompetitionResponse.class);
        when(competitionService.createByAi(any()))
                .thenThrow(new NullPointerException("boom"))
                .thenReturn(saved);

        assertThat(service.ingest(List.of(item("first"), item("second")))).containsExactly(saved);

        ArgumentCaptor<CompetitionIngestionFailure> captor = ArgumentCaptor.forClass(CompetitionIngestionFailure.class);
        verify(failureRepository).save(captor.capture());
        assertThat(captor.getValue().getFailureType()).isEqualTo(CompetitionIngestionFailure.FailureType.UNEXPECTED);
        assertThat(captor.getValue().getErrorMessage()).isEqualTo("NullPointerException: boom");
        assertThat(captor.getValue().getTitle()).isEqualTo("first");
    }

    @Test
    void infrastructureFailureStopsTheBatchWithoutTryingRemainingItems() {
        when(competitionService.createByAi(any())).thenThrow(new DataAccessResourceFailureException("db down"));

        assertThatThrownBy(() -> service.ingest(List.of(item("first"), item("second"))))
                .isInstanceOf(DataAccessResourceFailureException.class);
        verify(competitionService, times(1)).createByAi(any());
        verifyNoInteractions(failureRepository);
    }

    @Test
    void failureRecordSaveErrorDoesNotStopRemainingItems() {
        AdminCompetitionResponse saved = mock(AdminCompetitionResponse.class);
        when(competitionService.createByAi(any()))
                .thenThrow(new IllegalArgumentException("부적합"))
                .thenReturn(saved);
        when(failureRepository.save(any())).thenThrow(new IllegalStateException("record failed"));

        assertThat(service.ingest(List.of(item("first"), item("second")))).containsExactly(saved);
        verify(competitionService, times(2)).createByAi(any());
    }

    @Test
    void validationErrorsAreRecordedBeforeCallingTheSaveTransaction() {
        JsonNode missingTitle = objectMapper.readTree(ITEM.formatted("", "blank-title"));

        assertThat(service.ingest(List.of(missingTitle))).isEmpty();

        verifyNoInteractions(competitionService);
        ArgumentCaptor<CompetitionIngestionFailure> captor = ArgumentCaptor.forClass(CompetitionIngestionFailure.class);
        verify(failureRepository).save(captor.capture());
        assertThat(captor.getValue().getFailureType()).isEqualTo(CompetitionIngestionFailure.FailureType.INVALID_FIELD);
        assertThat(captor.getValue().getErrorMessage()).startsWith("title:");
        assertThat(captor.getValue().getPrimaryUrl()).isEqualTo("https://example.com/blank-title");
    }

    @Test
    void itemWithTooManyUrlsIsRecordedAsInvalidFieldWhileOtherItemsAreCreated() {
        // 단건 API는 URL이 11개면 400이지만, 배치는 그 공고만 실패로 기록하고 나머지를 계속 처리한다.
        AdminCompetitionResponse first = mock(AdminCompetitionResponse.class);
        AdminCompetitionResponse third = mock(AdminCompetitionResponse.class);
        when(competitionService.createByAi(any())).thenReturn(first, third);
        String elevenUrls = java.util.stream.IntStream.rangeClosed(1, 11)
                .mapToObj(i -> "{\"type\":\"OFFICIAL\",\"url\":\"https://example.com/too-many/" + i + "\"}")
                .collect(java.util.stream.Collectors.joining(","));
        JsonNode tooManyUrls = objectMapper.readTree(ITEM.formatted("too-many", "too-many")
                .replaceFirst("\"urls\":\\[.*]", "\"urls\":[" + elevenUrls + "]"));

        assertThat(service.ingest(List.of(item("first"), tooManyUrls, item("third")))).containsExactly(first, third);

        ArgumentCaptor<com.giut.server.competition.dto.request.AiCompetitionRequest> created =
                ArgumentCaptor.forClass(com.giut.server.competition.dto.request.AiCompetitionRequest.class);
        verify(competitionService, times(2)).createByAi(created.capture());
        assertThat(created.getAllValues()).extracting(request -> request.title()).containsExactly("first", "third");
        ArgumentCaptor<CompetitionIngestionFailure> failure = ArgumentCaptor.forClass(CompetitionIngestionFailure.class);
        verify(failureRepository).save(failure.capture());
        assertThat(failure.getValue().getFailureType()).isEqualTo(CompetitionIngestionFailure.FailureType.INVALID_FIELD);
        assertThat(failure.getValue().getItemIndex()).isEqualTo(1);
        assertThat(failure.getValue().getErrorMessage()).isEqualTo("urls: 공모전 URL은 최대 10개까지 등록할 수 있습니다.");
        assertThat(failure.getValue().getTitle()).isEqualTo("too-many");
    }

    @Test
    void batchResultIsSentAsOneAlertWithCountsAndTitles() {
        AdminCompetitionResponse saved = mock(AdminCompetitionResponse.class);
        when(saved.title()).thenReturn("저장된 공모전");
        when(competitionService.createByAi(any()))
                .thenReturn(saved)
                .thenThrow(new ConflictException("이미 등록된 URL"))
                .thenThrow(new IllegalArgumentException("부적합"))
                .thenThrow(new DataAccessResourceFailureException("db down"));

        // 네 번째에서 DB가 끊겨 네 번째와 다섯 번째는 처리하지 못한다.
        assertThatThrownBy(() -> service.ingest(List.of(
                item("saved"), item("duplicate"), item("rejected"), item("fourth"), item("fifth"))))
                .isInstanceOf(DataAccessResourceFailureException.class);

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(discordAlertService).sendAlert(any(), any(), body.capture());
        assertThat(body.getValue()).isEqualTo("""
                총 5건 · 신규 1 · 중복 1 · 실패 1
                ⚠️ 서버 오류로 중단해 2건을 처리하지 못했습니다.

                **새 공모전 (검토 대기)**
                1. 저장된 공모전

                **실패**
                - rejected (등록 조건에 맞지 않음)""");
    }

    @Test
    void singleDuplicateIsAlertedAndStillThrowsConflict() {
        when(competitionService.createByAi(any())).thenThrow(new ConflictException("이미 등록된 URL"));

        assertThatThrownBy(() -> service.ingestOne(
                objectMapper.treeToValue(item("duplicate"), com.giut.server.competition.dto.request.AiCompetitionRequest.class)))
                .isInstanceOf(ConflictException.class);

        verify(discordAlertService).sendAlert(any(), any(), eq("총 1건 · 신규 0 · 중복 1 · 실패 0"));
    }

    @Test
    void singleCreatedCompetitionIsAlerted() {
        AdminCompetitionResponse saved = mock(AdminCompetitionResponse.class);
        when(saved.title()).thenReturn("저장된 공모전");
        when(competitionService.createByAi(any())).thenReturn(saved);

        assertThat(service.ingestOne(objectMapper.treeToValue(item("single"),
                com.giut.server.competition.dto.request.AiCompetitionRequest.class))).isSameAs(saved);

        verify(discordAlertService).sendAlert(any(), any(), eq("""
                총 1건 · 신규 1 · 중복 0 · 실패 0

                **새 공모전 (검토 대기)**
                1. 저장된 공모전"""));
    }

    @Test
    void disabledAlertIsNotSent() {
        new AiIngestionAlertService(discordAlertService, false).notifyResult(1, List.of(), List.of());

        verifyNoInteractions(discordAlertService);
    }

    private JsonNode item(String name) {
        return objectMapper.readTree(ITEM.formatted(name, name));
    }
}
