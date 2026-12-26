package com.giut.server.upload.service;

import com.giut.server.upload.repository.UsedImageRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** DB에 주소가 저장된 사진의 S3 파일 이름을 모은다. 여기서 빠진 사진은 지워진다. */
@Component
@RequiredArgsConstructor
class UsedImageReader {

    /** {@link UploadService}가 만드는 파일 이름. */
    static final Pattern IMAGE_KEY = Pattern.compile("(?:profiles|portfolio)/[0-9a-f-]{36}\\.(?:jpg|png|webp)");

    private final UsedImageRepository repository;

    /** 읽는 도중에 사진 주소가 다른 테이블로 복사돼도 놓치지 않도록 트랜잭션 하나에서 모두 읽는다. */
    @Transactional(readOnly = true)
    public Set<String> readKeys() {
        Set<String> keys = new HashSet<>();
        addKeys(keys, repository.findProfileImageUrls());
        repository.findPortfolioUrls().forEach(urls -> {
            addKeys(keys, urls.getImageUrls());
            addKeys(keys, urls.getLinks());
        });
        addKeys(keys, repository.findPortfolioContentsWithImage());
        addKeys(keys, repository.findReportedProfileImageUrls());
        return keys;
    }

    /** 도메인이 바뀌었거나 주소 뒤에 다른 값이 붙어도 찾도록, 주소를 비교하지 않고 글에서 파일 이름을 찾는다. */
    private void addKeys(Set<String> keys, List<String> texts) {
        for (String text : texts) {
            Matcher matcher = IMAGE_KEY.matcher(text);
            while (matcher.find()) {
                keys.add(matcher.group());
            }
        }
    }
}
