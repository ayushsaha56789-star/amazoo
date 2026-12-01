package app.shop.media;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Keeps photos (and later videos) in a folder, each in the sizes a phone or a laptop needs. */
@Service
public class MediaStore {

    private static final int[] WIDTHS = {320, 480, 640, 960, 1280};
    private static final Pattern FILE = Pattern.compile("[0-9]{2,4}\\.webp");

    private final JdbcClient jdbc;
    private final Path folder;

    MediaStore(JdbcClient jdbc, MediaProperties properties) {
        this.jdbc = jdbc;
        this.folder = properties.path();
    }

    @Transactional
    public Photo addPhoto(byte[] file) {
        var image = Pictures.read(file);
        int full = Math.min(image.getWidth(), WIDTHS[WIDTHS.length - 1]);
        var widths = IntStream.concat(IntStream.of(WIDTHS).filter(w -> w < full), IntStream.of(full)).boxed().toList();
        var photo = new Photo(UUID.randomUUID(), image.getWidth(), image.getHeight(), Pictures.tone(image), widths);
        try {
            var place = Files.createDirectories(folder.resolve(photo.id().toString()));
            for (int w : widths) {
                Pictures.writeWebp(Pictures.scaled(image, w), place.resolve(w + ".webp"));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The photo could not be stored", e);
        }
        jdbc.sql("insert into media (id, kind, width, height, tone, widths) values (:id, 'photo', :w, :h, :tone, :widths)")
                .param("id", photo.id()).param("w", photo.width()).param("h", photo.height())
                .param("tone", photo.tone()).param("widths", widths.toArray(Integer[]::new)).update();
        return photo;
    }

    public Map<UUID, Photo> photos(Collection<UUID> ids) {
        var found = new HashMap<UUID, Photo>();
        if (!ids.isEmpty()) {
            jdbc.sql("select id, width, height, tone, widths from media where kind = 'photo' and id in (:ids)")
                    .param("ids", ids).query(rs -> {
                        var id = rs.getObject("id", UUID.class);
                        var widths = List.of((Integer[]) rs.getArray("widths").getArray());
                        found.put(id, new Photo(id, rs.getInt("width"), rs.getInt("height"), rs.getString("tone"), widths));
                    });
        }
        return found;
    }

    /** The stored file, or nothing. Only names we made ourselves are looked up. */
    Optional<Path> file(UUID id, String name) {
        return Stream.of(name).filter(n -> FILE.matcher(n).matches())
                .map(n -> folder.resolve(id.toString()).resolve(n)).filter(Files::isRegularFile).findFirst();
    }
}
