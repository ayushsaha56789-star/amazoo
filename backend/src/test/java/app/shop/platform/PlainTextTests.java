package app.shop.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import app.shop.ShopTest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.http.MockHttpInputMessage;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import tools.jackson.databind.json.JsonMapper;

/** Texts without the characters nobody types, and a sentence for a text the database cannot keep. */
@ShopTest
class PlainTextTests {

    @Autowired
    MockMvcTester mvc;

    @Autowired
    JsonMapper json;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Problems problems;

    record Sent(String name, List<String> lines, Map<String, String> more, String[] also) {}

    @Test
    void textsLoseTheirControlCharactersButKeepTheirLines() {
        var sent = json.readValue("""
                {"name": "Ra\\u0000hul\\u0007", "lines": ["Flat 4\\r\\nMG Road", "Near\\rthe\\tpark"],
                 "more": {"note": "\\u0085ring twice"}, "also": ["\\u001b[31mred", null]}
                """, Sent.class);
        assertThat(sent.name()).isEqualTo("Rahul");
        assertThat(sent.lines()).containsExactly("Flat 4\nMG Road", "Near\nthe\tpark");
        assertThat(sent.more()).containsExactly(Map.entry("note", "ring twice"));
        assertThat(sent.also()).containsExactly("[31mred", null);
        // the letters of every language stay as they are, and so do the joiners inside Hindi words
        var words = "\u0915\u094d\u200d\u0937 chai \u2615 \u20b9298";
        assertThat(PlainText.clean(words)).isEqualTo(words);
    }

    @Test
    void theServerReadsWhatIsSentToItSo(@Autowired RequestMappingHandlerAdapter adapter) throws IOException {
        @SuppressWarnings("unchecked")
        var reader = (HttpMessageConverter<Object>) adapter.getMessageConverters().stream()
                .filter(c -> c.canRead(Sent.class, MediaType.APPLICATION_JSON)).findFirst().orElseThrow();
        var message = new MockHttpInputMessage("{\"name\": \"Ra\\u0000hul\"}".getBytes(StandardCharsets.UTF_8));
        message.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        assertThat(((Sent) reader.read(Sent.class, message)).name()).isEqualTo("Rahul");
        // the words of a search in the address are split into words before anything keeps them
        assertThat(mvc.get().uri("/api/shop/products?q={q}", "chai\u0000mug").exchange()).hasStatusOk();
    }

    @Test
    void whatTheDatabaseCannotKeepIsRefusedInASentence() {
        // a nul character, as in words that come in the address
        var nul = problems.database(refused("select :value", "chai\u0000mug"));
        assertThat(nul).extracting(ProblemDetail::getStatus, ProblemDetail::getDetail)
                .containsExactly(422, Problems.UNKEEPABLE);
        // and written the way JSON writes it
        var inJson = problems.database(refused("select cast(:value as jsonb)::text", "{\"q\": \"\\u0000\"}"));
        assertThat(inJson).extracting(ProblemDetail::getStatus).isEqualTo(422);
        // any other failure of the database is still one of ours
        var other = problems.database(refused("select (1 / cast(:value as int))::text", "0"));
        assertThat(other).extracting(ProblemDetail::getStatus).isEqualTo(500);
    }

    /** The database's refusal of "sql" with "value". */
    private DataAccessException refused(String sql, String value) {
        var refused = catchThrowableOfType(DataAccessException.class,
                () -> jdbc.sql(sql).param("value", value).query(String.class).single());
        assertThat(refused).as("refused").isNotNull();
        return refused;
    }
}
