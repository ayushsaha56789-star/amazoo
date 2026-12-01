package app.shop.media;

import java.util.List;
import java.util.UUID;

/** A stored video: upright, without sound, in the widths we keep. */
public record Video(UUID id, int width, int height, double seconds, List<Integer> widths) {

    /** A video that has just been stored, and its first picture. */
    public record New(Video video, Photo poster) {}
}
