package app.shop.messages;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Every text the shop sends to a phone, word for word, in one list. In India each one is registered as a template on
 * the DLT platform before it may be sent, and a text whose words differ from its template is stopped on its way.
 * "{shop}" is the name of the shop, which is part of the registered words; every other {slot} is what changes from text
 * to text, a "{#var#}" of the template, which carries at most 30 characters. A text keeps to the characters a phone
 * shows without Unicode, which would make it cost twice as much: amounts say "Rs.", and a longer value is cut short.
 * The email that goes with a text has the same words, with ₹ and nothing cut short.
 */
public enum SmsText {

    SIGN_IN_CODE("sign-in", "Sign-in code", "{code} is your {shop} sign-in code. It works for 10 minutes. Nobody from"
            + " {shop} will ever ask you for it."),
    ORDER_CODE("order", "Code to confirm an order", "{code} is your {shop} code to confirm your order. It works for 10"
            + " minutes. Nobody from {shop} will ever ask you for it."),
    ORDER_PLACED("order", "Order placed", "{shop}: order {order} is placed. It arrives by {day}. Please pay {amount} in"
            + " cash when it comes."),
    ORDER_PAID("order", "Order placed and paid", "{shop}: order {order} is placed and paid: {amount}. It arrives by"
            + " {day}, and there is nothing to pay when it comes."),
    ORDER_SHIPPED("order", "Order on its way", "{shop}: order {order} is on its way with {courier}, parcel number"
            + " {parcel}. Please pay {amount} in cash when it comes."),
    ORDER_SHIPPED_PAID("order", "Paid order on its way", "{shop}: order {order} is on its way with {courier}, parcel"
            + " number {parcel}. It is paid: there is nothing to pay when it comes."),
    ORDER_OUT("order", "Out for delivery", "{shop}: order {order} is out for delivery today. Please keep {amount} ready"
            + " in cash."),
    ORDER_OUT_PAID("order", "Paid order out for delivery", "{shop}: order {order} is out for delivery today. It is"
            + " paid: there is nothing to pay."),
    ORDER_DELIVERED("order", "Delivered", "{shop}: order {order} was delivered. Thank you for shopping with us!"),
    NOT_DELIVERED_REFUSED("order", "Not delivered: refused", "{shop}: order {order} was not delivered: the courier says"
            + " it was refused at the door. It comes back to us, and there is nothing to pay."),
    NOT_DELIVERED_AWAY("order", "Not delivered: nobody there", "{shop}: order {order} was not delivered: the courier says"
            + " nobody was there to take it. It comes back to us, and there is nothing to pay."),
    NOT_DELIVERED_ADDRESS("order", "Not delivered: address not found", "{shop}: order {order} was not delivered: the"
            + " courier could not find the address. It comes back to us, and there is nothing to pay."),
    NOT_DELIVERED("order", "Not delivered", "{shop}: order {order} could not be delivered. It comes back to us, and"
            + " there is nothing to pay."),
    NOT_DELIVERED_PAID("order", "Paid order not delivered", "{shop}: order {order} could not be delivered. The reason"
            + " is on the page of your order. It comes back to us, and the {amount} you paid goes back to how you paid,"
            + " within 5 to 7 working days."),
    CANCELLED_AS_ASKED("order", "Cancelled by the shopper", "{shop}: order {order} is cancelled, as you asked. There is"
            + " nothing to pay."),
    CANCELLED_AS_ASKED_PAID("order", "Paid order cancelled by the shopper", "{shop}: order {order} is cancelled, as"
            + " you asked. The {amount} you paid goes back to how you paid, within 5 to 7 working days."),
    CANCELLED_BY_US("order", "Cancelled by the shop", "{shop}: we are sorry, we had to cancel order {order}. The reason"
            + " is on the page of your order. There is nothing to pay."),
    CANCELLED_BY_US_PAID("order", "Paid order cancelled by the shop", "{shop}: we are sorry, we had to cancel order"
            + " {order}. The reason is on the page of your order. The {amount} you paid goes back to how you paid, within"
            + " 5 to 7 working days."),
    RETURN_ASKED("order", "Return asked for", "{shop}: we have your return of order {order}: {things}. We text you when"
            + " a courier comes to collect it. When it is back with us and checked, we send {amount} to your {account}."),
    RETURN_ASKED_ONLINE("order", "Return asked for, paid online", "{shop}: we have your return of order {order}:"
            + " {things}. We text you when a courier comes to collect it. When it is back with us and checked, {amount}"
            + " goes back to how you paid."),
    RETURN_STOPPED("order", "Return stopped", "{shop}: your return of order {order} is stopped, as you asked. You keep"
            + " the things."),
    RETURN_PICKUP("order", "Return collected", "{shop}: {courier} comes to collect your return of order {order}, parcel"
            + " number {parcel}. Please have the things ready in their box."),
    RETURN_BACK("order", "Return back with the shop", "{shop}: your return of order {order} is back with us and fine."
            + " We send {amount} to your {account} soon, and text you when it is sent."),
    RETURN_BACK_ONLINE("order", "Return back with the shop, paid online", "{shop}: your return of order {order} is back"
            + " with us and fine. We send {amount} back to how you paid, and text you when it is sent."),
    RETURN_REFUSED("order", "Return not taken", "{shop}: we are sorry, we cannot take back the things of order {order}."
            + " The reason is on the page of your order."),
    REFUND_SENT("order", "Money sent back", "{shop}: we sent {amount} to your {account} for your return of order"
            + " {order}. The bank's reference is {reference}."),
    REFUND_SENT_ONLINE("order", "Money sent back, paid online", "{shop}: we sent {amount} back to how you paid, for"
            + " your return of order {order}. Your bank shows it within 5 to 7 working days."),
    MONEY_BACK("order", "Payment sent back", "{shop}: we could not use your payment of {amount} for order {order}. It"
            + " goes back to how you paid, within 5 to 7 working days. The page of your order says why."),
    BACK_IN_STOCK("back-in-stock", "Back in stock", "Good news from {shop}: {thing} can be bought again. This is the one"
            + " message you asked for."),
    PRICE_DOWN("price-alert", "Price came down", "Good news from {shop}: {thing} costs {amount} now, without delivery."
            + " This is the one message you asked for."),
    COMPLAINT_MADE("complaint", "Complaint made", "{shop}: we have your complaint {complaint}. A person answers you"
            + " within 48 hours, and we resolve it by {day}. You find it, with what you wrote, in Help and contact."),
    COMPLAINT_ANSWERED("complaint", "Complaint answered", "{shop}: we answered your complaint {complaint}. You find our"
            + " answer in Help and contact, under Your complaints."),
    COMPLAINT_RESOLVED("complaint", "Complaint resolved", "{shop}: your complaint {complaint} is resolved. What we did is"
            + " in Help and contact, under Your complaints. Thank you for telling us.");

    /** The most characters a {#var#} of a registered template carries. */
    public static final int LONGEST_VALUE = 30;

    /** Where the words change. */
    private static final Pattern SLOT = Pattern.compile("\\{([a-z]+)\\}");

    /** What changes in a template, as the DLT platform writes it. */
    public static final String VARIABLE = "{#var#}";

    /** A made-up value for every slot, to show what a text looks like. */
    private static final Map<String, String> EXAMPLES = Map.ofEntries(
            Map.entry("code", "123456"),
            Map.entry("order", "123-456-789"),
            Map.entry("day", "Friday 4 December"),
            Map.entry("amount", "₹1,299"),
            Map.entry("courier", "Delhivery"),
            Map.entry("parcel", "1234567890123"),
            Map.entry("things", "2 things"),
            Map.entry("account", "UPI ID ab***@okbank"),
            Map.entry("reference", "412345678901"),
            Map.entry("thing", "Everyday shoes, Green, size 6,"),
            Map.entry("complaint", "C-123456"));

    private final String purpose;
    private final String title;
    private final String words;

    SmsText(String purpose, String title, String words) {
        this.purpose = purpose;
        this.title = title;
        this.words = words;
    }

    /** Why it is sent, as the outbox keeps it: "sign-in", "order", "back-in-stock", "price-alert" or "complaint". */
    public String purpose() {
        return purpose;
    }

    /** Its name for the owner, such as "Order placed". */
    public String title() {
        return title;
    }

    /** Its words, with {slots}. */
    public String words() {
        return words;
    }

    /** Whether it carries a code that proves a phone number. */
    public boolean code() {
        return slots().contains("code");
    }

    /** What changes in its words, in their order, without the name of the shop. */
    public List<String> slots() {
        var slots = new ArrayList<String>();
        var m = SLOT.matcher(words);
        while (m.find()) {
            if (!m.group(1).equals("shop") && !slots.contains(m.group(1))) {
                slots.add(m.group(1));
            }
        }
        return slots;
    }

    /** The words to register for a shop, with {#var#} where they change. */
    public String template(String shop) {
        return fill(word -> word.equals("shop") ? forSms(shop) : VARIABLE);
    }

    /** The text as a phone shows it, with made-up values. */
    public String example(String shop) {
        var values = new LinkedHashMap<String, String>();
        slots().forEach(slot -> values.put(slot, EXAMPLES.get(slot)));
        return new Filled(this, values).sms(shop);
    }

    /**
     * This text with what changes in it, given as names and values, such as with("order", "123-456-789", "day",
     * "Friday 4 December"). Amounts are given in ₹.
     */
    public Filled with(String... namesAndValues) {
        if (namesAndValues.length % 2 != 0) {
            throw new IllegalArgumentException("A value for every name, please");
        }
        var values = new LinkedHashMap<String, String>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            values.put(namesAndValues[i], namesAndValues[i + 1]);
        }
        if (!values.keySet().equals(new HashSet<>(slots()))) {
            throw new IllegalArgumentException(name() + " needs " + slots() + ", not " + values.keySet());
        }
        return new Filled(this, values);
    }

    /** A text of the list with what changes in it. */
    public record Filled(SmsText text, Map<String, String> values) {

        public Filled {
            values = Map.copyOf(values);
        }

        /** The words as a phone gets them. */
        public String sms(String shop) {
            return text.fill(slot -> slot.equals("shop") ? forSms(shop) : forSms(value(slot), LONGEST_VALUE));
        }

        /** The same words in an email: amounts in ₹, and nothing cut short. */
        public String email(String shop) {
            return text.fill(slot -> slot.equals("shop") ? shop : value(slot));
        }

        /** What changes in the words of the text, in their order, as the text has it. */
        public List<String> smsValues() {
            return text.slots().stream().map(slot -> forSms(value(slot), LONGEST_VALUE)).toList();
        }

        private String value(String slot) {
            var value = values.get(slot);
            if (value == null) {
                throw new IllegalStateException(text + " has no " + slot);
            }
            return value;
        }
    }

    private String fill(Function<String, String> value) {
        var m = SLOT.matcher(words);
        var out = new StringBuilder();
        while (m.find()) {
            m.appendReplacement(out, Matcher.quoteReplacement(value.apply(m.group(1))));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** The text of the list with this name, such as "ORDER_PLACED". */
    static Optional<SmsText> named(String name) {
        return Arrays.stream(values()).filter(text -> text.name().equals(name)).findFirst();
    }

    /**
     * Whether a text has the words it was registered with, as the DLT platform checks it on the way: the same words,
     * with at most 30 characters where the template has {#var#}.
     */
    static boolean fits(String registered, String text) {
        var regex = Arrays.stream(registered.split(Pattern.quote(VARIABLE), -1))
                .map(Pattern::quote)
                .collect(Collectors.joining(".{0," + LONGEST_VALUE + "}"));
        return text.matches(regex);
    }

    /** Words in the characters a phone shows without Unicode, on one line. */
    static String forSms(String words) {
        var s = words.replace("₹", "Rs. ").replace('‘', '\'').replace('’', '\'').replace('“', '"').replace('”', '"')
                .replace('–', '-').replace('—', '-').replace('`', '\'');
        s = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
        return s.replaceAll("[^\\x20-\\x7E]+", " ").strip().replaceAll(" {2,}", " ");
    }

    /** A value in a text: at most "longest" characters, with "..." where it is cut. */
    static String forSms(String value, int longest) {
        var s = forSms(value);
        return s.length() <= longest ? s : s.substring(0, longest - 3).stripTrailing() + "...";
    }
}
