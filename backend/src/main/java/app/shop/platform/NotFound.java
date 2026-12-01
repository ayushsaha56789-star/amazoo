package app.shop.platform;

/** Something a person asked for does not exist (any more). The message is shown to them. */
public class NotFound extends RuntimeException {

    public NotFound(String message) {
        super(message);
    }
}
