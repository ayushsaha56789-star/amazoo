package app.shop.sellers;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import app.shop.delivery.Delivery;
import app.shop.orders.Returns;
import app.shop.platform.NotFound;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.ActivityLog;
import app.shop.staff.ActivityLog.Change;

import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the shop pays other sellers, and what it keeps (phase 9). Once the days to send a thing back are over, and no
 * return of its order is under way, what a seller sold is theirs: what the shopper paid for it, coupon taken off, for
 * what they kept. The shop keeps its commission (the department's own, or the one of the Shop details page), the GST on
 * it once the shop has a GSTIN, the TCS (GST section 52) and the TDS (Income Tax section 194-O), and pays the rest. No
 * rate is in the code: each is empty until the owner writes it, as the accountant confirms it, and no payout is made
 * before the TCS and TDS rates are written. Each thing of an order is paid once.
 */
@Service
public class Payouts {

    static final String RATES_FIRST = "Please write the TCS and TDS rates first, as the accountant confirms them.";
    static final String COMMISSION_FIRST = "Please set the commission first, on the Shop details page.";
    static final String RATE = "Please write a percent from 0 to 99.99, with at most 2 digits after the point.";
    static final String REFERENCE = "Please write the bank's number for the payment (UTR): 6 to 35 letters and digits.";
    static final String ALREADY_PAID = "This payout was already paid.";
    static final String NOT_FOUND = "There is no such payout.";

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final String TCS = "marketplace.tcs";
    private static final String TDS = "marketplace.tds";
    private static final String GST = "marketplace.commission-gst";

    /**
     * The rates the payouts use, each empty until the owner writes it: the commission of the Shop details page, the
     * TCS and TDS rates, the GST on the commission, and the departments, each with its own commission or none.
     */
    public record PayoutRates(@Nullable BigDecimal commission, @Nullable BigDecimal tcs, @Nullable BigDecimal tds,
            @Nullable BigDecimal commissionGst, List<DepartmentCommission> departments) {}

    public record DepartmentCommission(long id, String name, @Nullable BigDecimal percent) {}

    /** A thing of an order that is now the seller's, with what is paid for it. */
    public record PayoutLine(String order, String name, String colour, String size, String sku, int quantity,
            BigDecimal sold, BigDecimal taxable, @Nullable BigDecimal percent, @Nullable BigDecimal commission) {}

    /** What a payout to a seller would be today: their things that are due, and what they come to. */
    public record PayoutDue(long seller, String name, List<PayoutLine> lines, BigDecimal sales) {}

    /** A payout as the lists show it. */
    public record PayoutRow(long id, String number, long seller, String sellerName, BigDecimal sales, BigDecimal amount,
            String status, Instant madeAt, @Nullable Instant paidAt, @Nullable String reference) {}

    /**
     * The statement of a payout, which is also the shop's invoice for its commission: the shop and the seller as they
     * were named on that day, the things, the sums with their rates, and the bank account by its last 4 digits.
     */
    public record PayoutStatement(PayoutRow payout, String shopName, String shopAddress, String shopGstin,
            String business, String sellerGstin, String sellerAddress, String holder, String bankLast4, String ifsc,
            List<PayoutLine> lines, BigDecimal taxable, BigDecimal commission, @Nullable BigDecimal gstRate,
            BigDecimal commissionGst, BigDecimal tcsRate, BigDecimal tcs, BigDecimal tdsRate, BigDecimal tds) {}

    /** Where the money of a payout that is due goes: the whole account number, for who looks after the money. */
    public record PayoutBank(String holder, String account, String ifsc) {}

    private final JdbcClient jdbc;
    private final Settings settings;
    private final ActivityLog log;
    private final BankNumbers banks;
    private final Clock clock;

    Payouts(JdbcClient jdbc, Settings settings, ActivityLog log, BankNumbers banks, Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.log = log;
        this.banks = banks;
        this.clock = clock;
    }

    public PayoutRates rates() {
        var values = new LinkedHashMap<String, String>();
        jdbc.sql("select key, value from shop_setting where key in (:keys)")
                .param("keys", List.of(TCS, TDS, GST))
                .query((rs, n) -> values.put(rs.getString("key"), rs.getString("value")))
                .list();
        var departments = jdbc.sql("""
                select c.id, c.name, d.percent from category c left join department_commission d on d.category_id = c.id
                order by c.position, c.name
                """)
                .query((rs, n) -> new DepartmentCommission(rs.getLong("id"), rs.getString("name"),
                        rs.getBigDecimal("percent")))
                .list();
        return new PayoutRates(settings.commission().orElse(null), percent(values.get(TCS)), percent(values.get(TDS)),
                percent(values.get(GST)), departments);
    }

    /** Changes the TCS and TDS rates and the GST on the commission; empty takes one away. */
    @Transactional
    public PayoutRates changeRates(@Nullable BigDecimal tcs, @Nullable BigDecimal tds,
            @Nullable BigDecimal commissionGst) {
        check("tcs", tcs);
        check("tds", tds);
        check("commissionGst", commissionGst);
        var before = rates();
        var changes = new ArrayList<Change>();
        var changed = new LinkedHashMap<String, String>();
        differ(changes, changed, "TCS rate", TCS, before.tcs(), tcs);
        differ(changes, changed, "TDS rate", TDS, before.tds(), tds);
        differ(changes, changed, "GST on the commission", GST, before.commissionGst(), commissionGst);
        if (!changed.isEmpty()) {
            settings.change(changed);
            log.write("shop", 0, "Changed the rates of the payouts to sellers.", changes);
        }
        return rates();
    }

    /** Gives a department a commission of its own; empty gives it the commission of the Shop details page again. */
    @Transactional
    public PayoutRates changeDepartment(long department, @Nullable BigDecimal percent) {
        check("percent", percent);
        var name = jdbc.sql("select name from category where id = :id").param("id", department)
                .query(String.class).optional().orElseThrow(() -> new NotFound("There is no such department."));
        var was = jdbc.sql("select percent from department_commission where category_id = :id")
                .param("id", department).query(BigDecimal.class).optional().orElse(null);
        if (same(was, percent)) {
            return rates();
        }
        if (percent == null) {
            jdbc.sql("delete from department_commission where category_id = :id").param("id", department).update();
        } else {
            jdbc.sql("""
                    insert into department_commission (category_id, percent, changed_at) values (:id, :percent, :now)
                    on conflict (category_id) do update set percent = excluded.percent, changed_at = excluded.changed_at
                    """)
                    .param("id", department).param("percent", percent).param("now", now()).update();
        }
        log.write("department", department, "Changed the commission of the department " + name + ".",
                List.of(new Change("Commission", shown(was), shown(percent))));
        return rates();
    }

    /** What each seller would be paid today, the seller with the oldest thing first; nothing is written. */
    public List<PayoutDue> due() {
        var commission = settings.commission().orElse(null);
        var bySeller = new LinkedHashMap<Long, List<PayoutLine>>();
        var names = new LinkedHashMap<Long, String>();
        for (var t : dueThings(commission)) {
            bySeller.computeIfAbsent(t.seller(), k -> new ArrayList<>()).add(t.line());
            names.put(t.seller(), t.sellerName());
        }
        var due = new ArrayList<PayoutDue>();
        bySeller.forEach((seller, lines) -> due.add(new PayoutDue(seller, names.get(seller), lines,
                lines.stream().map(PayoutLine::sold).reduce(BigDecimal.ZERO, BigDecimal::add))));
        return due;
    }

    /**
     * Makes the payouts of every seller who has something due, as "due", with the rates of today, and writes them in
     * the log. Two people pressing at once make them once.
     */
    @Transactional
    public List<PayoutRow> make(long by) {
        jdbc.sql("select 1 from pg_advisory_xact_lock(4601)").query(Integer.class).single();
        var rates = rates();
        if (rates.tcs() == null || rates.tds() == null) {
            throw new Refused("rates", RATES_FIRST);
        }
        if (rates.commission() == null) {
            throw new Refused("rates", COMMISSION_FIRST);
        }
        var shop = settings.seller();
        var gstRate = shop.gstin().isEmpty() ? null : rates.commissionGst();
        if (!shop.gstin().isEmpty() && gstRate == null) {
            throw new Refused("rates", "The shop has a GSTIN: please write the GST on the commission first, as the"
                    + " accountant confirms it.");
        }
        var made = new ArrayList<PayoutRow>();
        var things = new LinkedHashMap<Long, List<Thing>>();
        for (var t : dueThings(rates.commission())) {
            things.computeIfAbsent(t.seller(), k -> new ArrayList<>()).add(t);
        }
        for (var entry : things.entrySet()) {
            var lines = entry.getValue();
            var sales = sum(lines.stream().map(t -> t.line().sold()).toList());
            var taxable = sum(lines.stream().map(t -> t.line().taxable()).toList());
            var commission = sum(lines.stream().map(t -> t.line().commission()).toList());
            var commissionGst = gstRate == null ? BigDecimal.ZERO.setScale(2) : share(commission, gstRate);
            var tcs = share(taxable, rates.tcs());
            var tds = share(taxable, rates.tds());
            var amount = sales.subtract(commission).subtract(commissionGst).subtract(tcs).subtract(tds);
            if (amount.signum() <= 0) {
                continue; // nothing to pay yet: it waits for more
            }
            var now = clock.instant();
            var year = year(now);
            int serial = jdbc.sql("""
                    insert into payout_year (year, last) values (:year, 1)
                    on conflict (year) do update set last = payout_year.last + 1
                    returning last
                    """).param("year", year).query(Integer.class).single();
            var number = settings.invoicePrefix() + "C/" + year + "/" + String.format(Locale.ROOT, "%05d", serial);
            long id = jdbc.sql("""
                    insert into payout (seller_id, number, year, serial, sales, taxable, commission, commission_gst,
                      gst_rate, tcs_rate, tcs, tds_rate, tds, amount, shop_name, shop_address, shop_gstin, made_by,
                      made_at)
                    values (:seller, :number, :year, :serial, :sales, :taxable, :commission, :commissionGst, :gstRate,
                      :tcsRate, :tcs, :tdsRate, :tds, :amount, :shopName, :shopAddress, :shopGstin, :by, :now)
                    returning id
                    """)
                    .param("seller", entry.getKey()).param("number", number).param("year", year)
                    .param("serial", serial).param("sales", sales).param("taxable", taxable)
                    .param("commission", commission).param("commissionGst", commissionGst)
                    .param("gstRate", gstRate, Types.NUMERIC).param("tcsRate", rates.tcs()).param("tcs", tcs)
                    .param("tdsRate", rates.tds()).param("tds", tds).param("amount", amount)
                    .param("shopName", shop.legalName().isEmpty() ? settings.shopName() : shop.legalName())
                    .param("shopAddress", shop.address()).param("shopGstin", shop.gstin())
                    .param("by", by)
                    .param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                    .query(Long.class).single();
            for (var t : lines) {
                var l = t.line();
                jdbc.sql("""
                        insert into payout_line (payout_id, order_id, position, quantity, sold, taxable, percent,
                          commission)
                        values (:payout, :order, :position, :quantity, :sold, :taxable, :percent, :commission)
                        """)
                        .param("payout", id).param("order", t.orderId()).param("position", t.position())
                        .param("quantity", l.quantity()).param("sold", l.sold()).param("taxable", l.taxable())
                        .param("percent", l.percent()).param("commission", l.commission())
                        .update();
            }
            log.write("payout", id, "Made the payout " + number + " to " + t0(lines).sellerName() + ".",
                    List.of(new Change("To pay", "", "₹" + amount.toPlainString())));
            made.add(row(id));
        }
        return made;
    }

    /** Somebody who looks after the money paid it into the seller's account, with the bank's number for it. */
    @Transactional
    public PayoutRow paid(long id, @Nullable String reference, long by) {
        var ref = reference == null ? "" : reference.strip().toUpperCase(Locale.ROOT);
        if (!ref.matches("[A-Z0-9]{6,35}")) {
            throw new Refused("reference", REFERENCE);
        }
        var row = row(id);
        if (!row.status().equals("due")) {
            throw new Refused("reference", ALREADY_PAID);
        }
        if (jdbc.sql("select exists (select 1 from payout where reference = :ref)").param("ref", ref)
                .query(Boolean.class).single()) {
            throw new Refused("reference", "Another payout was paid with this number already.");
        }
        jdbc.sql("""
                update payout set status = 'paid', paid_at = :now, paid_by = :by, reference = :ref
                where id = :id and status = 'due'
                """)
                .param("now", now()).param("by", by)
                .param("ref", ref).param("id", id).update();
        log.write("payout", id, "Paid the payout " + row.number() + " to " + row.sellerName() + ".",
                List.of(new Change("Bank's number", "", ref)));
        return row(id);
    }

    /** The payouts, the newest first: of one seller, or of all when "seller" is empty; 200 at most. */
    public List<PayoutRow> list(@Nullable Long seller) {
        return jdbc.sql(ROW + """
                where cast(:seller as bigint) is null or p.seller_id = :seller
                order by p.made_at desc, p.id desc limit 200
                """)
                .param("seller", seller, Types.BIGINT)
                .query((rs, n) -> row(rs))
                .list();
    }

    /** The statement of a payout; of the seller's own only, when "seller" is given. */
    public PayoutStatement statement(long id, @Nullable Long seller) {
        var row = row(id);
        if (seller != null && row.seller() != seller) {
            throw new NotFound(NOT_FOUND);
        }
        var lines = jdbc.sql("""
                select o.number, i.name, i.colour, i.size, i.sku, l.quantity, l.sold, l.taxable, l.percent, l.commission
                from payout_line l
                join order_item i on i.order_id = l.order_id and i.position = l.position
                join orders o on o.id = l.order_id
                where l.payout_id = :id order by o.number, l.position
                """)
                .param("id", id)
                .query((rs, n) -> new PayoutLine(shownNumber(rs.getLong("number")), rs.getString("name"),
                        rs.getString("colour"), rs.getString("size"), rs.getString("sku"), rs.getInt("quantity"),
                        rs.getBigDecimal("sold"), rs.getBigDecimal("taxable"), rs.getBigDecimal("percent"),
                        rs.getBigDecimal("commission")))
                .list();
        return jdbc.sql("""
                select p.shop_name, p.shop_address, p.shop_gstin, a.business_name, a.gstin,
                  a.address || ', ' || a.town || ', ' || a.state || ' ' || a.pin as seller_address, a.holder,
                  a.bank_last4, a.ifsc, p.taxable, p.commission, p.gst_rate, p.commission_gst, p.tcs_rate, p.tcs,
                  p.tds_rate, p.tds
                from payout p join seller_application a on a.seller_id = p.seller_id
                where p.id = :id
                """)
                .param("id", id)
                .query((rs, n) -> new PayoutStatement(row, rs.getString("shop_name"), rs.getString("shop_address"),
                        rs.getString("shop_gstin"), rs.getString("business_name"), rs.getString("gstin"),
                        rs.getString("seller_address"), rs.getString("holder"), rs.getString("bank_last4"),
                        rs.getString("ifsc"), lines, rs.getBigDecimal("taxable"), rs.getBigDecimal("commission"),
                        rs.getBigDecimal("gst_rate"), rs.getBigDecimal("commission_gst"), rs.getBigDecimal("tcs_rate"),
                        rs.getBigDecimal("tcs"), rs.getBigDecimal("tds_rate"), rs.getBigDecimal("tds")))
                .single();
    }

    /** The whole account number of a payout that is due, to pay it; written in the log. Once paid, it is not shown. */
    public PayoutBank bank(long id) {
        var row = row(id);
        if (!row.status().equals("due")) {
            throw new Refused("reference", ALREADY_PAID);
        }
        var account = jdbc.sql("select holder, bank_account, ifsc from seller_application where seller_id = :seller")
                .param("seller", row.seller())
                .query((rs, n) -> new PayoutBank(rs.getString("holder"), banks.open(rs.getBytes("bank_account")),
                        rs.getString("ifsc")))
                .single();
        log.write("payout", id, "Looked at the bank account of " + row.sellerName() + " to pay " + row.number() + ".");
        return account;
    }

    /** The seller of an account on the admin website, approved or stopped: a stopped seller is still paid. */
    public Optional<Long> sellerOfAccount(long account) {
        return jdbc.sql("""
                select seller_id from seller_application where account_id = :account and seller_id is not null
                order by id desc limit 1
                """)
                .param("account", account).query(Long.class).optional();
    }

    private static final String ROW = """
            select p.id, p.number, p.seller_id, s.name, p.sales, p.amount, p.status, p.made_at, p.paid_at, p.reference
            from payout p join seller s on s.id = p.seller_id
            """;

    private PayoutRow row(long id) {
        return jdbc.sql(ROW + " where p.id = :id").param("id", id).query((rs, n) -> row(rs)).optional()
                .orElseThrow(() -> new NotFound(NOT_FOUND));
    }

    private static PayoutRow row(java.sql.ResultSet rs) throws java.sql.SQLException {
        var paid = rs.getObject("paid_at", OffsetDateTime.class);
        return new PayoutRow(rs.getLong("id"), rs.getString("number"), rs.getLong("seller_id"), rs.getString("name"),
                rs.getBigDecimal("sales"), rs.getBigDecimal("amount"), rs.getString("status"),
                rs.getObject("made_at", OffsetDateTime.class).toInstant(), paid == null ? null : paid.toInstant(),
                rs.getString("reference"));
    }

    private record Thing(long seller, String sellerName, long orderId, int position, PayoutLine line) {}

    /**
     * The things that are now their sellers': of a delivered order, the days to send them back over (as the returns
     * count them), no return of the order under way, not paid yet, and kept, at least one of them.
     */
    private List<Thing> dueThings(@Nullable BigDecimal commission) {
        var today = LocalDate.now(clock.withZone(Delivery.INDIA));
        return jdbc.sql("""
                with delivered as (
                  select o.id, o.number, max(h.at) as at
                  from orders o join order_status_history h on h.order_id = o.id and h.status = 'delivered'
                  where o.status = 'delivered'
                  group by o.id
                ), back as (
                  select r.order_id, ri.position, sum(ri.quantity) as quantity
                  from return_request r join return_item ri on ri.return_id = r.id
                  where r.status = 'refunded'
                  group by r.order_id, ri.position
                )
                select p.seller_id, s.name as seller_name, i.order_id, i.position, d.number, i.name, i.colour, i.size,
                  i.sku, i.quantity, i.quantity - coalesce(b.quantity, 0) as kept, i.price, i.discount, i.gst_rate,
                  coalesce(dc.percent, cast(:commission as numeric)) as percent
                from delivered d
                join order_item i on i.order_id = d.id
                join product_variant v on v.id = i.variant_id
                join product p on p.id = v.product_id
                join seller s on s.id = p.seller_id
                left join department_commission dc on dc.category_id = p.category_id
                left join back b on b.order_id = i.order_id and b.position = i.position
                where p.seller_id <> (select min(id) from seller)
                  and cast(d.at at time zone 'Asia/Kolkata' as date) + greatest(:days, i.return_days) < :today
                  and not exists (select 1 from return_request r where r.order_id = d.id
                                  and r.status in ('asked', 'collecting', 'received'))
                  and not exists (select 1 from payout_line l where l.order_id = i.order_id and l.position = i.position)
                  and i.quantity - coalesce(b.quantity, 0) > 0
                order by p.seller_id, d.at, i.order_id, i.position
                """)
                .param("commission", commission, Types.NUMERIC)
                .param("days", Returns.DAYS)
                .param("today", today)
                .query((rs, n) -> {
                    int quantity = rs.getInt("quantity");
                    int kept = rs.getInt("kept");
                    var paid = rs.getBigDecimal("price").multiply(BigDecimal.valueOf(quantity))
                            .subtract(rs.getBigDecimal("discount"));
                    var sold = paid.multiply(BigDecimal.valueOf(kept))
                            .divide(BigDecimal.valueOf(quantity), 2, RoundingMode.HALF_UP);
                    var gst = rs.getBigDecimal("gst_rate");
                    var taxable = gst == null ? sold
                            : sold.multiply(HUNDRED).divide(HUNDRED.add(gst), 2, RoundingMode.HALF_UP);
                    var percent = rs.getBigDecimal("percent");
                    var line = new PayoutLine(shownNumber(rs.getLong("number")), rs.getString("name"),
                            rs.getString("colour"), rs.getString("size"), rs.getString("sku"), kept, sold, taxable,
                            percent, percent == null ? null : share(sold, percent));
                    return new Thing(rs.getLong("seller_id"), rs.getString("seller_name"), rs.getLong("order_id"),
                            rs.getInt("position"), line);
                })
                .list();
    }

    private static Thing t0(List<Thing> things) {
        return things.getFirst();
    }

    /** The order number as shoppers read it: 495-061-690. */
    private static String shownNumber(long number) {
        var digits = Long.toString(number);
        return digits.substring(0, 3) + "-" + digits.substring(3, 6) + "-" + digits.substring(6);
    }

    /** The percent of an amount, to the paisa. */
    private static BigDecimal share(BigDecimal amount, BigDecimal percent) {
        return amount.multiply(percent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal sum(List<BigDecimal> amounts) {
        return amounts.stream().reduce(BigDecimal.ZERO.setScale(2), BigDecimal::add);
    }

    /** "26-27" from April 2026 to March 2027, as the invoices count the financial year. */
    private static String year(Instant at) {
        var day = LocalDate.ofInstant(at, Delivery.INDIA);
        int start = day.getMonthValue() >= 4 ? day.getYear() : day.getYear() - 1;
        return String.format(Locale.ROOT, "%02d-%02d", start % 100, (start + 1) % 100);
    }

    private static void check(String field, @Nullable BigDecimal percent) {
        if (percent != null && (percent.signum() < 0 || percent.compareTo(HUNDRED) >= 0
                || percent.stripTrailingZeros().scale() > 2)) {
            throw new Refused(field, RATE);
        }
    }

    private static @Nullable BigDecimal percent(@Nullable String value) {
        return value == null || value.isBlank() ? null : new BigDecimal(value.strip());
    }

    private static boolean same(@Nullable BigDecimal a, @Nullable BigDecimal b) {
        return a == null ? b == null : b != null && a.compareTo(b) == 0;
    }

    private static String shown(@Nullable BigDecimal percent) {
        return percent == null ? "" : percent.stripTrailingZeros().toPlainString() + "%";
    }

    private static void differ(List<Change> changes, Map<String, String> changed, String what, String key,
            @Nullable BigDecimal before, @Nullable BigDecimal after) {
        if (!same(before, after)) {
            changes.add(new Change(what, shown(before), shown(after)));
            changed.put(key, after == null ? "" : after.stripTrailingZeros().toPlainString());
        }
    }

    private OffsetDateTime now() {
        return OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
