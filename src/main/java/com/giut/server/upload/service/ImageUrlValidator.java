package com.giut.server.upload.service;

import com.giut.server.global.exception.ServiceUnavailableException;
import com.giut.server.upload.config.UploadProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/** 새로 저장하는 사진이 기웃에 업로드한 사진인지 확인한다. 이미 저장된 주소는 외부 주소여도 그대로 둘 수 있다. */
@Component
@RequiredArgsConstructor
public class ImageUrlValidator {

    private final UploadProperties properties;

    public void validate(List<String> imageUrls, List<String> savedImageUrls) {
        if (imageUrls == null) {
            return;
        }
        imageUrls.stream()
                .filter(imageUrl -> !savedImageUrls.contains(imageUrl))
                .forEach(this::requireUploaded);
    }

    /** 사진이 없으면 {@code null}이나 빈 문자열이다. */
    public void validate(String imageUrl, String savedImageUrl) {
        if (imageUrl == null || imageUrl.isBlank() || imageUrl.equals(savedImageUrl)) {
            return;
        }
        requireUploaded(imageUrl);
    }

    private void requireUploaded(String imageUrl) {
        if (!properties.configured()) {
            throw new ServiceUnavailableException("이미지 업로드가 설정되지 않았습니다.");
        }
        String baseUrl = properties.imageBaseUrl();
        if (!imageUrl.startsWith(baseUrl)
                || !UsedImageReader.IMAGE_KEY.matcher(imageUrl.substring(baseUrl.length())).matches()) {
            throw new IllegalArgumentException("기웃에 업로드한 사진만 등록할 수 있습니다.");
        }
    }
}
