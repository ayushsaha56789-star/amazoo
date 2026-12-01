package app.shop.local;

import java.io.IOException;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** When the window that started the shop is closed, the server and its database end too, cleanly. */
@Component
@Profile("local")
@ConditionalOnProperty("shop.local.lifeline")
class Lifeline {

    Lifeline(ConfigurableApplicationContext context) {
        Thread.ofPlatform().daemon().name("lifeline").start(() -> {
            waitForTheEnd();
            System.exit(SpringApplication.exit(context));
        });
    }

    private static void waitForTheEnd() {
        try {
            while (System.in.read() >= 0) {
                Thread.onSpinWait();
            }
        } catch (IOException e) {
            // the other side is gone, which is what we waited for
        }
    }
}
