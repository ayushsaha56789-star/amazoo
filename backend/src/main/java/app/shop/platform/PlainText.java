package app.shop.platform;

import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.core.JsonParser;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.StringDeserializer;
import tools.jackson.databind.module.SimpleModule;

/**
 * Takes the unseen control characters out of every text the server reads as JSON: nobody types them, a nul character
 * makes the database refuse the whole row, and the others only cause trouble in emails, texts and files. Line breaks
 * and tabs stay, and a carriage return becomes a line break. Texts that come another way, such as the words of a
 * search in the address, are checked by the database, and {@link Problems} refuses what it cannot keep in a sentence.
 */
@Component
class PlainText extends SimpleModule {

    private static final Pattern RETURN = Pattern.compile("\\r\\n?");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}&&[^\\n\\t]]");

    PlainText() {
        super("shop-plain-text");
        addDeserializer(String.class, new Read());
    }

    /** "text" without its control characters, but with its line breaks and tabs. */
    static String clean(String text) {
        return CONTROL.matcher(RETURN.matcher(text).replaceAll("\n")).replaceAll("");
    }

    /** Reads a text as Jackson does, and then cleans it; also in lists, arrays and maps of texts. */
    private static final class Read extends StringDeserializer {

        @Override
        public @Nullable String deserialize(JsonParser parser, DeserializationContext context) {
            var text = super.deserialize(parser, context);
            return text == null ? null : clean(text);
        }
    }
}
