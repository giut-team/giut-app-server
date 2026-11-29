package com.giut.server.profile.dto.response;

import com.giut.server.profile.entity.UserProfile;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;

@Schema(description = "단과대와 소속 학과 목록")
public record CollegeResponse(
        @Schema(description = "단과대 코드", example = "ARTIFICIAL_INTELLIGENCE")
        UserProfile.CollegeType code,

        @Schema(description = "단과대명", example = "인공지능융합대학")
        String name,

        @Schema(description = "소속 학과 목록")
        List<DepartmentResponse> departments
) {
    public static CollegeResponse of(UserProfile.CollegeType college, List<UserProfile.DepartmentType> departments) {
        return new CollegeResponse(
                college,
                college.getDisplayName(),
                departments.stream().map(DepartmentResponse::from).toList()
        );
    }
}
