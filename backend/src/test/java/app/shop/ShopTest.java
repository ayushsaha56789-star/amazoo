package app.shop;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;

/** The whole shop with a real PostgreSQL of its own and the sample products, in throw-away folders. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@SpringBootTest(properties = {"shop.local.database-port=0", "shop.local.folder=target/local", "shop.media.folder=target/media"})
@AutoConfigureMockMvc
@ActiveProfiles("local")
public @interface ShopTest {}
