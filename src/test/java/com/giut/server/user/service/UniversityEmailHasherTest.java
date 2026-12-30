package com.giut.server.user.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UniversityEmailHasherTest {

    private static final String KEY = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=";
    private static final String OTHER_KEY = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

    @Test
    void sameEmailGetsSameHashOnlyWithSameKey() {
        UniversityEmailHasher hasher = new UniversityEmailHasher(KEY);
        String hash = hasher.hash("kim@uos.ac.kr");

        assertThat(hash).matches("[0-9a-f]{64}")
                .isEqualTo(hasher.hash("Kim@uos.ac.kr"))
                .isNotEqualTo(hasher.hash("lee@uos.ac.kr"))
                .isNotEqualTo(new UniversityEmailHasher(OTHER_KEY).hash("kim@uos.ac.kr"));
        assertThat(hasher.hash("Kim.Lee@uos.ac.kr")).as("이미 저장한 값과 비교하므로 계산 방법이 바뀌면 안 된다")
                .isEqualTo("d463fccfd4400806057aa7dad21f60f17be375dfbade7d68418ac4721a80a271");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "not base64!", "c2hvcnQ="})
    void missingOrMalformedKeyStopsStartup(String key) {
        assertThatThrownBy(() -> new UniversityEmailHasher(key)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("UNIVERSITY_EMAIL_HASH_KEY");
    }
}
