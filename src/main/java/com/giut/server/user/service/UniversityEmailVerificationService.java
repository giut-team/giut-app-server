package com.giut.server.user.service;

import com.giut.server.user.dto.request.UniversityEmailSendRequest;
import com.giut.server.user.dto.request.UniversityEmailVerifyRequest;
import com.giut.server.user.dto.response.UniversityEmailSendResponse;
import com.giut.server.user.dto.response.UniversityEmailVerifyResponse;
import com.giut.server.user.entity.User;
import com.giut.server.user.exception.AccountLinkAvailableException;
import com.giut.server.global.exception.ResourceNotFoundException;
import com.giut.server.global.exception.ConflictException;
import com.giut.server.global.exception.ForbiddenException;
import com.giut.server.user.repository.UserRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class UniversityEmailVerificationService {

    private final UserRepository userRepository;
    private final MailService mailService;
    private final UniversityEmailVerificationCodeStore codeStore;
    private final AccountLinkPolicy accountLinkPolicy;
    private final UniversityEmailHasher emailHasher;

    public UniversityEmailSendResponse sendCode(Long memberId, UniversityEmailSendRequest request) {
        String universityEmail = request.getUniversityEmail();
        validateUniversityEmail(universityEmail);

        var expiresAt = codeStore.issue(memberId, universityEmail,
                code -> mailService.sendUniversityVerificationCode(universityEmail, code));
        return new UniversityEmailSendResponse(universityEmail, expiresAt);
    }

    public boolean isUniversityVerified(Long memberId) {
        return userRepository.existsByIdAndUniversityVerifiedAtIsNotNull(memberId);
    }

    @Transactional
    public UniversityEmailVerifyResponse verifyCode(Long memberId, UniversityEmailVerifyRequest request) {
        String universityEmail = request.getUniversityEmail();
        validateUniversityEmail(universityEmail);

        // Re-read the code only after acquiring the same user lock used by revocation.
        // A verification already in progress must finish before a later revocation.
        User user = userRepository.findByIdForUpdate(memberId)
                .orElseThrow(() -> new ResourceNotFoundException("회원을 찾을 수 없습니다."));
        codeStore.verify(memberId, universityEmail, request.getCode());
        String emailHash = emailHasher.hash(universityEmail);
        // 메일을 받은 본인에게만 이미 쓰인 이메일이라고 알리도록, 코드가 맞은 뒤에 검사한다.
        userRepository.findByUniversityEmailHash(emailHash)
                .ifPresent(existing -> rejectUsedUniversityEmail(user, existing));
        user.verifyUniversityEmail(emailHash);
        flushUniversityEmail();
        codeStore.clearFailures(memberId);

        return new UniversityEmailVerifyResponse(
                user.getId(),
                universityEmail,
                user.getUniversityVerifiedAt()
        );
    }

    @Transactional
    public void revokeUniversityVerification(Long adminUserId, Long userId) {
        if (!userRepository.existsByIdAndRoleAndStatus(adminUserId, User.Role.ADMIN, User.Status.ACTIVE)) {
            throw new ForbiddenException("관리자 권한이 필요합니다.");
        }
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("사용자 ID는 양수여야 합니다.");
        }

        User user = userRepository.findByIdForUpdate(userId)
                .orElseThrow(() -> new ResourceNotFoundException("인증을 해제할 사용자를 찾을 수 없습니다."));
        user.revokeUniversityVerification();

        codeStore.invalidateCodes(userId);
    }

    private void validateUniversityEmail(String universityEmail) {
        // 끝만 보면 "a@gmail.com,b@uos.ac.kr"처럼 받는 사람을 여럿 넣은 값도 통과한다.
        if (universityEmail == null || !universityEmail.matches(UniversityEmailSendRequest.UNIVERSITY_EMAIL_PATTERN)) {
            throw new IllegalArgumentException("서울시립대 이메일(@uos.ac.kr)만 사용할 수 있습니다.");
        }
    }

    private void rejectUsedUniversityEmail(User user, User existing) {
        if (!accountLinkPolicy.canLink(user, existing)) {
            throw new ConflictException("이미 인증에 사용된 학교 이메일입니다.");
        }
        codeStore.allowLink(user.getId(), existing.getId(), existing.getUniversityEmailHash());
        throw new AccountLinkAvailableException(existing.getOauthProvider());
    }

    private void flushUniversityEmail() {
        try {
            userRepository.flush();
        } catch (DataIntegrityViolationException e) {
            // 다른 계정이 같은 이메일을 동시에 인증하면 사전 검사를 통과해도 unique 제약에 걸린다.
            throw new ConflictException("이미 인증에 사용된 학교 이메일입니다.", e);
        }
    }

}
