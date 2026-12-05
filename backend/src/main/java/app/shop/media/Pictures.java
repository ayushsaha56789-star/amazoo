package app.shop.media;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Set;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;

import app.shop.platform.Refused;

/**
 * Reads an uploaded picture and draws it again from nothing. What we store was therefore made by us:
 * hidden data inside an upload (a place, a script) does not survive.
 */
final class Pictures {

    private static final Set<String> TYPES = Set.of("image/jpeg", "image/png", "image/webp");
    private static final int SMALLEST = 600;
    private static final int LARGEST = 12_000;
    private static final long MOST_PIXELS = 60_000_000;

    private Pictures() {}

    static BufferedImage read(byte[] file) {
        return read(file, LARGEST);
    }

    /** As {@link #read(byte[])}, but with at most "largest" pixels on the longest side. */
    static BufferedImage read(byte[] file, int largest) {
        try (var in = ImageIO.createImageInputStream(new ByteArrayInputStream(file))) {
            var readers = ImageIO.getImageReaders(in);
            while (readers.hasNext()) {
                var reader = readers.next();
                if (TYPES.stream().anyMatch(t -> Set.of(reader.getOriginatingProvider().getMIMETypes()).contains(t))) {
                    return read(reader, in, file, Math.min(largest, LARGEST));
                }
            }
        } catch (IOException | IllegalArgumentException | IndexOutOfBoundsException e) {
            throw new Refused("file", "This photo cannot be read. Please save it again as JPG, PNG or WebP.");
        }
        throw new Refused("file", "Please choose a photo: JPG, PNG or WebP.");
    }

    private static BufferedImage read(ImageReader reader, Object in, byte[] file, int largest) throws IOException {
        try {
            reader.setInput(in, true, true);
            int w = reader.getWidth(0);
            int h = reader.getHeight(0);
            if (Math.min(w, h) < SMALLEST) {
                throw new Refused("file", "This photo is too small: it needs at least 600 pixels on each side.");
            }
            if (largest < LARGEST && Math.max(w, h) > largest) {
                throw new Refused("file",
                        "This photo is too large: at most " + largest + " pixels on its longest side.");
            }
            if (Math.max(w, h) > LARGEST || (long) w * h > MOST_PIXELS) {
                throw new Refused("file", "This photo is too large: at most 60 million pixels.");
            }
            return upright(opaque(reader.read(0)), Exif.orientation(file));
        } finally {
            reader.dispose();
        }
    }

    /** The photo in this width. Halved step by step, so fine lines do not break. */
    static BufferedImage scaled(BufferedImage image, int width) {
        var now = image;
        while (now.getWidth() / 2 >= width) {
            now = drawn(now, now.getWidth() / 2, Math.max(1, now.getHeight() / 2), RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        }
        if (now.getWidth() == width) {
            return now;
        }
        int height = Math.max(1, Math.round(image.getHeight() * (width / (float) image.getWidth())));
        return drawn(now, width, height, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
    }

    /** The colour around the edge of the photo. */
    static String tone(BufferedImage image) {
        var small = drawn(scaled(image, 32), 32, 32, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        long r = 0, g = 0, b = 0, n = 0;
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                if (x > 0 && x < 31 && y > 0 && y < 31) {
                    continue;
                }
                int c = small.getRGB(x, y);
                r += c >> 16 & 255;
                g += c >> 8 & 255;
                b += c & 255;
                n++;
            }
        }
        return "#%02x%02x%02x".formatted(r / n, g / n, b / n);
    }

    static void writeWebp(BufferedImage image, Path file) throws IOException {
        var writer = ImageIO.getImageWritersByMIMEType("image/webp").next();
        try (var out = ImageIO.createImageOutputStream(file.toFile())) {
            var param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionType("Lossy");
            param.setCompressionQuality(0.82f);
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
    }

    private static BufferedImage opaque(BufferedImage image) {
        var out = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        var g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(image, 0, 0, null);
        g.dispose();
        return out;
    }

    private static BufferedImage drawn(BufferedImage image, int width, int height, Object interpolation) {
        var out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, interpolation);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.drawImage(image, 0, 0, width, height, null);
        g.dispose();
        return out;
    }

    /** A phone stores how it was held instead of turning the photo. */
    private static BufferedImage upright(BufferedImage image, int orientation) {
        if (orientation < 2 || orientation > 8) {
            return image;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        boolean turned = orientation >= 5;
        var t = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            default -> new AffineTransform(0, -1, 1, 0, 0, w);
        };
        var out = new BufferedImage(turned ? h : w, turned ? w : h, BufferedImage.TYPE_INT_RGB);
        return new AffineTransformOp(t, AffineTransformOp.TYPE_NEAREST_NEIGHBOR).filter(image, out);
    }
}
