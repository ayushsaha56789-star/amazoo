package app.shop;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

/** Fails when one part of the shop reaches into the inside of another part, or when two parts need each other. */
class ModulesTests {

    @Test
    void partsKeepToTheirDoors() {
        ApplicationModules.of(ShopApplication.class).verify();
    }
}
