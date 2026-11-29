package com.giut.server.profile.controller;

import com.giut.server.global.dto.ResultDto;
import com.giut.server.profile.dto.response.DepartmentListResponse;
import com.giut.server.profile.entity.UserProfile;
import com.giut.server.profile.service.DepartmentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Department")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/departments")
public class DepartmentController {

    private final DepartmentService departmentService;

    @GetMapping
    @Operation(
            summary = "서울시립대학교 단과대별 학과 목록 조회",
            description = "프로필 등록 화면에서 선택할 학부 과정의 학과를 단과대별로 묶어 조회합니다. "
                    + "college를 넣으면 그 단과대만, 비우면 전체 단과대를 같은 형태로 돌려줍니다."
    )
    @SecurityRequirement(name = "JWT")
    @ApiResponses({
            // 성공 응답
            @ApiResponse(
                    responseCode = "200",
                    description = "학과 목록 조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = DepartmentListResponse.class),
                            examples = @ExampleObject(
                                    value = "{\"colleges\":[{\"code\":\"URBAN_SCIENCE\",\"name\":\"도시과학대학\",\"departments\":["
                                            + "{\"code\":\"URBAN_ADMINISTRATION\",\"name\":\"도시행정학과\"},"
                                            + "{\"code\":\"ARCHITECTURAL_ENGINEERING\",\"name\":\"건축학부(건축공학전공)\"},"
                                            + "{\"code\":\"ARCHITECTURE\",\"name\":\"건축학부(건축학전공)\"}]},"
                                            + "{\"code\":\"ARTIFICIAL_INTELLIGENCE\",\"name\":\"인공지능융합대학\",\"departments\":["
                                            + "{\"code\":\"COMPUTER_SCIENCE\",\"name\":\"컴퓨터과학부\"},"
                                            + "{\"code\":\"ARTIFICIAL_INTELLIGENCE\",\"name\":\"인공지능학과\"},"
                                            + "{\"code\":\"ADVANCED_CONVERGENCE\",\"name\":\"첨단융합학부\"}]}]}"
                            )
                    )
            ),
            // 실패 응답
            @ApiResponse(
                    responseCode = "400",
                    description = "지원하지 않는 단과대 코드",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ResultDto.class),
                            examples = @ExampleObject(value = "{\"success\":false,\"message\":\"요청 값의 형식이 올바르지 않습니다: college\",\"code\":400}")
                    )
            ),
            @ApiResponse(
                    responseCode = "401",
                    description = "인증 실패 또는 토큰 누락",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ResultDto.class),
                            examples = @ExampleObject(value = "{\"success\":false,\"message\":\"인증이 필요합니다.\",\"code\":401}")
                    )
            ),
            @ApiResponse(
                    responseCode = "500",
                    description = "서버 내부 오류",
                    content = @Content(
                            mediaType = "application/json",
                            schema = @Schema(implementation = ResultDto.class),
                            examples = @ExampleObject(value = "{\"success\":false,\"message\":\"Internal server error\",\"code\":500}")
                    )
            )
    })
    public ResponseEntity<DepartmentListResponse> getDepartments(
            @Parameter(description = "단과대 코드. 비우면 전체 단과대를 조회합니다.", example = "ENGINEERING")
            @RequestParam(required = false) UserProfile.CollegeType college
    ) {
        return ResponseEntity.ok(departmentService.getDepartments(college));
    }
}
