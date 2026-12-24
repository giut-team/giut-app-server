package com.giut.server.profile.service;

import org.springframework.boot.test.context.SpringBootTest;

/** CI에서 항상 실행되는 H2 버전. 실제 MySQL 조회는 {@link PublicProfileSearchMySqlTest}에서 확인한다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:giut_profile_search;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.database-platform=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "jwt.secret=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "DISCORD_ALERT_WEBHOOK_URL="
})
class PublicProfileSearchPersistenceTest extends PublicProfileSearchScenarios {

    @Override
    protected void prepareDatabase() {
        em.createNativeQuery("CREATE ALIAS IF NOT EXISTS JSON_QUOTE FOR 'com.giut.server.profile.support.H2ProfileJsonFunctions.jsonQuote'").executeUpdate();
        em.createNativeQuery("CREATE ALIAS IF NOT EXISTS JSON_CONTAINS FOR 'com.giut.server.profile.support.H2ProfileJsonFunctions.jsonContains'").executeUpdate();
    }
}
