package app.shop.staff;

import java.util.Optional;
import java.util.Set;

import org.springframework.security.core.context.SecurityContextHolder;

/** Somebody who has signed in to the admin website. */
public record Person(long id, String name, Set<Role> roles) {

    public boolean may(Role role) {
        return roles.contains(Role.OWNER) || roles.contains(role);
    }

    /** Who asked for what is being done right now. Nobody, when the server does it by itself. */
    static Optional<Person> now() {
        var who = SecurityContextHolder.getContext().getAuthentication();
        return who != null && who.getPrincipal() instanceof Person p ? Optional.of(p) : Optional.empty();
    }
}
