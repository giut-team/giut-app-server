-- 수동 적용용(MySQL 8.4 기준). 대상 DB·백업을 확인하고 서버 배포 전에 적용한다. 자동 실행하지 않는다.
-- 카카오와 Apple 회원 ID를 따로 저장해, 한 회원에게 두 로그인 수단을 연결할 수 있게 한다.
-- 1) 컬럼 추가. 이미 있으면 건너뛴다(운영은 ddl-auto=update라 서버가 먼저 시작하면 직접 추가한다).
ALTER TABLE users
    ADD COLUMN kakao_id VARCHAR(100) NULL,
    ADD COLUMN apple_id VARCHAR(100) NULL,
    ADD CONSTRAINT uk_users_kakao_id UNIQUE (kakao_id),
    ADD CONSTRAINT uk_users_apple_id UNIQUE (apple_id);
-- 2) 기존 값 옮기기. 탈퇴·정지된 회원도 옮겨야 다시 로그인할 때 지금처럼 거절된다.
--    이전 서버는 새 컬럼을 채우지 않으므로, 배포 뒤 아래 UPDATE 두 개를 한 번 더 실행한다.
UPDATE users SET kakao_id = oauth_provider_id WHERE oauth_provider = 'KAKAO' AND kakao_id IS NULL;
UPDATE users SET apple_id = oauth_provider_id WHERE oauth_provider = 'APPLE' AND apple_id IS NULL;
-- 확인: 0건이어야 한다.
-- SELECT COUNT(*) FROM users WHERE (oauth_provider = 'KAKAO' AND kakao_id IS NULL) OR (oauth_provider = 'APPLE' AND apple_id IS NULL);
-- 복구: 이전 서버는 oauth_provider_id로 회원을 찾으므로 그대로 뜬다. DROP은 별도 승인 없이 하지 않는다.
