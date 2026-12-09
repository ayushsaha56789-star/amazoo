package app.shop.search;

import java.nio.file.Path;
import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the small model lies that reads a search by its meaning. Without it, the search reads only the words. */
@ConfigurationProperties("shop.meaning")
record MeaningProperties(@Nullable String folder) {

    Optional<Path> path() {
        return folder == null || folder.isBlank() ? Optional.empty() : Optional.of(Path.of(folder).toAbsolutePath().normalize());
    }
}
