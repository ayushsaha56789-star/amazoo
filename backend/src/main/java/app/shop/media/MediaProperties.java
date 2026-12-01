package app.shop.media;

import java.nio.file.Path;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Where the photo and video files are kept, and the program that prepares the videos. */
@ConfigurationProperties("shop.media")
record MediaProperties(String folder, String ffmpeg) {

    Path path() {
        return Path.of(folder).toAbsolutePath().normalize();
    }

    /** The second program of ffmpeg. It lies next to the first one. */
    String ffprobe() {
        return ffmpeg.replaceFirst("ffmpeg(\\.exe)?$", "ffprobe$1");
    }
}
