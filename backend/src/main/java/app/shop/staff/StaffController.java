package app.shop.staff;

import java.util.List;
import java.util.Set;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import app.shop.staff.SignIn.Invitation;
import app.shop.staff.SignIn.Me;
import app.shop.staff.SignIn.Phone;
import app.shop.staff.SignIn.Spares;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Signing in, one's own account, and for owners the accounts of the others and the log. */
@RestController
class StaffController {

    private static final String FILL_IN = "Please fill this in.";

    private final SignIn signIn;
    private final Team team;
    private final ActivityLog activity;

    record Password(@NotBlank(message = FILL_IN) String email, @NotBlank(message = FILL_IN) String password) {}

    record Code(@NotBlank(message = FILL_IN) String code) {}

    /** The password is needed for a new phone, not while setting up the first one. */
    record NewPhone(@Nullable String password) {}

    record First(@NotBlank(message = FILL_IN) String code, @NotBlank(message = FILL_IN) String name,
            @NotBlank(message = FILL_IN) String email, @NotBlank(message = FILL_IN) String password) {}

    record Token(@NotBlank(message = FILL_IN) String token) {}

    record Accept(@NotBlank(message = FILL_IN) String token, @NotBlank(message = FILL_IN) String password) {}

    record ChangePassword(@NotBlank(message = FILL_IN) String now, @NotBlank(message = FILL_IN) String next) {}

    record OnlyPassword(@NotBlank(message = FILL_IN) String password) {}

    record Invite(@NotBlank(message = FILL_IN) String name, @NotBlank(message = FILL_IN) String email,
            @NotNull(message = FILL_IN) Set<Role> roles) {}

    record Work(@NotBlank(message = FILL_IN) String name, @NotNull(message = FILL_IN) Set<Role> roles) {}

    record NewLink(boolean phone) {}

    StaffController(SignIn signIn, Team team, ActivityLog activity) {
        this.signIn = signIn;
        this.team = team;
        this.activity = activity;
    }

    /** Always answers, also to nobody: then the admin website shows the sign-in. */
    @GetMapping("/api/staff/me")
    Me me(HttpServletRequest request) {
        return signIn.me(request);
    }

    @PostMapping("/api/staff/sign-in")
    Me signIn(@Valid @RequestBody Password form, HttpServletRequest request, HttpServletResponse response) {
        return signIn.signIn(form.email(), form.password(), request, response);
    }

    @PostMapping("/api/staff/code")
    Me code(@Valid @RequestBody Code form, HttpServletRequest request, HttpServletResponse response) {
        return signIn.code(form.code(), request, response);
    }

    @PostMapping("/api/staff/phone")
    Phone phone(@RequestBody NewPhone form, HttpServletRequest request) {
        return signIn.phone(form.password(), request);
    }

    @PostMapping("/api/staff/phone/confirm")
    Spares confirm(@Valid @RequestBody Code form, HttpServletRequest request, HttpServletResponse response) {
        return signIn.confirm(form.code(), request, response);
    }

    @PostMapping("/api/staff/first")
    Me first(@Valid @RequestBody First form, HttpServletRequest request, HttpServletResponse response) {
        return signIn.first(form.code(), form.name(), form.email(), form.password(), request, response);
    }

    @PostMapping("/api/staff/invitation")
    Invitation invitation(@Valid @RequestBody Token form) {
        return signIn.invitation(form.token());
    }

    @PostMapping("/api/staff/invitation/accept")
    Me accept(@Valid @RequestBody Accept form, HttpServletRequest request, HttpServletResponse response) {
        return signIn.accept(form.token(), form.password(), request, response);
    }

    @PostMapping("/api/staff/sample")
    Me sample(HttpServletRequest request, HttpServletResponse response) {
        return signIn.sample(request, response);
    }

    @PostMapping("/api/staff/sign-out")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void signOut(HttpServletRequest request, HttpServletResponse response) {
        signIn.signOut(request, response);
    }

    @PostMapping("/api/staff/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void password(@AuthenticationPrincipal Person person, @Valid @RequestBody ChangePassword form,
            HttpServletRequest request, HttpServletResponse response) {
        signIn.password(person, form.now(), form.next(), request, response);
    }

    @PostMapping("/api/staff/spares")
    Spares spares(@AuthenticationPrincipal Person person, @Valid @RequestBody OnlyPassword form) {
        return signIn.spares(person, form.password());
    }

    @GetMapping("/api/admin/staff")
    Team.View staff() {
        return team.view();
    }

    @PostMapping("/api/admin/staff")
    Team.Link invite(@Valid @RequestBody Invite form) {
        return team.invite(form.name(), form.email(), form.roles());
    }

    @PutMapping("/api/admin/staff/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void change(@AuthenticationPrincipal Person person, @PathVariable long id, @Valid @RequestBody Work form) {
        team.change(person, id, form.name(), form.roles());
    }

    @PostMapping("/api/admin/staff/{id}/off")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void off(@AuthenticationPrincipal Person person, @PathVariable long id) {
        team.active(person, id, false);
    }

    @PostMapping("/api/admin/staff/{id}/on")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void on(@AuthenticationPrincipal Person person, @PathVariable long id) {
        team.active(person, id, true);
    }

    @PostMapping("/api/admin/staff/{id}/link")
    Team.Link link(@PathVariable long id, @RequestBody NewLink form) {
        return team.link(id, form.phone());
    }

    /** The newest first, 50 at a time. "before" is the id of the last entry already shown. */
    @GetMapping("/api/admin/log")
    List<ActivityLog.LogEntry> log(@RequestParam(required = false) @Nullable Long staff,
            @RequestParam(required = false) @Nullable String subject, @RequestParam(required = false) @Nullable Long id,
            @RequestParam(required = false) @Nullable Long before) {
        return activity.read(staff, subject, id, before);
    }
}
