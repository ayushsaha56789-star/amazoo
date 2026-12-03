package app.shop.papers;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.jspecify.annotations.Nullable;

/**
 * A PDF being written, page by page, with two fonts: regular and bold. Places are in points from the bottom left of
 * the page, as PDF has them; 72 points are an inch.
 */
final class Sheet implements AutoCloseable {

    private final PDDocument doc = new PDDocument();
    private final PDRectangle size;
    private final Map<PDFont, Map<Integer, Boolean>> drawable = new HashMap<>();
    private @Nullable PDPageContentStream out;

    final PDFont regular;
    final PDFont bold;

    Sheet(PDRectangle size, byte[] regular, byte[] bold, String title, String author) throws IOException {
        this.size = size;
        this.regular = PDType0Font.load(doc, new ByteArrayInputStream(regular), true);
        this.bold = PDType0Font.load(doc, new ByteArrayInputStream(bold), true);
        var info = doc.getDocumentInformation();
        info.setTitle(title);
        info.setAuthor(author);
        info.setCreator(author);
    }

    float width() {
        return size.getWidth();
    }

    float height() {
        return size.getHeight();
    }

    int pages() {
        return doc.getNumberOfPages();
    }

    /** A new page; the one before it is finished. */
    void page() throws IOException {
        if (out != null) {
            out.close();
        }
        var page = new PDPage(size);
        doc.addPage(page);
        out = new PDPageContentStream(doc, page);
    }

    /** Goes back to a finished page, to write more on it, such as its number. */
    void again(int index) throws IOException {
        if (out != null) {
            out.close();
        }
        out = new PDPageContentStream(doc, doc.getPage(index), PDPageContentStream.AppendMode.APPEND, true, true);
    }

    /** The text as the font can draw it: line breaks and tabs as spaces, and each letter it does not have as "?". */
    String drawable(PDFont font, String text) {
        var known = drawable.computeIfAbsent(font, f -> new HashMap<>());
        var drawn = new StringBuilder(text.length());
        text.codePoints().forEach(c -> {
            if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
                drawn.append(' ');
                return;
            }
            if (Character.getType(c) == Character.CONTROL || Character.getType(c) == Character.FORMAT) {
                return;
            }
            boolean has = known.computeIfAbsent(c, k -> {
                try {
                    font.encode(Character.toString(k));
                    return true;
                } catch (IOException | IllegalArgumentException e) {
                    return false;
                }
            });
            if (has) {
                drawn.appendCodePoint(c);
            } else {
                drawn.append('?');
            }
        });
        return drawn.toString();
    }

    /** How wide the text is at this size. */
    float width(PDFont font, float points, String text) throws IOException {
        return font.getStringWidth(drawable(font, text)) / 1000 * points;
    }

    /** Writes the text with its start at x and its baseline at y. */
    void text(PDFont font, float points, float x, float y, String text) throws IOException {
        var shown = drawable(font, text);
        if (shown.isBlank()) {
            return;
        }
        var page = page(out);
        page.beginText();
        page.setFont(font, points);
        page.newLineAtOffset(x, y);
        page.showText(shown);
        page.endText();
    }

    /** Writes the text so that it ends at "right". */
    void right(PDFont font, float points, float right, float y, String text) throws IOException {
        text(font, points, right - width(font, points, text), y, text);
    }

    /** Writes the text in the middle between "left" and "right". */
    void centre(PDFont font, float points, float left, float right, float y, String text) throws IOException {
        text(font, points, left + (right - left - width(font, points, text)) / 2, y, text);
    }

    /**
     * The text in lines no wider than "most": broken between words, and inside a word only when it is wider than a
     * line alone. Line breaks in the text start a new line. Empty text is no line.
     */
    List<String> wrap(PDFont font, float points, String text, float most) throws IOException {
        var lines = new ArrayList<String>();
        for (var paragraph : text.split("\\R")) {
            var line = new StringBuilder();
            for (var word : paragraph.strip().split("\\s+")) {
                if (word.isEmpty()) {
                    continue;
                }
                var tried = line.isEmpty() ? word : line + " " + word;
                if (width(font, points, tried) <= most) {
                    line.setLength(0);
                    line.append(tried);
                    continue;
                }
                if (!line.isEmpty()) {
                    lines.add(line.toString());
                    line.setLength(0);
                }
                var rest = word;
                while (width(font, points, rest) > most && rest.length() > 1) {
                    int fit = rest.length() - 1;
                    while (fit > 1 && width(font, points, rest.substring(0, fit)) > most) {
                        fit--;
                    }
                    lines.add(rest.substring(0, fit));
                    rest = rest.substring(fit);
                }
                line.append(rest);
            }
            if (!line.isEmpty()) {
                lines.add(line.toString());
            }
        }
        return lines;
    }

    /** The colour of what is written or filled from now on: 0 is black, 1 white. */
    void ink(float grey) throws IOException {
        page(out).setNonStrokingColor(grey);
    }

    /** The colour of what is written or filled from now on, red, green and blue from 0 to 1. */
    void ink(float red, float green, float blue) throws IOException {
        page(out).setNonStrokingColor(red, green, blue);
    }

    /** A straight line, "thick" points wide, in this grey. */
    void line(float x1, float y1, float x2, float y2, float thick, float grey) throws IOException {
        var page = page(out);
        page.setStrokingColor(grey);
        page.setLineWidth(thick);
        page.moveTo(x1, y1);
        page.lineTo(x2, y2);
        page.stroke();
    }

    /** A filled box, its bottom left at x and y, in this grey; the ink is black again after it. */
    void fill(float x, float y, float w, float h, float grey) throws IOException {
        var page = page(out);
        page.setNonStrokingColor(grey);
        page.addRect(x, y, w, h);
        page.fill();
        page.setNonStrokingColor(0f);
    }

    /** The outline of a box, its bottom left at x and y. */
    void frame(float x, float y, float w, float h, float thick) throws IOException {
        var page = page(out);
        page.setStrokingColor(0f);
        page.setLineWidth(thick);
        page.addRect(x, y, w, h);
        page.stroke();
    }

    /** The finished PDF. */
    byte[] done() throws IOException {
        if (out != null) {
            out.close();
            out = null;
        }
        var bytes = new ByteArrayOutputStream();
        doc.save(bytes);
        return bytes.toByteArray();
    }

    @Override
    public void close() throws IOException {
        if (out != null) {
            out.close();
        }
        doc.close();
    }

    private static PDPageContentStream page(@Nullable PDPageContentStream out) {
        if (out == null) {
            throw new IllegalStateException("Start a page first");
        }
        return out;
    }
}
