-- 수동 적용용(MySQL 8.4 기준). 대상 DB·백업을 확인하고 서버 배포 전에 적용한다. 자동 실행하지 않는다.
-- 프로필 관심 분야(INTEREST) 선택지를 공모전 카테고리 14개로 바꾼다. 회원이 고른 예전 관심 분야는 지우고 다시 고르게 한다.
--
-- 예전 서버가 도는 동안 먼저 적용해도 된다. 새 서버를 배포할 때까지 관리자 기본 태그 등록 API를 호출하지 않는다.
-- 호출해서 예전 관심 분야 5개가 다시 생겼으면 SET NAMES와 2)를 한 번 더 실행한다.
--
-- 삭제는 되돌릴 수 없다. 적용 전에 대상 수를 확인하고 필요하면 백업한다.
--   SELECT COUNT(*) FROM profile_tags WHERE tag_type = 'INTEREST';
--   SELECT COUNT(*) FROM user_profile_tags upt
--     JOIN profile_tags pt ON pt.id = upt.tag_id WHERE pt.tag_type = 'INTEREST';
--   CREATE TABLE backup_v48_profile_tags AS
--     SELECT * FROM profile_tags WHERE tag_type = 'INTEREST';
--   CREATE TABLE backup_v48_user_profile_tags AS
--     SELECT upt.* FROM user_profile_tags upt
--     JOIN profile_tags pt ON pt.id = upt.tag_id WHERE pt.tag_type = 'INTEREST';

-- 터미널 설정과 상관없이 한글 이름을 UTF-8로 저장한다.
SET NAMES utf8mb4;

-- 1) 컬럼과 유일 제약 추가. 카테고리마다 관심 분야를 하나만 둔다. 기술 스택(SKILL)은 NULL이라 여러 개여도 된다.
--    이미 있으면 이 문장을 빼고 SET NAMES와 2)만 실행한다(운영은 ddl-auto=update라 서버가 먼저 시작하면 직접 추가한다).
--    mysql 명령으로 파일을 통째로 실행하면 이 문장의 오류에서 멈춰 2)가 실행되지 않는다.
--    서버가 만든 컬럼에는 지금 있는 카테고리만 허용하는 CHECK가 붙을 수 있다. SHOW CREATE TABLE profile_tags로 확인하고
--    있으면 지운다. 남겨 두면 나중에 추가한 카테고리를 저장하지 못한다.
ALTER TABLE profile_tags
    ADD COLUMN competition_category VARCHAR(40) NULL,
    ADD CONSTRAINT uk_profile_tags_competition_category UNIQUE (competition_category);

-- 2) 카테고리가 없는 예전 관심 분야만 지운다. 다시 실행해도 새 관심 분야와 회원의 새 선택은 그대로다.
START TRANSACTION;

DELETE upt FROM user_profile_tags upt
JOIN profile_tags pt ON pt.id = upt.tag_id
WHERE pt.tag_type = 'INTEREST' AND pt.competition_category IS NULL;

-- 코드상 기술(SKILL) 태그만 연결되지만, 남은 참조가 있으면 태그 삭제가 FK로 막히므로 함께 정리한다.
DELETE pist FROM portfolio_item_skill_tags pist
JOIN profile_tags pt ON pt.id = pist.tag_id
WHERE pt.tag_type = 'INTEREST' AND pt.competition_category IS NULL;

DELETE prst FROM profile_role_skill_tags prst
JOIN profile_tags pt ON pt.id = prst.tag_id
WHERE pt.tag_type = 'INTEREST' AND pt.competition_category IS NULL;

DELETE FROM profile_tags WHERE tag_type = 'INTEREST' AND competition_category IS NULL;

INSERT IGNORE INTO profile_tags (tag_type, name, normalized_name, competition_category, created_at) VALUES
    ('INTEREST', '기획/아이디어', '기획/아이디어', 'PLANNING_IDEA', UTC_TIMESTAMP(6)),
    ('INTEREST', '광고/마케팅', '광고/마케팅', 'ADVERTISING_MARKETING', UTC_TIMESTAMP(6)),
    ('INTEREST', 'AI/데이터', 'ai/데이터', 'AI_DATA', UTC_TIMESTAMP(6)),
    ('INTEREST', '논문/리포트', '논문/리포트', 'PAPER_REPORT', UTC_TIMESTAMP(6)),
    ('INTEREST', '영상/UCC/사진', '영상/ucc/사진', 'VIDEO_UCC_PHOTO', UTC_TIMESTAMP(6)),
    ('INTEREST', '디자인/캐릭터/웹툰', '디자인/캐릭터/웹툰', 'DESIGN_CHARACTER_WEBTOON', UTC_TIMESTAMP(6)),
    ('INTEREST', '웹/모바일/IT', '웹/모바일/it', 'WEB_MOBILE_IT', UTC_TIMESTAMP(6)),
    ('INTEREST', '게임/소프트웨어', '게임/소프트웨어', 'GAME_SOFTWARE', UTC_TIMESTAMP(6)),
    ('INTEREST', '과학/공학', '과학/공학', 'SCIENCE_ENGINEERING', UTC_TIMESTAMP(6)),
    ('INTEREST', '문학/글/시나리오', '문학/글/시나리오', 'LITERATURE_WRITING_SCENARIO', UTC_TIMESTAMP(6)),
    ('INTEREST', '건축/건설/인테리어', '건축/건설/인테리어', 'ARCHITECTURE_CONSTRUCTION_INTERIOR', UTC_TIMESTAMP(6)),
    ('INTEREST', '네이밍/슬로건', '네이밍/슬로건', 'NAMING_SLOGAN', UTC_TIMESTAMP(6)),
    ('INTEREST', '예체능/미술/음악', '예체능/미술/음악', 'ENTERTAINMENT_ART_MUSIC', UTC_TIMESTAMP(6)),
    ('INTEREST', '기타', '기타', 'ETC', UTC_TIMESTAMP(6));

COMMIT;

-- 확인: 14건이고 한글 이름이 깨지지 않아야 한다.
-- SELECT id, name, competition_category FROM profile_tags WHERE tag_type = 'INTEREST' ORDER BY id;

-- 복구: 예전 서버는 새 컬럼을 쓰지 않으므로 그대로 뜬다. DROP은 별도 승인 없이 하지 않는다.
