package com.giut.server.profile.service;

import com.giut.server.profile.dto.response.CollegeResponse;
import com.giut.server.profile.dto.response.DepartmentListResponse;
import com.giut.server.profile.entity.UserProfile.CollegeType;
import com.giut.server.profile.entity.UserProfile.DepartmentType;
import org.springframework.stereotype.Service;

import java.util.Arrays;
import java.util.EnumMap;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toList;

@Service
public class DepartmentService {

    /**
     * college가 null이면 전체 단과대를, 아니면 그 단과대 하나만 같은 형태로 돌려준다.
     * 단과대는 CollegeType, 학과는 DepartmentType 선언 순서를 따른다.
     */
    public DepartmentListResponse getDepartments(CollegeType college) {
        var departmentsByCollege = Arrays.stream(DepartmentType.values())
                .filter(department -> college == null || department.getCollege() == college)
                .collect(groupingBy(DepartmentType::getCollege, () -> new EnumMap<>(CollegeType.class), toList()));

        return new DepartmentListResponse(
                departmentsByCollege.entrySet().stream()
                        .map(entry -> CollegeResponse.of(entry.getKey(), entry.getValue()))
                        .toList()
        );
    }
}
