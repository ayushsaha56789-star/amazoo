package app.shop.customer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import app.shop.ShopTest;
import app.shop.messages.Outbox;
import app.shop.platform.Refused;
import app.shop.settings.Settings;
import app.shop.staff.ServerSecrets;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/**
 * The limits of the codes: the waits and the day of a phone, the day of an email address, the hour of a network and of
 * the networks around it, and the hour of the whole shop. Each test starts without codes, and all it does is undone;
 * as the database keeps one time for all of it, a code sent in a test is sent at the same moment as the one before.
 */
@ShopTest
@Transactional
class CodeLimitsTests {

    private static final String LAPTOP = "127.0.0.1";

    @Autowired
    private Codes codes;

    @Autowired
    private Networks networks;

    @Autowired
    private ServerSecrets secrets;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private Outbox outbox;

    @Autowired
    private Settings settings;

    @BeforeEach
    void noCodesYet() {
        jdbc.sql("delete from phone_code").update();
        jdbc.sql("delete from code_refusal").update();
    }

    @Test
    void usingACodeStartsTheWaitsAgain() {
        var phone = phone(1);
        assertThat(codes.send(phone, LAPTOP).again()).isEqualTo(Duration.ofSeconds(30));
        assertThatThrownBy(() -> codes.send(phone, LAPTOP)).isInstanceOf(Refused.class)
                .hasMessage("You can ask for a new code in 30 seconds.");
        used(phone);
        assertThat(codes.send(phone, LAPTOP).again()).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aPhoneGetsEightCodesOfAKindADayUsedOrNot() {
        var phone = phone(1);
        for (int i = 0; i < Codes.MOST_A_DAY - 1; i++) {
            assertThat(codes.send(phone, LAPTOP).again()).isEqualTo(Duration.ofSeconds(30));
            used(phone);
        }
        assertThat(codes.send(phone, LAPTOP).again()).isEqualTo(Duration.ofDays(1));
        used(phone);
        assertThatThrownBy(() -> codes.send(phone, LAPTOP)).isInstanceOf(Refused.class)
                .hasMessage("You can ask for a new code in 24 hours.");
        // a code that confirms an order is another kind, and so is one for an email address
        codes.sendForOrder(phone, LAPTOP);
        codes.sendForEmail(phone, "eight@example.com", LAPTOP);
    }

    @Test
    void anEmailAddressGetsThreeCodesADayWhicheverAccountsAsked() {
        var email = "three@example.com";
        for (int i = 0; i < Codes.TO_ONE_ADDRESS; i++) {
            codes.sendForEmail(phone(i), email, LAPTOP);
        }
        assertThatThrownBy(() -> codes.sendForEmail(phone(3), email, LAPTOP)).isInstanceOf(Refused.class)
                .hasMessage("This address got 3 codes today. You can ask for another in 24 hours, or use another"
                        + " address.");
        // the same mailbox, written another way
        assertThatThrownBy(() -> codes.sendForEmail(phone(3), "three+shop@example.com", LAPTOP))
                .isInstanceOf(Refused.class).hasMessageStartingWith("This address got 3 codes today.");
        codes.sendForEmail(phone(3), "another@example.com", LAPTOP);

        // where they went is kept only as a hash made with a secret of the server
        var kept = jdbc.sql("select distinct sent_to from phone_code where sent_to is not null").query(String.class)
                .list();
        assertThat(kept).hasSize(2).doesNotContain(Tokens.hash("email:" + email), Tokens.hash(email));
    }

    @Test
    void aMailboxIsCountedHoweverItsAddressIsWritten() {
        assertThat(Codes.mailbox("a.sha+shop@gmail.com")).isEqualTo("asha@gmail.com");
        assertThat(Codes.mailbox("a.sha@googlemail.com")).isEqualTo("asha@gmail.com");
        assertThat(Codes.mailbox("a.sha+shop+more@example.com")).isEqualTo("a.sha@example.com");
        assertThat(Codes.mailbox("+shop@example.com")).isEqualTo("+shop@example.com");
        assertThat(Codes.mailbox("asha@example.com")).isEqualTo("asha@example.com");
    }

    @Test
    void theLaptopAsksAsOftenAsItNeedsAndIsNotCounted() {
        flood(Codes.IN_ALL - 1);
        for (int i = 0; i <= Codes.FROM_AROUND; i++) {
            codes.send(phone(i), LAPTOP);
        }
        assertThat(codes.busy()).hasValue(Codes.IN_ALL - 1);
    }

    @Test
    void aLiveShopHoldsUpItsOwnAddressLikeAnyOther() {
        // a live shop only sees its own address when someone made it up
        var live = new Codes(jdbc, outbox, settings, new Networks(secrets, false), secrets);
        for (int i = 0; i < Codes.FROM_ONE_PLACE; i++) {
            live.send(phone(i), LAPTOP);
        }
        assertThatThrownBy(() -> live.send(phone(Codes.FROM_ONE_PLACE), LAPTOP)).isInstanceOf(Refused.class)
                .hasMessage(Codes.FROM_YOUR_NETWORK);
    }

    @Test
    void aHomeIsOneNetworkWhicheverOfItsAddressesAsks() {
        for (int i = 0; i < Codes.FROM_ONE_PLACE; i++) {
            codes.send(phone(i), "2001:db8:1:2::" + Integer.toHexString(i + 1));
        }
        assertThatThrownBy(() -> codes.send(phone(50), "2001:db8:1:2:aaaa::1")).isInstanceOf(Refused.class)
                .hasMessage(Codes.FROM_YOUR_NETWORK);
        codes.send(phone(51), "2001:db8:1:3::1");
    }

    @Test
    void theNetworksAroundOneGetAHundredAndFiftyTogether() {
        // three homes next to each other, as a provider hands them out
        for (int home = 1; home <= 3; home++) {
            for (int i = 0; i < Codes.FROM_ONE_PLACE; i++) {
                codes.send(phone(home * 100 + i), "198.18.0." + home);
            }
        }
        assertThatThrownBy(() -> codes.send(phone(400), "198.18.0.4")).isInstanceOf(Refused.class)
                .hasMessage(Codes.FROM_YOUR_NETWORK);
        // the ones further along are not held up
        codes.send(phone(401), "198.18.1.4");
    }

    @Test
    void onceTheShopIsBusyTheRestAreKeptForShoppersWhoDidNotAskYet() {
        flood(Codes.BUSY - 1);
        assertThat(codes.busy()).isEmpty();
        flood(1);
        assertThat(codes.busy()).hasValue(Codes.BUSY);
        var customer = phone(1);
        jdbc.sql("insert into customer (phone) values (:phone)").param("phone", customer.number()).update();

        // a sign-in code only goes to a number that has an account
        assertThatThrownBy(() -> codes.send(phone(2), "203.0.113.9")).isInstanceOf(Refused.class)
                .hasMessage(Codes.NOT_NOW);
        // and the no counts as a code would: a network gets one answer, so it cannot try number after number
        assertThatThrownBy(() -> codes.send(customer, "203.0.113.9")).isInstanceOf(Refused.class)
                .hasMessage(Codes.NOT_NOW);
        codes.send(customer, "203.0.113.12");
        // and any code only goes to a network that asked for none in the hour
        assertThatThrownBy(() -> codes.sendForOrder(phone(3), "203.0.113.12")).isInstanceOf(Refused.class)
                .hasMessage(Codes.NOT_NOW);
        // a code that confirms an order goes to any number
        codes.sendForOrder(phone(3), "203.0.113.10");
        // the laptop asks as often as it needs, and is not counted; nor is a no, which costs nothing
        codes.send(phone(4), LAPTOP);
        assertThat(codes.busy()).hasValue(Codes.BUSY + 2);

        // once five hundred went, none go until the hour is over
        flood(Codes.IN_ALL - Codes.BUSY - 2);
        var another = phone(5);
        jdbc.sql("insert into customer (phone) values (:phone)").param("phone", another.number()).update();
        assertThatThrownBy(() -> codes.send(another, "203.0.113.11")).isInstanceOf(Refused.class)
                .hasMessage(Codes.NOT_NOW);
        codes.send(phone(6), LAPTOP);
    }

    @Test
    void aNoWhileBusyCountsAgainstTheNetworksAroundItToo() {
        flood(Codes.BUSY);
        // a hundred and fifty homes next to each other each try one number that has no account
        for (int home = 1; home <= Codes.FROM_AROUND; home++) {
            int h = home;
            assertThatThrownBy(() -> codes.send(phone(h), "2001:db8:5:" + Integer.toHexString(h) + "::1"))
                    .isInstanceOf(Refused.class).hasMessage(Codes.NOT_NOW);
        }
        assertThatThrownBy(() -> codes.send(phone(200), "2001:db8:5:ffff::1")).isInstanceOf(Refused.class)
                .hasMessage(Codes.FROM_YOUR_NETWORK);
        assertThat(codes.busy()).hasValue(Codes.BUSY);
    }

    @Test
    void codesAreForgottenAfterADayAndTheNosOfABusyHourAfterTheHour() {
        codes.send(phone(1), LAPTOP);
        jdbc.sql("insert into code_refusal (asker, wide) values ('here', 'around')").update();
        jdbc.sql("insert into code_refusal (asker, wide, at) values ('old', 'old', now() - interval '61 minutes')")
                .update();
        flood(1);
        jdbc.sql("update phone_code set sent_at = now() - interval '25 hours' where phone = '+910000000000'").update();

        codes.tidy();
        assertThat(jdbc.sql("select phone from phone_code").query(String.class).list())
                .containsExactly(phone(1).number());
        assertThat(jdbc.sql("select asker from code_refusal").query(String.class).list()).containsExactly("here");
    }

    @Test
    void whereARequestCameFromIsTheSameAfterEveryStartAndCannotBeReadBack() {
        var office = networks.of("203.0.113.7");
        var again = new Networks(secrets, false);
        assertThat(again.of("203.0.113.7")).isEqualTo(office);
        assertThat(office.asker()).isNotEqualTo(Tokens.hash("203.0.113.7"));
        assertThat(office.wide()).isNotEqualTo(office.asker()).isNotEqualTo(Tokens.hash("203.0.113.0/24"));

        var nextDoor = networks.of("203.0.113.8");
        assertThat(nextDoor.asker()).isNotEqualTo(office.asker());
        assertThat(nextDoor.wide()).isEqualTo(office.wide());
        assertThat(networks.of("2001:db8:1:2::1").asker()).isEqualTo(networks.of("2001:db8:1:2:ffff::9").asker());

        assertThat(networks.of(LAPTOP).laptop()).isTrue();
        assertThat(networks.of("::1").laptop()).isTrue();
        assertThat(again.of(LAPTOP).laptop()).isFalse();
    }

    /** Marks the codes of the phone used, as signing in with one of them does. */
    private void used(Phone phone) {
        jdbc.sql("update phone_code set used_at = now() where phone = :phone").param("phone", phone.number()).update();
    }

    /** Codes that others asked for in the last hour. */
    private void flood(int count) {
        jdbc.sql("""
                insert into phone_code (phone, hash, asker, until)
                select '+910000000000', 'flood', 'flood', now() + interval '10 minutes' from generate_series(1, :count)
                """)
                .param("count", count)
                .update();
    }

    private static Phone phone(int i) {
        return Phone.of("98760%05d".formatted(i));
    }
}
