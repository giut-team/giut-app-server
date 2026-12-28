-- Flyway를 사용하지 않는 현재 환경에서는 아래 파일을 MySQL에 한 번 실행합니다.
-- INSERT IGNORE를 사용하므로 여러 번 실행해도 기존 태그를 중복 생성하지 않습니다.
SET NAMES utf8mb4;

INSERT IGNORE INTO profile_tags (tag_type, name, normalized_name, created_at) VALUES
    ('SKILL', 'Python', 'python', '2026-09-08 00:00:00'),
    ('SKILL', 'SQL', 'sql', '2026-09-08 00:00:00'),
    ('SKILL', 'Pandas', 'pandas', '2026-09-08 00:00:00'),
    ('SKILL', 'React', 'react', '2026-09-08 00:00:00'),
    ('SKILL', 'TypeScript', 'typescript', '2026-09-08 00:00:00'),
    ('SKILL', 'Tableau', 'tableau', '2026-09-08 00:00:00'),
    ('SKILL', 'Excel · 함수', 'excel · 함수', '2026-09-08 00:00:00'),
    ('SKILL', 'Java', 'java', '2026-09-08 00:00:00'),
    ('SKILL', 'R', 'r', '2026-09-08 00:00:00'),
    ('SKILL', 'Node.js', 'node.js', '2026-09-08 00:00:00'),
    ('SKILL', 'Spring', 'spring', '2026-09-08 00:00:00'),
    ('SKILL', 'Swift', 'swift', '2026-09-08 00:00:00'),
    ('SKILL', 'Kotlin', 'kotlin', '2026-09-08 00:00:00'),
    ('SKILL', 'Notion', 'notion', '2026-09-08 00:00:00'),
    ('SKILL', 'PPT 기획서', 'ppt 기획서', '2026-09-08 00:00:00'),
    ('SKILL', '설문·인터뷰', '설문·인터뷰', '2026-09-08 00:00:00'),
    ('SKILL', 'GA4', 'ga4', '2026-09-08 00:00:00'),
    ('SKILL', '카피라이팅', '카피라이팅', '2026-09-08 00:00:00'),
    ('SKILL', 'Figma', 'figma', '2026-09-08 00:00:00'),
    ('SKILL', 'Illustrator', 'illustrator', '2026-09-08 00:00:00'),
    ('SKILL', 'Premiere', 'premiere', '2026-09-08 00:00:00'),
    ('SKILL', 'SNS 운영', 'sns 운영', '2026-09-08 00:00:00');

-- 관심 분야는 공모전 카테고리(Competition.Category)와 같다.
INSERT IGNORE INTO profile_tags (tag_type, name, normalized_name, competition_category, created_at) VALUES
    ('INTEREST', '기획/아이디어', '기획/아이디어', 'PLANNING_IDEA', '2026-09-08 00:00:00'),
    ('INTEREST', '광고/마케팅', '광고/마케팅', 'ADVERTISING_MARKETING', '2026-09-08 00:00:00'),
    ('INTEREST', 'AI/데이터', 'ai/데이터', 'AI_DATA', '2026-09-08 00:00:00'),
    ('INTEREST', '논문/리포트', '논문/리포트', 'PAPER_REPORT', '2026-09-08 00:00:00'),
    ('INTEREST', '영상/UCC/사진', '영상/ucc/사진', 'VIDEO_UCC_PHOTO', '2026-09-08 00:00:00'),
    ('INTEREST', '디자인/캐릭터/웹툰', '디자인/캐릭터/웹툰', 'DESIGN_CHARACTER_WEBTOON', '2026-09-08 00:00:00'),
    ('INTEREST', '웹/모바일/IT', '웹/모바일/it', 'WEB_MOBILE_IT', '2026-09-08 00:00:00'),
    ('INTEREST', '게임/소프트웨어', '게임/소프트웨어', 'GAME_SOFTWARE', '2026-09-08 00:00:00'),
    ('INTEREST', '과학/공학', '과학/공학', 'SCIENCE_ENGINEERING', '2026-09-08 00:00:00'),
    ('INTEREST', '문학/글/시나리오', '문학/글/시나리오', 'LITERATURE_WRITING_SCENARIO', '2026-09-08 00:00:00'),
    ('INTEREST', '건축/건설/인테리어', '건축/건설/인테리어', 'ARCHITECTURE_CONSTRUCTION_INTERIOR', '2026-09-08 00:00:00'),
    ('INTEREST', '네이밍/슬로건', '네이밍/슬로건', 'NAMING_SLOGAN', '2026-09-08 00:00:00'),
    ('INTEREST', '예체능/미술/음악', '예체능/미술/음악', 'ENTERTAINMENT_ART_MUSIC', '2026-09-08 00:00:00'),
    ('INTEREST', '기타', '기타', 'ETC', '2026-09-08 00:00:00');
