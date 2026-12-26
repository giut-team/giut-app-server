package com.giut.server.competition.service;

import com.giut.server.competition.dto.response.CompetitionRecruitmentStatus;
import com.giut.server.competition.dto.response.PublicCompetitionResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionScrapRepository;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CompetitionTop5CacheTest {
    private final CompetitionService loader = mock(CompetitionService.class);
    private final CompetitionRepository repository = mock(CompetitionRepository.class);
    private final CompetitionTop5Cache cache = new CompetitionTop5Cache(
            loader, repository, mock(CompetitionScrapRepository.class));

    @Test
    void replacesUnavailableTopFiveFromCachedCandidatesWithoutRecalculating() {
        var candidates = LongStream.rangeClosed(1, 10).mapToObj(CompetitionTop5CacheTest::item).toList();
        when(loader.getTop10Candidates()).thenReturn(candidates);
        when(repository.findPublishedIds(any(), eq(Competition.PublicationStatus.PUBLISHED), any()))
                .thenReturn(List.of(10L, 9L, 8L, 7L, 6L, 5L, 4L, 3L, 2L, 1L),
                        List.of(10L, 9L, 8L, 7L, 6L, 5L, 4L, 3L),
                        List.of(10L, 9L, 8L, 7L));

        assertThat(cache.getPublishedTop5(1L)).extracting(PublicCompetitionResponse::id)
                .containsExactly(1L, 2L, 3L, 4L, 5L);
        assertThat(cache.getPublishedTop5(1L)).extracting(PublicCompetitionResponse::id)
                .containsExactly(3L, 4L, 5L, 6L, 7L);
        assertThat(cache.getPublishedTop5(1L)).extracting(PublicCompetitionResponse::id)
                .containsExactly(7L, 8L, 9L, 10L);
        verify(loader, times(1)).getTop10Candidates();
    }

    @Test
    void cacheIsReusedAndUnpublishedEntriesAreFilteredImmediately() {
        var first = item(1L);
        var second = item(2L);
        when(loader.getTop10Candidates()).thenReturn(List.of(first, second));
        when(repository.findPublishedIds(eq(List.of(1L, 2L)), eq(Competition.PublicationStatus.PUBLISHED), any()))
                .thenReturn(List.of(1L, 2L), List.of(2L));
        cache.warmUp();
        assertThat(cache.getPublishedTop5(1L)).containsExactly(first, second);
        assertThat(cache.getPublishedTop5(1L)).containsExactly(second);
        verify(loader, times(1)).getTop10Candidates();
    }

    @Test
    void failedRefreshKeepsPreviousSnapshotAndNextRefreshCanUpdateIt() {
        var first = item(1L);
        var second = item(2L);
        when(loader.getTop10Candidates()).thenReturn(List.of(first))
                .thenThrow(new IllegalStateException("db failure")).thenReturn(List.of(second));
        when(repository.findPublishedIds(any(), eq(Competition.PublicationStatus.PUBLISHED), any()))
                .thenAnswer(call -> call.getArgument(0));
        cache.refresh();
        cache.refresh();
        assertThat(cache.getPublishedTop5(1L)).containsExactly(first);
        cache.refresh();
        assertThat(cache.getPublishedTop5(1L)).containsExactly(second);
    }

    @Test
    void initialFailureIsRetriedAndVisibilityFailureDoesNotReturnStaleData() {
        var first = item(1L);
        when(loader.getTop10Candidates()).thenThrow(new IllegalStateException("startup"))
                .thenReturn(List.of(first));
        when(repository.findPublishedIds(any(), eq(Competition.PublicationStatus.PUBLISHED), any()))
                .thenThrow(new IllegalStateException("status unavailable"));
        cache.warmUp();
        assertThatThrownBy(() -> cache.getPublishedTop5(1L)).hasMessage("status unavailable");
        verify(loader, times(2)).getTop10Candidates();
    }

    @Test
    void emptyResultIsAValidSnapshot() {
        when(loader.getTop10Candidates()).thenReturn(List.of());
        cache.warmUp();
        assertThat(cache.getPublishedTop5(1L)).isEmpty();
        verifyNoInteractions(repository);
        verify(loader, times(1)).getTop10Candidates();
    }

    @Test
    void simultaneousFirstRequestsUseOneLoad() throws Exception {
        var first = item(1L);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(loader.getTop10Candidates()).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("timeout");
            return List.of(first);
        });
        when(repository.findPublishedIds(any(), eq(Competition.PublicationStatus.PUBLISHED), any()))
                .thenReturn(List.of(1L));
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> cache.getPublishedTop5(1L));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            var two = pool.submit(() -> cache.getPublishedTop5(1L));
            release.countDown();
            assertThat(one.get(5, TimeUnit.SECONDS)).containsExactly(first);
            assertThat(two.get(5, TimeUnit.SECONDS)).containsExactly(first);
        }
        verify(loader, times(1)).getTop10Candidates();
    }

    /** scrapped를 채울 때 생성자 인자를 하나씩 옮기므로, 같은 타입의 필드가 서로 바뀌지 않았는지 모두 비교한다. */
    @Test
    void fillingScrappedKeepsEveryOtherCachedField() {
        var cached = new PublicCompetitionResponse(1L, "제목", Competition.ActivityType.COMPETITION, "활동 유형",
                Competition.ParticipationType.BOTH, "참가 형태", Competition.Category.WEB_MOBILE_IT, "분야",
                "주최", "소개", "상금", 100L,
                Instant.parse("2026-10-01T00:00:00Z"), Instant.parse("2026-11-01T00:00:00Z"),
                CompetitionRecruitmentStatus.OPEN, "모집 상태", 10, 20, false, 30, "https://example.com", true);
        var scraps = mock(CompetitionScrapRepository.class);
        when(loader.getTop10Candidates()).thenReturn(List.of(cached));
        when(repository.findPublishedIds(any(), eq(Competition.PublicationStatus.PUBLISHED), any()))
                .thenReturn(List.of(1L));
        var summary = mock(com.giut.server.competition.repository.CompetitionScrapTop5Projection.class);
        when(summary.getCompetitionId()).thenReturn(1L);
        when(summary.getScrapCount()).thenReturn(21L);
        when(summary.getMyScrapCount()).thenReturn(1L);
        when(scraps.findTop5ScrapSummary(eq(7L), any())).thenReturn(List.of(summary));

        var result = new CompetitionTop5Cache(loader, repository, scraps).getPublishedTop5(7L).getFirst();

        assertThat(result.scrapped()).isTrue();
        assertThat(result.scrapCount()).isEqualTo(21);
        assertThat(result).usingRecursiveComparison().ignoringFields("scrapped", "scrapCount").isEqualTo(cached);
    }

    private static PublicCompetitionResponse item(long id) {
        var item = Mockito.mock(PublicCompetitionResponse.class);
        when(item.id()).thenReturn(id);
        when(item.withScrapSummary(anyLong(), anyBoolean())).thenReturn(item);
        return item;
    }
}
