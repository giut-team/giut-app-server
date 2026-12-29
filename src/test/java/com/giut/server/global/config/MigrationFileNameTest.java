package com.giut.server.global.config;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class MigrationFileNameTest {

    private static final Path MIGRATION = Path.of("src/main/resources/db/migration");
    private static final Path MANUAL = Path.of("src/main/resources/db/manual");
    /** 기준 번호보다 앞이라 실행되지 않는 예전 파일. */
    private static final String OLD_FILE = "V1__create_members.sql";
    private static final int BASELINE = readBaseline();
    private static final Pattern FILE_NAME = Pattern.compile("V[1-9]\\d*__[a-z0-9_]+\\.sql");
    private static final Pattern VERSION = Pattern.compile("V(\\d+)_.*");

    /** 번호가 겹치거나 이미 적용한 번호보다 앞이면 서버가 뜨지 않고, 이름 형식이 틀리면 오류 없이 실행되지 않는다. */
    @Test
    void newMigrationsContinueFromBaselineWithoutGapsOrDuplicates() throws IOException {
        List<String> files = fileNames(MIGRATION).stream().filter(name -> !name.equals(OLD_FILE)).toList();

        assertThat(files)
                .as("db/migration의 파일 이름은 V49__add_example.sql 형식이어야 한다(밑줄 두 개, 영문 소문자)")
                .allMatch(name -> FILE_NAME.matcher(name).matches());
        assertThat(files.stream().map(MigrationFileNameTest::version).sorted())
                .as("새 SQL의 번호는 dev의 마지막 번호 + 1이어야 한다. 현재 파일: %s", files)
                .containsExactlyElementsOf(IntStream.rangeClosed(BASELINE + 1, BASELINE + files.size()).boxed().toList());
    }

    @Test
    void manualDirectoryEndsAtBaseline() throws IOException {
        assertThat(fileNames(MANUAL).stream().mapToInt(MigrationFileNameTest::version).max())
                .as("db/manual의 SQL은 자동으로 실행되지 않는다. 기준 번호(%d)보다 뒤의 SQL은 db/migration에 넣는다", BASELINE)
                .hasValue(BASELINE);
    }

    private static List<String> fileNames(Path directory) throws IOException {
        try (var paths = Files.walk(directory)) {
            return paths.filter(Files::isRegularFile).map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".sql")).toList();
        }
    }

    private static int version(String fileName) {
        Matcher matcher = VERSION.matcher(fileName);
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    private static int readBaseline() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        return Integer.parseInt(yaml.getObject().getProperty("spring.flyway.baseline-version"));
    }
}
