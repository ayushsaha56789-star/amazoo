package app.shop.staff;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;

/** A staff account as it stands in the database. The password is a hash, the secret of the app is locked. */
record Account(long id, String name, String email, @Nullable String password, byte @Nullable [] secret, boolean active,
        UUID stamp, Set<Role> roles, int spares, @Nullable Instant lastIn) {

    Person person() {
        return new Person(id, name, roles);
    }
}
