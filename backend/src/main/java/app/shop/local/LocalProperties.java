package app.shop.local;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param folder       where the database of the laptop is kept (never in git)
 * @param databasePort 0 means a throw-away database, as the tests use it
 * @param samples      fills an empty shop with sample products
 * @param lifeline     ends the server when the program that started it ends
 */
@ConfigurationProperties("shop.local")
record LocalProperties(String folder, int databasePort, boolean samples, boolean lifeline) {

    Path path() {
        return Path.of(folder).toAbsolutePath().normalize();
    }
}
