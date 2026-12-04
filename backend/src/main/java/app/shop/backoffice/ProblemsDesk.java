package app.shop.backoffice;

import java.time.Instant;
import java.util.List;

import app.shop.messages.Outbox;
import app.shop.messages.Sending;
import app.shop.staff.ActivityLog;
import app.shop.staff.Owners;
import app.shop.watch.Watch;
import app.shop.watch.Watch.Problem;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What went wrong on the server, for the owners: the problems that are open, and those dealt with lately. An owner marks
 * a problem dealt with, or asks for a test email; both are written to the log. Only the owners come here.
 */
@Service
@Transactional
class ProblemsDesk {

    /**
     * The Problems page: open problems, newest first, and those dealt with in the last 30 days. "owners" are the
     * addresses the emails about problems go to. "testInbox": this shop only shows its emails in its test inbox, and
     * "mails" are then the emails about problems of the last day to the owner who looks, newest first; "email": an email
     * service is set up on this server, so that the emails go out.
     */
    record ProblemList(List<Problem> open, List<Problem> done, List<String> owners, boolean testInbox, boolean email,
            List<ProblemMail> mails) {}

    /** An email about problems, as it reached the test inbox. */
    record ProblemMail(String subject, String body, Instant at) {}

    /** How many problems are open, for the overview. */
    record OpenProblems(int open) {}

    private final Watch watch;
    private final Owners owners;
    private final Outbox outbox;
    private final Sending sending;
    private final ActivityLog log;

    ProblemsDesk(Watch watch, Owners owners, Outbox outbox, Sending sending, ActivityLog log) {
        this.watch = watch;
        this.owners = owners;
        this.outbox = outbox;
        this.sending = sending;
        this.log = log;
    }

    /** The page, for the owner with this account. */
    @Transactional(readOnly = true)
    ProblemList list(long owner) {
        var testInbox = outbox.testInbox();
        var mails = testInbox
                ? owners.email(owner).map(email -> outbox.staffMailsTo(email, Watch.PURPOSE)).orElse(List.of()).stream()
                        .map(m -> new ProblemMail(m.subject(), m.body(), m.at())).toList()
                : List.<ProblemMail>of();
        return new ProblemList(watch.open(), watch.done(), owners.emails(), testInbox, sending.setup().email(), mails);
    }

    @Transactional(readOnly = true)
    OpenProblems open() {
        return new OpenProblems(watch.openCount());
    }

    /** Marks a problem dealt with; once only, however often it is asked. */
    Problem done(long id) {
        var marked = watch.markDone(id);
        marked.ifPresent(p -> log.write("problem", id, "Marked as dealt with: " + p.what() + " (" + p.place() + ")."));
        return marked.orElseGet(() -> watch.problem(id));
    }

    /** Emails the owners a test at once. */
    Problem test() {
        var test = watch.test();
        log.write("problem", test.id(), "Sent a test email about problems to the owners.");
        return test;
    }
}
