package app.shop.media;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import app.shop.platform.Refused;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks an uploaded video and films it again from nothing, with ffmpeg: upright, without sound, small enough for a
 * phone. What we store was therefore made by us, and nothing hidden in an upload survives.
 */
@Component
class Films {

    static final List<Integer> WIDTHS = List.of(360, 720);
    static final int WIDTH = 720;
    static final int HEIGHT = 1280;

    private static final Logger log = LoggerFactory.getLogger(Films.class);
    private static final double SHORTEST = 10;
    private static final double LONGEST = 30;
    private static final double HALF_A_SECOND = 0.5;
    private static final int LARGEST = 4320;
    /** How phones store very bright pictures. A normal screen would show them grey. */
    private static final Set<String> BRIGHT = Set.of("smpte2084", "arib-std-b67");
    private static final String DIMMED = "zscale=t=linear:npl=100,format=gbrpf32le,zscale=p=bt709,"
            + "tonemap=hable:desat=0,zscale=t=bt709:m=bt709:r=tv,";
    private static final String UPRIGHT = "scale=trunc(iw*sar/2)*2:ih,setsar=1,"
            + "crop=min(iw\\,ih*9/16):min(ih\\,iw*16/9),fps=30,scale=720:1280:flags=lanczos,format=yuv420p";
    /** Half of what the computer can do: the shop goes on while a video is prepared. */
    private static final String THREADS = String.valueOf(Math.max(2, Runtime.getRuntime().availableProcessors() / 2));

    private final String ffmpeg;
    private final String ffprobe;
    private final JsonMapper json;
    /** One after the other: preparing a video takes all the power a small server has. */
    private final Semaphore turn = new Semaphore(1, true);

    private record Shape(double width, double height, boolean bright, double seconds) {}

    Films(MediaProperties properties, JsonMapper json) {
        this.ffmpeg = properties.ffmpeg();
        this.ffprobe = properties.ffprobe();
        this.json = json;
    }

    /** Whether this computer can prepare videos. */
    boolean ready() {
        try {
            return new ProcessBuilder(ffmpeg, "-version").redirectErrorStream(true)
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD).start().waitFor() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Puts 360.mp4 and 720.mp4 into the folder. Says how many seconds the video takes. */
    BigDecimal make(Path upload, Path folder) throws IOException {
        if (!ready()) {
            throw new Refused("file", "This server cannot prepare videos, because the program ffmpeg is missing.");
        }
        var kind = kind(upload);
        // One video at a time keeps the shop quick for shoppers. Who comes second waits a little, but not for ever.
        try {
            if (!turn.tryAcquire(4, TimeUnit.MINUTES)) {
                throw new Refused("file", "Another video is being prepared right now. Please try again in a few minutes.");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Refused("file", "The server is stopping. Please try again in a minute.");
        }
        try {
            var shape = look(upload, kind, folder);
            check(shape);
            film(upload, kind, shape.bright, folder);
            var made = look(folder.resolve(WIDTH + ".mp4"), "mov", folder);
            checkLength(made.seconds);
            return BigDecimal.valueOf(made.seconds).setScale(1, RoundingMode.HALF_UP);
        } finally {
            turn.release();
        }
    }

    /** The first picture of a video we have made. */
    BufferedImage first(Path folder) throws IOException {
        var picture = folder.resolve("first.png");
        if (!run(folder, 60, List.of(ffmpeg, "-nostdin", "-v", "error", "-i", folder.resolve(WIDTH + ".mp4").toString(),
                "-frames:v", "1", "-update", "1", "-y", picture.toString()))) {
            throw new IOException("The first picture of a video could not be made");
        }
        var image = ImageIO.read(picture.toFile());
        Files.delete(picture);
        return image;
    }

    /** Told by its first bytes only: a list of other files, which ffmpeg could read too, must never be opened. */
    private static String kind(Path file) throws IOException {
        byte[] b;
        try (var in = Files.newInputStream(file)) {
            b = in.readNBytes(12);
        }
        if (b.length == 12 && new String(b, 4, 4, StandardCharsets.ISO_8859_1).equals("ftyp")) {
            return "mov";
        }
        if (b.length == 12 && b[0] == 0x1A && b[1] == 0x45 && (b[2] & 255) == 0xDF && (b[3] & 255) == 0xA3) {
            return "matroska";
        }
        throw new Refused("file", "Please choose a video: MP4, MOV or WebM.");
    }

    private Shape look(Path file, String kind, Path folder) throws IOException {
        var said = folder.resolve("look.json");
        boolean read = run(folder, 60, List.of(ffprobe, "-v", "error", "-protocol_whitelist", "file", "-f", kind,
                "-show_streams", "-show_format", "-of", "json", "-o", said.toString(), file.toString()));
        try {
            if (read) {
                var all = json.readTree(Files.readAllBytes(said));
                for (var stream : all.path("streams")) {
                    if (stream.path("codec_type").asString("").equals("video") && stream.path("width").asInt(0) > 0) {
                        return shape(stream, Double.parseDouble(all.path("format").path("duration").asString("0")));
                    }
                }
            }
        } catch (JacksonException | NumberFormatException e) {
            log.info("A video could not be read: {}", e.getMessage());
        } finally {
            Files.deleteIfExists(said);
        }
        throw unreadable();
    }

    /** A phone stores how it was held instead of turning the picture, and some old cameras store it squeezed. */
    private static Shape shape(JsonNode stream, double seconds) {
        boolean turned = false;
        for (var side : stream.path("side_data_list")) {
            turned |= Math.abs(side.path("rotation").asInt(0)) % 180 == 90;
        }
        var ratio = stream.path("sample_aspect_ratio").asString("1:1").split(":");
        double squeeze = ratio.length == 2 && !ratio[0].equals("0") && !ratio[1].equals("0")
                ? Double.parseDouble(ratio[0]) / Double.parseDouble(ratio[1]) : 1;
        double w = stream.path("width").asInt(0) * squeeze;
        double h = stream.path("height").asInt(0);
        boolean bright = BRIGHT.contains(stream.path("color_transfer").asString(""));
        return turned ? new Shape(h, w, bright, seconds) : new Shape(w, h, bright, seconds);
    }

    private static void check(Shape s) {
        checkLength(s.seconds);
        if (s.height < s.width * 1.2) {
            throw new Refused("file", "This video lies on its side. Please film with the phone held upright.");
        }
        if (Math.min(s.width, s.height * 9 / 16) < WIDTH) {
            throw new Refused("file", "This video is too small: it needs at least 720 by 1280 pixels.");
        }
        if (s.height > LARGEST) {
            throw new Refused("file", "This video is too large: at most 4320 pixels high.");
        }
    }

    private static void checkLength(double seconds) {
        if (seconds < SHORTEST - HALF_A_SECOND || seconds > LONGEST + HALF_A_SECOND) {
            long n = Math.round(seconds);
            throw new Refused("file", "This video is " + n + (n == 1 ? " second" : " seconds")
                    + " long. Please choose one of 10 to 30 seconds.");
        }
    }

    /** Both sizes at once, so the upload is read only once. */
    private void film(Path upload, String kind, boolean bright, Path folder) throws IOException {
        var command = new ArrayList<>(List.of(ffmpeg, "-nostdin", "-v", "error", "-threads", THREADS,
                "-protocol_whitelist", "file", "-f", kind, "-i", upload.toString(), "-filter_complex",
                "[0:v:0]" + (bright ? DIMMED : "") + UPRIGHT + ",split[large][to];[to]scale=360:640:flags=lanczos[small]"));
        command.addAll(output("small", "26", "600k", folder.resolve("360.mp4")));
        command.addAll(output("large", "24", "1800k", folder.resolve("720.mp4")));
        if (!run(folder, 300, command)) {
            throw unreadable();
        }
    }

    private static List<String> output(String picture, String quality, String most, Path file) {
        return List.of("-map", "[" + picture + "]", "-map_metadata", "-1", "-map_chapters", "-1", "-t", "31",
                "-c:v", "libx264", "-profile:v", "main", "-preset", "faster", "-threads", THREADS, "-crf", quality,
                "-maxrate", most, "-bufsize", most, "-g", "60", "-movflags", "+faststart", "-y", file.toString());
    }

    private static Refused unreadable() {
        return new Refused("file", "This video cannot be read. Please save it again as MP4.");
    }

    /** What the program says goes into a file, because a full pipe would stop it. */
    private static boolean run(Path folder, int seconds, List<String> command) throws IOException {
        var said = folder.resolve("said.txt");
        Process process = new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(said.toFile()).start();
        try {
            boolean ended = process.waitFor(seconds, TimeUnit.SECONDS);
            boolean worked = ended && process.exitValue() == 0;
            if (!worked) {
                log.info("{} did not work: {}", command.getFirst(), ended ? end(said) : "it took too long");
            }
            return worked;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            process.destroyForcibly().onExit().join();
            Files.deleteIfExists(said);
        }
    }

    private static @Nullable String end(Path file) throws IOException {
        var text = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1).strip();
        return text.substring(Math.max(0, text.length() - 300));
    }
}
