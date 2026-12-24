package com.giut.server.global.util;

import java.util.Locale;

/** 검색어가 들어간 값을 찾는 LIKE 패턴을 만든다. 쿼리에는 {@code LOWER(컬럼) LIKE :패턴 ESCAPE '!'}로 쓴다. */
public final class LikePattern {

    private LikePattern() {
    }

    /** 대소문자를 구분하지 않게 소문자로 바꾸고, 검색어의 {@code %}와 {@code _}는 일반 문자로 찾는다. */
    public static String contains(String keyword) {
        return "%" + keyword.toLowerCase(Locale.ROOT)
                .replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_") + "%";
    }
}
