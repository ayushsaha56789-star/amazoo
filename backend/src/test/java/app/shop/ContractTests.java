package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * The websites are built from openapi.json. When the server changes what it answers, this test fails until the file is
 * written again: {@code mvnw test -Dtest=ContractTests -Dcontract=write}, then {@code npm run types} in frontend.
 */
@ShopTest
class ContractTests {

    private static final Path CONTRACT = Path.of("openapi.json");

    @Autowired
    MockMvcTester mvc;

    @Test
    void theWrittenContractIsWhatTheServerDoes() throws IOException {
        var json = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT)
                .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).build();
        var answer = mvc.get().uri("/api/openapi").exchange().getResponse().getContentAsString();
        var now = json.writeValueAsString(json.treeToValue(json.readTree(answer), Object.class)).replace("\r\n", "\n") + "\n";
        if ("write".equals(System.getProperty("contract"))) {
            Files.writeString(CONTRACT, now);
        }
        assertThat(CONTRACT).exists();
        assertThat(Files.readString(CONTRACT).replace("\r\n", "\n")).isEqualTo(now);
    }
}
