package app.shop.local;

import app.shop.staff.WithoutPassword;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Opens the door "Sign in as the sample owner" of the admin website, only on a laptop. */
@Component
@Profile("local")
class SampleOwner implements WithoutPassword {}
