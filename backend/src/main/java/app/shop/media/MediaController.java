package app.shop.media;

import java.time.Duration;
import java.util.UUID;

import app.shop.platform.NotFound;
import io.swagger.v3.oas.annotations.Hidden;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Hands out the stored files: photos, videos and 3D models. A file never changes under its address, so a phone may keep it for a year. */
@Hidden
@RestController
class MediaController {

    private static final CacheControl FOR_GOOD = CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable();

    private final MediaStore store;

    MediaController(MediaStore store) {
        this.store = store;
    }

    @GetMapping("/media/{id}/{name}")
    ResponseEntity<Resource> file(@PathVariable UUID id, @PathVariable String name) {
        var path = store.file(id, name).orElseThrow(() -> new NotFound("This picture is not here any more."));
        var type = MediaType.parseMediaType(name.endsWith(".mp4") ? "video/mp4"
                : name.endsWith(".glb") ? "model/gltf-binary" : "image/webp");
        return ResponseEntity.ok().cacheControl(FOR_GOOD).contentType(type)
                .body(new FileSystemResource(path));
    }
}
