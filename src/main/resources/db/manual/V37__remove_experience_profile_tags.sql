-- MySQL 8.4 수동 적용용. 대상 스키마를 선택한 뒤 실행한다.
-- 프로필 활동 경험(EXPERIENCE) 태그와 사용자가 고른 연결을 삭제한다.
--
-- 적용 순서: 이 SQL을 먼저 적용한 뒤 EXPERIENCE를 제거한 서버를 배포한다.
--   dev DB는 dev 머지 전에, 운영 DB는 main 머지 전에 적용한다.
--   EXPERIENCE 행이 남은 채로 새 서버가 뜨면 그 태그를 가진 프로필 조회가 실패한다.
--   예전 서버가 도는 동안 먼저 적용해도 안전하다.
--
-- 삭제는 되돌릴 수 없다. 적용 전에 대상 수를 확인하고 필요하면 백업한다.
--   SELECT COUNT(*) FROM profile_tags WHERE tag_type = 'EXPERIENCE';
--   SELECT COUNT(*) FROM user_profile_tags upt
--     JOIN profile_tags pt ON pt.id = upt.tag_id WHERE pt.tag_type = 'EXPERIENCE';
--   CREATE TABLE backup_v37_profile_tags AS
--     SELECT * FROM profile_tags WHERE tag_type = 'EXPERIENCE';
--   CREATE TABLE backup_v37_user_profile_tags AS
--     SELECT upt.* FROM user_profile_tags upt
--     JOIN profile_tags pt ON pt.id = upt.tag_id WHERE pt.tag_type = 'EXPERIENCE';
--
-- 다시 실행해도 지울 행이 없으면 아무것도 바꾸지 않는다.
START TRANSACTION;

DELETE upt FROM user_profile_tags upt
JOIN profile_tags pt ON pt.id = upt.tag_id
WHERE pt.tag_type = 'EXPERIENCE';

-- 코드상 기술(SKILL) 태그만 연결되지만, 남은 참조가 있으면 태그 삭제가 FK로 막히므로 함께 정리한다.
DELETE pist FROM portfolio_item_skill_tags pist
JOIN profile_tags pt ON pt.id = pist.tag_id
WHERE pt.tag_type = 'EXPERIENCE';

DELETE prst FROM profile_role_skill_tags prst
JOIN profile_tags pt ON pt.id = prst.tag_id
WHERE pt.tag_type = 'EXPERIENCE';

DELETE FROM profile_tags WHERE tag_type = 'EXPERIENCE';

COMMIT;
