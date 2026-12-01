package app.shop.media;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the photo and video files are kept. */
@ConfigurationProperties("shop.media")
record MediaProperties(String folder) {

    Path path() {
        return Path.of(folder).toAbsolutePath().normalize();
    }
}
