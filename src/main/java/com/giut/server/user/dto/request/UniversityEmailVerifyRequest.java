package com.giut.server.user.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class UniversityEmailVerifyRequest {

    @Email(message = "올바른 학교 이메일 형식이 아닙니다.")
    @NotBlank(message = "학교 이메일은 필수 항목입니다.")
    @Pattern(
            regexp = UniversityEmailSendRequest.UNIVERSITY_EMAIL_PATTERN,
            message = "서울시립대 이메일(@uos.ac.kr)만 사용할 수 있습니다."
    )
    private String universityEmail;

    @NotBlank(message = "인증코드는 필수 항목입니다.")
    @Pattern(regexp = "[0-9]{6}", message = "인증코드는 숫자 6자리여야 합니다.")
    private String code;
}
