package app.shop.platform;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Iterator;

import io.swagger.v3.core.converter.AnnotatedType;
import io.swagger.v3.core.converter.ModelConverter;
import io.swagger.v3.core.converter.ModelConverterContext;
import io.swagger.v3.core.util.Json;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.servers.Server;
import io.swagger.v3.oas.models.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The written contract names no computer, so it is the same on every machine, and it says of every part whether it is
 * always there. The websites rely on both.
 */
@Configuration(proxyBeanMethods = false)
@OpenAPIDefinition(info = @Info(title = "Shop", version = "1"), servers = @Server(url = "/"))
class ApiContract {

    @Bean
    ModelConverter requiredParts() {
        return new RequiredParts();
    }

    private static final class RequiredParts implements ModelConverter {

        @Override
        public @Nullable Schema<?> resolve(AnnotatedType type, ModelConverterContext context, Iterator<ModelConverter> chain) {
            var schema = chain.hasNext() ? chain.next().resolve(type, context, chain) : null;
            if (schema != null && schema.get$ref() != null) {
                var raw = Json.mapper().constructType(type.getType()).getRawClass();
                var model = context.getDefinedModels().get(schema.get$ref().replaceFirst("^.*/", ""));
                if (raw.isRecord() && model != null && model.getRequired() == null) {
                    model.setRequired(Arrays.stream(raw.getRecordComponents()).filter(RequiredParts::alwaysThere)
                            .map(RecordComponent::getName).toList());
                }
            }
            return schema;
        }

        private static boolean alwaysThere(RecordComponent part) {
            return !part.getAnnotatedType().isAnnotationPresent(Nullable.class);
        }
    }
}
