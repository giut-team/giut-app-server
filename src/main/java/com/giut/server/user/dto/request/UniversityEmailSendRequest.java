package com.giut.server.user.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
public class UniversityEmailSendRequest {

    /** 학교 메일은 +별칭을 지원하지 않아 +가 든 주소는 받지 않는다. */
    public static final String UNIVERSITY_EMAIL_PATTERN = "^[A-Za-z0-9._%-]+@uos\\.ac\\.kr$";

    @Email(message = "올바른 학교 이메일 형식이 아닙니다.")
    @NotBlank(message = "학교 이메일은 필수 항목입니다.")
    @Pattern(
            regexp = UNIVERSITY_EMAIL_PATTERN,
            message = "서울시립대 이메일(@uos.ac.kr)만 사용할 수 있습니다."
    )
    private String universityEmail;
}
