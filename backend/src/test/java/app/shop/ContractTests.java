package app.shop;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.WildcardType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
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

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping handlers;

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

    /**
     * The contract calls each kind of data by the short name of its Java type. Two types with one name would quietly
     * become one, and the websites would be built with the fields of the wrong one.
     */
    @Test
    void noTwoKindsOfDataShareAName() {
        var seen = new TreeMap<String, Set<Class<?>>>();
        for (var handler : handlers.getHandlerMethods().values()) {
            collect(handler.getReturnType().getGenericParameterType(), seen);
            for (var parameter : handler.getMethodParameters()) {
                if (parameter.hasParameterAnnotation(RequestBody.class)) {
                    collect(parameter.getGenericParameterType(), seen);
                }
            }
        }
        assertThat(seen).isNotEmpty().allSatisfy((name, types) -> assertThat(types)
                .as("Several types are called %s. Please give all but one of them another name.", name).hasSize(1));
    }

    private static void collect(Type type, Map<String, Set<Class<?>>> seen) {
        switch (type) {
            case ParameterizedType generic -> {
                collect(generic.getRawType(), seen);
                for (var argument : generic.getActualTypeArguments()) {
                    collect(argument, seen);
                }
            }
            case WildcardType wildcard -> {
                for (var bound : wildcard.getUpperBounds()) {
                    collect(bound, seen);
                }
            }
            case GenericArrayType array -> collect(array.getGenericComponentType(), seen);
            case Class<?> plain when plain.isArray() -> collect(plain.getComponentType(), seen);
            case Class<?> plain when plain.getName().startsWith("app.shop.") -> {
                if (seen.computeIfAbsent(plain.getSimpleName(), name -> new LinkedHashSet<>()).add(plain)
                        && plain.isRecord()) {
                    for (var component : plain.getRecordComponents()) {
                        collect(component.getGenericType(), seen);
                    }
                }
            }
            default -> {
                // types of Java and Spring have their own names in the contract
            }
        }
    }
}
