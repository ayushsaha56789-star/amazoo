package app.shop.media;

import java.util.List;
import java.util.UUID;

/** A stored 3D model: one .glb file, its size in bytes and the names of the colours (variants) it can be shown in. */
public record Model(UUID id, long bytes, List<String> variants) {}
