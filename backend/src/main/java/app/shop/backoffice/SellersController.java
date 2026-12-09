package app.shop.backoffice;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;

import app.shop.customer.Phone;
import app.shop.platform.NotFound;
import app.shop.sellers.Sellers;
import app.shop.sellers.Sellers.Seller;
import app.shop.staff.SellerAccounts;

import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * For owners only: the applications of sellers, with their PAN, GSTIN and bank details. Approving one makes the
 * seller's account on this website, with the work of a seller only, and a link to it, shown here once and emailed to
 * the seller; refusing one, or stopping a seller, needs a reason, which the seller reads.
 */
@RestController
@RequestMapping("/api/admin/sellers")
class SellersController {

    /** The address of this website, as the browser of the owner says it, for the link in the email. */
    private static final Pattern SITE = Pattern.compile("https?://[a-z0-9.-]+(:[0-9]{1,5})?");

    /** One application of the list. */
    record SellerRow(long id, String shownName, String businessName, String contactName, String state,
            Sellers.SellerStatus status, Instant appliedAt, @Nullable Instant decidedAt) {}

    /** The applications with the status asked for, or all, newest first; and how many wait for an answer. */
    record SellerList(List<SellerRow> rows, int waiting) {}

    /**
     * The seller's account on this website: "waiting" until a password is chosen, "link" while a link is open,
     * "active" until the seller is stopped.
     */
    record SellerLogin(boolean active, boolean waiting, boolean link, @Nullable Instant lastIn) {}

    /**
     * One application with every detail but the whole account number: "bankLast4" are its last 4 digits. "others" are
     * the other applications of the same mobile number, PAN or GSTIN. "selling" says whether the seller's products may
     * be sold: not before the owner sets the commission.
     */
    record SellerFile(long id, Sellers.SellerStatus status, @Nullable String reason, String shownName, String businessName,
            String contactName, String mobile, String email, String pan, String gstin, String address, String town,
            String state, String pin, String holder, String bankLast4, String ifsc, Instant appliedAt,
            @Nullable Instant decidedAt, @Nullable Instant stoppedAt, @Nullable SellerLogin login, boolean selling,
            List<SellerRow> others) {}

    /** Why an application is refused, or a seller stopped. The seller reads it. */
    record SellerReason(@Nullable String reason) {}

    /** The link of the seller's account, for /invitation#token: shown this one time. "emailed" when it went by email. */
    record SellerApproved(SellerFile seller, String token, boolean emailed) {}

    private final Sellers sellers;
    private final SellerAccounts accounts;

    SellersController(Sellers sellers, SellerAccounts accounts) {
        this.sellers = sellers;
        this.accounts = accounts;
    }

    @GetMapping
    SellerList list(@RequestParam(required = false) Sellers.@Nullable SellerStatus status) {
        return new SellerList(sellers.list(status).stream().map(SellersController::row).toList(),
                sellers.waiting());
    }

    @GetMapping("/{id}")
    SellerFile seller(@PathVariable long id) {
        return file(sellers.find(id).orElseThrow(() -> new NotFound("There is no such application.")));
    }

    @PostMapping("/{id}/approve")
    SellerApproved approve(@PathVariable long id, @RequestHeader(value = "Origin", required = false) @Nullable String origin) {
        var invited = sellers.approve(id, site(origin));
        return new SellerApproved(file(invited.seller()), invited.token(), invited.emailed());
    }

    /** A new link, for an invitation that ran out, a forgotten password or a lost phone. */
    @PostMapping("/{id}/link")
    SellerApproved link(@PathVariable long id, @RequestHeader(value = "Origin", required = false) @Nullable String origin) {
        var invited = sellers.link(id, site(origin));
        return new SellerApproved(file(invited.seller()), invited.token(), invited.emailed());
    }

    @PostMapping("/{id}/refuse")
    SellerFile refuse(@PathVariable long id, @RequestBody SellerReason form) {
        return file(sellers.refuse(id, form.reason()));
    }

    @PostMapping("/{id}/stop")
    SellerFile stop(@PathVariable long id, @RequestBody SellerReason form) {
        return file(sellers.stop(id, form.reason()));
    }

    private SellerFile file(Seller s) {
        var account = s.account();
        var login = account == null ? null : accounts.state(account)
                .map(a -> new SellerLogin(a.active(), a.waiting(), a.link(), a.lastIn())).orElse(null);
        return new SellerFile(s.id(), s.status(), s.reason(), s.shownName(), s.businessName(), s.contactName(),
                new Phone(s.mobile()).shown(), s.email(), s.pan(), s.gstin(), s.address(), s.town(), s.state(), s.pin(),
                s.holder(), s.bankLast4(), s.ifsc(), s.createdAt(), s.decidedAt(), s.stoppedAt(), login,
                s.sellerId() != null && sellers.sells(s.sellerId()), sellers.others(s).stream().map(SellersController::row).toList());
    }

    private static SellerRow row(Seller s) {
        return new SellerRow(s.id(), s.shownName(), s.businessName(), s.contactName(), s.state(), s.status(),
                s.createdAt(), s.decidedAt());
    }

    private static @Nullable String site(@Nullable String origin) {
        return origin != null && SITE.matcher(origin).matches() ? origin : null;
    }
}
