package app.shop;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import app.shop.search.FakeSense;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * The whole shop with a real PostgreSQL of its own and the sample products, in throw-away folders. The watch over the
 * server looks, the shop tidies, asks about payments and matches the days with the gateway, only when a test asks
 * it to. The search reads the meaning of words with a fake model, and only when a test turns it on.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"shop.local.database-port=0", "shop.local.folder=target/local",
        "shop.media.folder=target/media", "shop.watch.cron=-", "shop.tidy.cron=-", "shop.payments.cron=-",
        "shop.payments.match-cron=-"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(FakeSense.class)
public @interface ShopTest {}
