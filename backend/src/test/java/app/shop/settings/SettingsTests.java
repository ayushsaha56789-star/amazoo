package app.shop.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import app.shop.ShopTest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Settings are kept for a few seconds, so that not every page asks the database for them. A change still shows at once:
 * to the request that makes it, and to all others as soon as it is saved, also to those that read at that very moment.
 * These tests save for real, since other requests only see what is saved, and put the hours back after each.
 */
@ShopTest
class SettingsTests {

    static final String HOURS = "Monday to Saturday, 10 am to 6 pm";

    @Autowired
    Settings settings;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    TransactionTemplate transaction;

    String before;

    @BeforeEach
    void start() {
        transaction = new TransactionTemplate(transactions);
        before = settings.care().hours();
    }

    @AfterEach
    void putBack() {
        settings.change(Map.of("care.hours", before));
    }

    @Test
    void theRequestThatChangesASettingSeesItsChangeThoughAnotherReadTheOldValueMeanwhile() {
        var seen = transaction.execute(status -> {
            settings.change(Map.of("care.hours", HOURS));
            // another request reads the settings now, before the change is saved
            assertThat(elsewhere(() -> settings.care().hours())).isEqualTo(before);
            return settings.care().hours();
        });

        assertThat(seen).isEqualTo(HOURS);
        assertThat(settings.care().hours()).isEqualTo(HOURS);
        assertThat(elsewhere(() -> settings.care().hours())).isEqualTo(HOURS);
    }

    @Test
    void aChangeThatIsUndoneIsSeenByNobodyElse() {
        transaction.executeWithoutResult(status -> {
            settings.change(Map.of("care.hours", HOURS));
            assertThat(settings.care().hours()).isEqualTo(HOURS);
            assertThat(elsewhere(() -> settings.care().hours())).isEqualTo(before);
            status.setRollbackOnly();
        });

        assertThat(settings.care().hours()).isEqualTo(before);
        assertThat(elsewhere(() -> settings.care().hours())).isEqualTo(before);
    }

    @Test
    void valuesReadJustBeforeAChangeWasSavedAreNotKeptAfterIt() {
        // the settings ask the clock how long to keep what they read after reading it: the owner saves right then
        var mine = new AtomicReference<Settings>();
        var clock = clockThatFirst(() -> transaction.executeWithoutResult(
                status -> mine.get().change(Map.of("care.hours", HOURS))));
        mine.set(new Settings(jdbc, clock));

        assertThat(mine.get().shopName()).isNotEmpty();
        assertThat(mine.get().care().hours()).isEqualTo(HOURS);
    }

    /** What another request reads meanwhile, on a thread of its own. */
    static <T> T elsewhere(Supplier<T> read) {
        return CompletableFuture.supplyAsync(read).orTimeout(10, TimeUnit.SECONDS).join();
    }

    /** The time of this computer, but the first time it is asked, something happens first. */
    static Clock clockThatFirst(Runnable meanwhile) {
        var first = new AtomicBoolean(true);
        return new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                if (first.getAndSet(false)) {
                    meanwhile.run();
                }
                return Instant.now();
            }
        };
    }
}
