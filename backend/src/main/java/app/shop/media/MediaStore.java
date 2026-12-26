package app.shop.media;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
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

import app.shop.platform.Refused;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.util.FileSystemUtils;

/** Keeps photos and videos in a folder, each in the sizes a phone or a laptop needs, and 3D models as they came. */
@Service
public class MediaStore {

    private static final int[] WIDTHS = {320, 480, 640, 960, 1280};
    private static final Pattern FILE = Pattern.compile("[0-9]{2,4}\\.(webp|mp4)|model\\.glb");
    private static final String MODEL = "model.glb";
    private static final int LARGEST_VIDEO = 120 * 1024 * 1024;

    private final JdbcClient jdbc;
    private final Path folder;
    private final Films films;
    private final Models models;

    MediaStore(JdbcClient jdbc, MediaProperties properties, Films films, Models models) {
        this.jdbc = jdbc;
        this.films = films;
        this.models = models;
        this.folder = properties.path();
    }

    public Photo addPhoto(byte[] file) {
        return keep(Pictures.read(file));
    }

    /**
     * A photo from a shopper: at most "largest" pixels on its longest side, so that reading it never takes much of
     * the server's memory.
     */
    public Photo addPhoto(byte[] file, int largest) {
        return keep(Pictures.read(file, largest));
    }

    /** Whether this server can prepare videos. */
    public boolean canFilm() {
        return films.ready();
    }

    /** Takes as long as preparing the video takes: some seconds. */
    public Video.New addVideo(InputStream upload) {
        var id = UUID.randomUUID();
        try {
            var work = Files.createTempDirectory(Files.createDirectories(folder), "new-");
            try {
                var file = work.resolve("upload");
                if (Files.copy(upload, file) > LARGEST_VIDEO) {
                    throw new Refused("file", "This video is too large: at most 120 MB.");
                }
                var made = Files.createDirectory(work.resolve("made"));
                var seconds = films.make(file, made);
                var poster = keep(films.first(made));
                Files.move(made, folder.resolve(id.toString()));
                jdbc.sql("""
                        insert into media (id, kind, width, height, seconds, tone, widths)
                        values (:id, 'video', :w, :h, :seconds, :tone, :widths)
                        """)
                        .param("id", id).param("w", Films.WIDTH).param("h", Films.HEIGHT).param("seconds", seconds)
                        .param("tone", poster.tone()).param("widths", Films.WIDTHS.toArray(Integer[]::new)).update();
                var video = new Video(id, Films.WIDTH, Films.HEIGHT, seconds.doubleValue(), Films.WIDTHS);
                return new Video.New(video, poster);
            } finally {
                FileSystemUtils.deleteRecursively(work);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The video could not be stored", e);
        }
    }

    /** A 3D model (.glb), checked and kept as it came, at /media/{id}/model.glb. */
    public Model addModel(InputStream upload) {
        var id = UUID.randomUUID();
        try {
            var work = Files.createTempDirectory(Files.createDirectories(folder), "new-");
            try {
                var file = work.resolve(MODEL);
                if (Files.copy(upload, file) > Models.LARGEST) {
                    throw new Refused("file", "This 3D model is too large: at most 25 MB.");
                }
                var variants = models.check(Files.readAllBytes(file));
                long bytes = Files.size(file);
                var place = Files.createDirectory(work.resolve("made"));
                Files.move(file, place.resolve(MODEL));
                Files.move(place, folder.resolve(id.toString()));
                jdbc.sql("insert into media (id, kind, bytes, variants) values (:id, 'model', :bytes, :variants)")
                        .param("id", id).param("bytes", bytes).param("variants", variants.toArray(String[]::new))
                        .update();
                return new Model(id, bytes, variants);
            } finally {
                FileSystemUtils.deleteRecursively(work);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("The 3D model could not be stored", e);
        }
    }

    private Photo keep(BufferedImage image) {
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

    public Map<UUID, Video> videos(Collection<UUID> ids) {
        var found = new HashMap<UUID, Video>();
        if (!ids.isEmpty()) {
            jdbc.sql("select id, width, height, seconds, widths from media where kind = 'video' and id in (:ids)")
                    .param("ids", ids).query(rs -> {
                        var id = rs.getObject("id", UUID.class);
                        var widths = List.of((Integer[]) rs.getArray("widths").getArray());
                        found.put(id, new Video(id, rs.getInt("width"), rs.getInt("height"), rs.getDouble("seconds"), widths));
                    });
        }
        return found;
    }

    public Map<UUID, Model> models(Collection<UUID> ids) {
        var found = new HashMap<UUID, Model>();
        if (!ids.isEmpty()) {
            jdbc.sql("select id, bytes, variants from media where kind = 'model' and id in (:ids)")
                    .param("ids", ids).query(rs -> {
                        var id = rs.getObject("id", UUID.class);
                        var variants = List.of((String[]) rs.getArray("variants").getArray());
                        found.put(id, new Model(id, rs.getLong("bytes"), variants));
                    });
        }
        return found;
    }

    /**
     * Deletes photos that nobody uses any more, such as those of a deleted review: their rows, then their files. A
     * photo that a product still shows cannot be deleted (the database refuses).
     */
    public void forget(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return;
        }
        jdbc.sql("delete from media where kind = 'photo' and id in (:ids)").param("ids", ids).update();
        try {
            for (var id : ids) {
                FileSystemUtils.deleteRecursively(folder.resolve(id.toString()));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("A photo could not be deleted", e);
        }
    }

    /** The stored file, or nothing. Only names we made ourselves are looked up. */
    Optional<Path> file(UUID id, String name) {
        return Stream.of(name).filter(n -> FILE.matcher(n).matches())
                .map(n -> folder.resolve(id.toString()).resolve(n)).filter(Files::isRegularFile).findFirst();
    }
}
