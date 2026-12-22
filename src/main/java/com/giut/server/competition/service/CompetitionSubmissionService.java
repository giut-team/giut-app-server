package com.giut.server.competition.service;

import com.giut.server.competition.dto.request.AiActivityType;
import com.giut.server.competition.dto.request.AiCompetitionCategoryDeserializer;
import com.giut.server.competition.dto.request.CompetitionSubmissionForm;
import com.giut.server.competition.dto.request.CompetitionSubmissionRequest;
import com.giut.server.competition.dto.request.CompetitionUrlRequest;
import com.giut.server.competition.dto.request.CreateCompetitionRequest;
import com.giut.server.competition.dto.response.CompetitionExtractionResult;
import com.giut.server.competition.dto.response.CompetitionSubmissionFieldIssue;
import com.giut.server.competition.dto.response.CompetitionSubmissionResponse;
import com.giut.server.competition.entity.Competition;
import com.giut.server.competition.entity.CompetitionUrl;
import com.giut.server.competition.repository.CompetitionRepository;
import com.giut.server.competition.repository.CompetitionUrlRepository;
import com.giut.server.competition.repository.CompetitionUrlRepository.LinkedCompetition;
import com.giut.server.competition.util.CompetitionUrlNormalizer;
import com.giut.server.global.exception.ConflictException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
@RequiredArgsConstructor
public class CompetitionSubmissionService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final CompetitionRepository competitionRepository;
    private final CompetitionUrlRepository urlRepository;
    private final CompetitionUrlNormalizer urlNormalizer;
    private final CompetitionService competitionService;
    private final Validator validator;

    /**
     * AI 원본 응답을 회원 확인용 추출 결과(초안과 보완이 필요한 필드)로 바꾼다. 비동기 추출 작업의 결과 조회가 이 변환·필드 보완 규칙을 쓴다.
     * 공식 URL 중복 같은 DB 기준 검증은 호출 시점의 데이터로 다시 계산된다.
     * 추출된 공식(OFFICIAL) 링크가 이미 등록된 공모전의 것이면 초안 대신 그 공모전을 가리키는 EXISTS를 돌려준다.
     */
    public CompetitionExtractionResult toExtractionResult(String sourceUrl, String sourceHash,
                                                                   AiCompetitionExtractClient.Extraction extraction) {
        return toExtractionResult(sourceUrl, sourceHash, extraction, null);
    }

    public CompetitionExtractionResult toExtractionResult(String sourceUrl, String sourceHash,
                                                          AiCompetitionExtractClient.Extraction extraction,
                                                          Long submittedCompetitionId) {
        CompetitionSubmissionForm form = prepareForm(toForm(extraction), sourceUrl, sourceHash);
        if (submittedCompetitionId != null) {
            return new CompetitionExtractionResult(CompetitionExtractionResult.Status.SUBMITTED, null,
                    submittedCompetitionId, sourceUrl, form, List.of(), validImages(extraction.images()));
        }
        Optional<ExistingCompetition> existing = findExisting(sourceHash);
        if (existing.isPresent()) {
            return CompetitionExtractionResult.existing(existing.get().url(), existing.get().competitionId());
        }
        boolean invalidActivity = AiActivityType.INVALID_ACTIVITY.name().equals(extraction.activityKind());
        if (!invalidActivity) {
            Optional<ExistingCompetition> owner = findOfficialOwner(form);
            if (owner.isPresent()) {
                return CompetitionExtractionResult.existing(owner.get().url(), owner.get().competitionId());
            }
        }
        List<CompetitionSubmissionFieldIssue> issues = validate(form);
        CompetitionExtractionResult.Status status;
        if (invalidActivity) {
            status = CompetitionExtractionResult.Status.INVALID_ACTIVITY;
        } else {
            status = issues.isEmpty()
                    ? CompetitionExtractionResult.Status.READY : CompetitionExtractionResult.Status.NEEDS_REVIEW;
        }
        return new CompetitionExtractionResult(status, null, null, sourceUrl, form, issues, validImages(extraction.images()));
    }

    public CompetitionSubmissionResponse submit(Long userId, CompetitionSubmissionRequest request) {
        String sourceUrl = request.sourceUrl().trim();
        CompetitionUrlNormalizer.NormalizedUrl source = urlNormalizer.normalize(sourceUrl);
        Optional<ExistingCompetition> existing = findExisting(source.hash());
        if (existing.isPresent()) {
            return CompetitionSubmissionResponse.existing(existing.get().url(), existing.get().competitionId());
        }
        if (request.draft() == null) {
            return CompetitionSubmissionResponse.invalid(List.of(issue("draft", "REQUIRED", "공모전 등록 정보를 입력해 주세요.")));
        }

        CompetitionSubmissionForm form = prepareForm(request.draft(), sourceUrl, source.hash());
        Optional<ExistingCompetition> officialOwner = findOfficialOwner(form);
        if (officialOwner.isPresent()) {
            return CompetitionSubmissionResponse.existing(officialOwner.get().url(), officialOwner.get().competitionId());
        }
        List<CompetitionSubmissionFieldIssue> issues = validate(form);
        if (!issues.isEmpty()) {
            return CompetitionSubmissionResponse.invalid(issues);
        }

        try {
            Long id = competitionService.createByMember(userId, sourceUrl, source, form.toRegistrationRequest(),
                    form.isForEnrolledOnly(), form.isTeam());
            return CompetitionSubmissionResponse.submitted(id);
        } catch (DataIntegrityViolationException | ConflictException exception) {
            // The transactional write has rolled back. Read again to resolve a concurrent submission of this source
            // or a concurrent registration of the same official link.
            return findExisting(source.hash()).or(() -> findOfficialOwner(form))
                    .map(found -> CompetitionSubmissionResponse.existing(found.url(), found.competitionId()))
                    .orElseThrow(() -> exception);
        }
    }

    /** 작업 완료 트랜잭션에 참여한다. 제출 실패는 작업 완료와 함께 롤백하며, 재시도는 트랜잭션 밖에서 한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public CompetitionExtractionResult submitExtracted(Long userId, String sourceUrl, String sourceHash,
                                                       AiCompetitionExtractClient.Extraction extraction) {
        CompetitionExtractionResult result = toExtractionResult(sourceUrl, sourceHash, extraction);
        if (result.status() != CompetitionExtractionResult.Status.READY) {
            return result;
        }
        CompetitionSubmissionForm form = result.draft();
        Long id = competitionService.createByMember(userId, sourceUrl, urlNormalizer.normalize(sourceUrl),
                form.toRegistrationRequest(), form.isForEnrolledOnly(), form.isTeam());
        return result.submitted(id);
    }

    /**
     * 이미 있는 공모전의 링크와 ID.
     *
     * @param competitionId 공개 중(PUBLISHED)인 공모전일 때만 채운다. 상세 조회가 공개 건만 보여 주므로,
     *                      검토 대기·반려·보관 중인 공모전의 ID는 노출하지 않고 존재만 알린다.
     */
    public record ExistingCompetition(String url, Long competitionId) {
    }

    /** 정규화 hash로 이미 등록됐거나 제출된 공고 URL을 찾는다. 링크 종류는 가리지 않는다. */
    public Optional<ExistingCompetition> findExisting(String hash) {
        return urlRepository.findLinkedByNormalizedUrlHash(hash, Limit.of(1)).stream().findFirst()
                .map(CompetitionSubmissionService::toExisting)
                .or(() -> competitionRepository.findBySubmissionSourceUrlHash(hash).map(competition ->
                        new ExistingCompetition(competition.getSubmissionSourceUrl(),
                                visibleId(competition.getId(), competition.getPublicationStatus()))));
    }

    /**
     * 양식의 공식(OFFICIAL) 링크가 이미 다른 공모전에 등록돼 있으면 그 공모전을 찾는다. 공식 링크는 공모전 하나에만 등록할 수 있다.
     * 여럿이 걸리면 공개 중인 공모전을 우선한다.
     */
    private Optional<ExistingCompetition> findOfficialOwner(CompetitionSubmissionForm form) {
        Set<String> officialHashes = new LinkedHashSet<>();
        for (CompetitionUrlRequest link : form.urls()) {
            if (link != null && link.type() == CompetitionUrl.Type.OFFICIAL) {
                String hash = validHash(link.url());
                if (hash != null) officialHashes.add(hash);
            }
        }
        if (officialHashes.isEmpty()) {
            return Optional.empty();
        }
        List<LinkedCompetition> owners = urlRepository.findLinkedByOfficialUrlHashIn(officialHashes);
        return owners.stream().filter(owner -> owner.getPublicationStatus() == Competition.PublicationStatus.PUBLISHED)
                .findFirst().or(() -> owners.stream().findFirst()).map(CompetitionSubmissionService::toExisting);
    }

    private static ExistingCompetition toExisting(LinkedCompetition link) {
        return new ExistingCompetition(link.getUrl(), visibleId(link.getCompetitionId(), link.getPublicationStatus()));
    }

    private static Long visibleId(Long competitionId, Competition.PublicationStatus status) {
        return status == Competition.PublicationStatus.PUBLISHED ? competitionId : null;
    }

    private CompetitionSubmissionForm toForm(AiCompetitionExtractClient.Extraction extraction) {
        List<CompetitionUrlRequest> links = extraction.urls() == null ? List.of() : extraction.urls().stream()
                .filter(Objects::nonNull)
                .map(item -> {
                    CompetitionUrl.Type type = parseCode(CompetitionUrl.Type.class, item.type());
                    return type == null || validHash(item.url()) == null ? null
                            : new CompetitionUrlRequest(type, item.url().trim(), false);
                })
                .filter(Objects::nonNull)
                .toList();

        String firstCategory = extraction.category() == null || extraction.category().isEmpty()
                ? null : extraction.category().getFirst();
        Competition.Category category = null;
        if (firstCategory != null) {
            try {
                category = AiCompetitionCategoryDeserializer.resolveCategory(firstCategory);
            } catch (IllegalArgumentException exception) {
                // An unknown category becomes a required manual selection.
            }
        }

        AiActivityType kind = parseCode(AiActivityType.class, extraction.activityKind());
        Competition.ActivityType activityType = kind == null || kind == AiActivityType.INVALID_ACTIVITY
                ? null : kind.toActivityType();
        return new CompetitionSubmissionForm(extraction.title(), category, extraction.hostOrganization(),
                extraction.targetParticipants(), extraction.summary(),
                extraction.applicationStartAt() == null ? null : extraction.applicationStartAt().atStartOfDay(SEOUL).toInstant(),
                extraction.applicationEndAt() == null ? null
                        : extraction.applicationEndAt().atTime(LocalTime.of(23, 59, 59)).atZone(SEOUL).toInstant(),
                links, activityType, extraction.prizeInfo(), extraction.totalPrizeAmount(),
                extraction.isForEnrolledOnly(), extraction.isTeam());
    }

    private CompetitionSubmissionForm prepareForm(CompetitionSubmissionForm form, String sourceUrl, String sourceHash) {
        List<CompetitionUrlRequest> links = form.urls() == null ? new ArrayList<>() : new ArrayList<>(form.urls());
        int sourceIndex = -1;
        boolean hasPrimary = false;
        for (int i = 0; i < links.size(); i++) {
            CompetitionUrlRequest link = links.get(i);
            if (link == null) continue;
            if (sourceHash.equals(validHash(link.url()))) sourceIndex = i;
            if (Boolean.TRUE.equals(link.primary())) hasPrimary = true;
        }
        if (sourceIndex < 0) {
            links.add(new CompetitionUrlRequest(CompetitionUrl.Type.SOURCE_ORIGINAL, sourceUrl, !hasPrimary));
        } else if (!hasPrimary) {
            CompetitionUrlRequest link = links.get(sourceIndex);
            links.set(sourceIndex, new CompetitionUrlRequest(link.type(), link.url(), true));
        }
        return form.withUrls(links);
    }

    private List<CompetitionSubmissionFieldIssue> validate(CompetitionSubmissionForm form) {
        Map<String, CompetitionSubmissionFieldIssue> issues = new LinkedHashMap<>();
        // URL 개수는 여기서만 검사한다. form.urls()는 prepareForm이 원본 링크를 더한 뒤라 저장될 총합과 같다.
        // 사용자는 10개를 입력하고도 거부될 수 있으므로, DTO의 @Size 메시지 대신 원본 포함 기준임을 알린다.
        if (form.urls().size() > CreateCompetitionRequest.MAX_URLS) {
            issues.put("urls", issue("urls", "INVALID_VALUE",
                    "공모전 URL은 원본 링크를 포함해 최대 " + CreateCompetitionRequest.MAX_URLS + "개까지 등록할 수 있습니다."));
        }
        // 관리자·AI 등록과 달리 회원 제출은 마감일이 필수다(DTO에는 제약이 없다).
        if (form.applicationEndAt() == null) {
            issues.put("applicationEndAt", issue("applicationEndAt", "MISSING_DEADLINE", "모집 마감 일시는 필수입니다."));
        }
        validator.validate(form.toRegistrationRequest()).stream()
                .filter(violation -> !isUrlCountViolation(violation))
                .sorted(Comparator.comparing(violation -> violation.getPropertyPath().toString()))
                .forEach(violation -> addConstraintIssue(issues, violation));
        if (form.activityType() == null || form.activityType() == Competition.ActivityType.NOT_ACTIVITY) {
            issues.put("activityType", issue("activityType", "INVALID_ACTIVITY_TYPE", "등록할 활동 유형을 선택해 주세요."));
        }
        if (form.applicationStartAt() != null && form.applicationEndAt() != null
                && !form.applicationEndAt().isAfter(form.applicationStartAt())) {
            issues.put("applicationEndAt", issue("applicationEndAt", "INVALID_PERIOD", "모집 마감은 시작보다 늦어야 합니다."));
        }

        Set<String> hashes = new HashSet<>();
        List<String> officialHashes = new ArrayList<>();
        long primaryCount = 0;
        for (CompetitionUrlRequest link : form.urls()) {
            String hash = link == null ? null : validHash(link.url());
            if (hash == null || link.type() == null) {
                issues.putIfAbsent("urls", issue("urls", "INVALID_URL", "공고 URL과 URL 종류를 확인해 주세요."));
                continue;
            }
            if (!hashes.add(hash)) {
                issues.putIfAbsent("urls", issue("urls", "DUPLICATE_URL", "같은 공고 URL을 한 번만 입력해 주세요."));
            }
            if (Boolean.TRUE.equals(link.primary())) primaryCount++;
            if (link.type() == CompetitionUrl.Type.OFFICIAL) officialHashes.add(hash);
        }
        if (primaryCount != 1) {
            issues.putIfAbsent("urls", issue("urls", "PRIMARY_URL_REQUIRED", "대표 URL을 정확히 하나 선택해 주세요."));
        }
        if (!issues.containsKey("urls") && !officialHashes.isEmpty()
                && !urlRepository.findAllByOfficialUrlHashIn(officialHashes).isEmpty()) {
            issues.put("urls", issue("urls", "OFFICIAL_URL_EXISTS", "이미 다른 공모전에 등록된 공식 URL입니다."));
        }
        return List.copyOf(issues.values());
    }

    private static boolean isUrlCountViolation(ConstraintViolation<?> violation) {
        return "urls".equals(violation.getPropertyPath().toString())
                && violation.getConstraintDescriptor().getAnnotation() instanceof Size;
    }

    private void addConstraintIssue(Map<String, CompetitionSubmissionFieldIssue> issues, ConstraintViolation<?> violation) {
        String path = violation.getPropertyPath().toString();
        String field = path.startsWith("urls") ? "urls" : path;
        boolean missing = violation.getInvalidValue() == null
                || violation.getInvalidValue() instanceof String text && text.isBlank();
        String reason = missing ? "REQUIRED" : "INVALID_VALUE";
        issues.putIfAbsent(field, issue(field, reason, violation.getMessage()));
    }

    private CompetitionSubmissionFieldIssue issue(String field, String reason, String message) {
        String label = switch (field) {
            case "draft" -> "공모전 정보";
            case "title" -> "공모전 제목";
            case "category" -> "카테고리";
            case "hostOrganization" -> "주최 기관";
            case "targetParticipants" -> "참가 대상";
            case "summary" -> "공모전 소개";
            case "applicationEndAt" -> "모집 마감 일시";
            case "activityType" -> "활동 유형";
            case "prizeInfo" -> "상금 정보";
            case "urls" -> "공고 링크";
            default -> field;
        };
        String type = switch (field) {
            case "draft" -> "object";
            case "category", "activityType" -> "select";
            case "applicationEndAt" -> "datetime";
            case "urls" -> "url-list";
            default -> "text";
        };
        List<String> options = switch (field) {
            case "category" -> Arrays.stream(Competition.Category.values()).map(Enum::name).toList();
            case "activityType" -> Arrays.stream(Competition.ActivityType.values())
                    .filter(activity -> activity != Competition.ActivityType.NOT_ACTIVITY).map(Enum::name).toList();
            default -> List.of();
        };
        return new CompetitionSubmissionFieldIssue(field, label, type, options, reason, message);
    }

    private List<String> validImages(List<String> images) {
        return images == null ? List.of() : images.stream().filter(url -> validHash(url) != null).limit(10).toList();
    }

    private String validHash(String url) {
        if (url == null || url.length() > 2000) return null;
        try {
            return urlNormalizer.normalize(url).hash();
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static <T extends Enum<T>> T parseCode(Class<T> type, String value) {
        if (value == null) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }
}
