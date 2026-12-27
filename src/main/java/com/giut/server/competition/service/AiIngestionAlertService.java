package com.giut.server.competition.service;

import com.giut.server.competition.dto.response.AdminCompetitionResponse;
import com.giut.server.competition.entity.CompetitionIngestionFailure.FailureType;
import com.giut.server.global.alert.DiscordAlertService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;

/** AI 서버의 등록 요청 하나를 처리한 결과를 Discord 메시지 하나로 알린다. 저장이 확정된 뒤에 호출해야 한다. */
@Service
class AiIngestionAlertService {
    // 요청 하나는 최대 20건이다. 제목을 60자로 자르면 전부 적어도 Discord의 2,000자 제한을 넘지 않는다.
    private static final int MAX_TITLE_LENGTH = 60;

    private final DiscordAlertService discordAlertService;
    private final boolean enabled;

    AiIngestionAlertService(DiscordAlertService discordAlertService,
                            @Value("${DISCORD_AI_INGESTION_ENABLED:true}") boolean enabled) {
        this.discordAlertService = discordAlertService;
        this.enabled = enabled;
    }

    record FailedItem(FailureType type, String title) {
    }

    /** total이 created와 failed를 더한 것보다 크면 나머지는 처리를 중단해 시도하지 못한 건으로 알린다. */
    void notifyResult(int total, List<AdminCompetitionResponse> created, List<FailedItem> failed) {
        if (!enabled) {
            return;
        }
        List<FailedItem> errors = failed.stream().filter(item -> item.type() != FailureType.DUPLICATE).toList();
        StringBuilder body = new StringBuilder("총 %d건 · 신규 %d · 중복 %d · 실패 %d"
                .formatted(total, created.size(), failed.size() - errors.size(), errors.size()));
        int unprocessed = total - created.size() - failed.size();
        if (unprocessed > 0) {
            body.append("\n⚠️ 서버 오류로 중단해 ").append(unprocessed).append("건을 처리하지 못했습니다.");
        }
        if (!created.isEmpty()) {
            body.append("\n\n**새 공모전 (검토 대기)**");
            for (int index = 0; index < created.size(); index++) {
                body.append("\n").append(index + 1).append(". ").append(shorten(created.get(index).title()));
            }
        }
        if (!errors.isEmpty()) {
            body.append("\n\n**실패**");
            errors.forEach(item -> body.append("\n- ").append(shorten(item.title()))
                    .append(" (").append(label(item.type())).append(")"));
        }
        discordAlertService.sendAlert("AI 공모전 등록 알림", "📥 **AI 공모전 등록 결과**", body.toString());
    }

    private static String shorten(String title) {
        if (title == null || title.isBlank()) {
            return "(제목 없음)";
        }
        String singleLine = title.strip().replaceAll("\\s+", " ");
        return singleLine.codePointCount(0, singleLine.length()) <= MAX_TITLE_LENGTH ? singleLine
                : singleLine.substring(0, singleLine.offsetByCodePoints(0, MAX_TITLE_LENGTH)) + "…";
    }

    private static String label(FailureType type) {
        return switch (type) {
            case INVALID_FORMAT -> "형식 오류";
            case INVALID_FIELD -> "입력값 오류";
            case REJECTED -> "등록 조건에 맞지 않음";
            case DUPLICATE -> "중복";
            case UNEXPECTED -> "서버 오류";
        };
    }
}
