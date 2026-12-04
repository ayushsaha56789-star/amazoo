package app.shop.backoffice;

import app.shop.backoffice.ProblemsDesk.OpenProblems;
import app.shop.backoffice.ProblemsDesk.ProblemList;
import app.shop.staff.Person;
import app.shop.watch.Watch.Problem;

import io.swagger.v3.oas.annotations.Operation;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * What went wrong on the server: failures, requests that took too long, texts that wait, a disk almost full. The owners
 * hear of each by email, and see them all here. Only the owners come here.
 */
@RestController
@RequestMapping("/api/admin/problems")
class ProblemsController {

    private final ProblemsDesk desk;

    ProblemsController(ProblemsDesk desk) {
        this.desk = desk;
    }

    @GetMapping
    @Operation(operationId = "problems")
    ProblemList problems(@AuthenticationPrincipal Person person) {
        return desk.list(person.id());
    }

    /** How many problems are open, for the overview. */
    @GetMapping("/open")
    @Operation(operationId = "openProblems")
    OpenProblems open() {
        return desk.open();
    }

    /** Marks a problem dealt with: when it happens again after this, it opens again, and the owners hear of it. */
    @PostMapping("/{id}/done")
    @Operation(operationId = "problemDone")
    Problem done(@PathVariable long id) {
        return desk.done(id);
    }

    /** Emails the owners a test at once, to see that the emails about problems arrive. */
    @PostMapping("/test")
    @Operation(operationId = "testProblemEmail")
    Problem test() {
        return desk.test();
    }
}
