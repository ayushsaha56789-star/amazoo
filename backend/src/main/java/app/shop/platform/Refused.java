package app.shop.platform;

/** A request we understood and cannot accept. The message says what happened and what to do, at the named field. */
public class Refused extends RuntimeException {

    private final String field;

    public Refused(String field, String message) {
        super(message);
        this.field = field;
    }

    public String field() {
        return field;
    }
}
