package app.shop.media;

import java.util.List;
import java.util.UUID;

/** A stored photo: its size, the colour around its edge (shown while it loads) and the widths we keep. */
public record Photo(UUID id, int width, int height, String tone, List<Integer> widths) {}
