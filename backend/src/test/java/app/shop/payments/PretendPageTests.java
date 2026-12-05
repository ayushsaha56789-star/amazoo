package app.shop.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * The pretend gateway's page: there only while the shop pretends, and then it "pays", or says no as a bank does.
 */
class PretendPageTests {

    @Test
    void nothingIsThereWhenTheShopDoesNotPretend() {
        var razorpay = new Razorpay(new PaymentSetup("rzp_test_EXAMPLE000001", "not-a-real-secret", "",
                "https://api.razorpay.com"), JsonMapper.builder().build());
        for (Gateway gateway : List.of(new Gateway.Off(), razorpay)) {
            var mvc = MockMvcTester.of(new PretendPage(gateway));
            assertThat(mvc.get().uri("/api/shop/payments/pretend/plink_pretendABCDEFGHJKLMNP").exchange())
                    .hasStatus(HttpStatus.NOT_FOUND);
            assertThat(mvc.post().uri("/api/shop/payments/pretend/plink_pretendABCDEFGHJKLMNP").param("do", "pay")
                    .exchange()).hasStatus(HttpStatus.NOT_FOUND);
        }
    }

    @Test
    void paysOnlyWhatCanBePaid() throws Exception {
        var pretend = new Pretend();
        var mvc = MockMvcTester.of(new PretendPage(pretend));
        var made = pretend.make(new Gateway.NewLink("123456789-1-ABCDEF", "123-456-789", new BigDecimal("125000.00"),
                "Order 123-456-789", "Asha Rao", "9800000001", Instant.now().plus(Duration.ofMinutes(20)),
                URI.create("http://localhost:4200/pay/123-456-789")));
        var path = made.url().getPath();
        assertThat(path).startsWith("/api/shop/payments/pretend/plink_pretend");

        var page = text(mvc.get().uri(path).exchange());
        assertThat(page).contains("No money moves", "Order 123-456-789", "Pay ₹1,25,000", "The bank says no")
                .doesNotContain("Asha", "9800000001");

        assertThat(text(mvc.post().uri(path).param("do", "fail").exchange())).contains("The bank said no");
        assertThat(pretend.ask(made.link()).state()).isEqualTo(Gateway.State.OPEN);
        assertThat(pretend.ask(made.link()).payments()).singleElement()
                .satisfies(p -> assertThat(p.captured()).isFalse());

        assertThat(text(mvc.post().uri(path).param("do", "pay").exchange())).contains("Paid", "No money moved",
                "href=\"http://localhost:4200/pay/123-456-789\"");
        var asked = pretend.ask(made.link());
        assertThat(asked.state()).isEqualTo(Gateway.State.PAID);
        assertThat(asked.payments()).filteredOn(Gateway.Taken::captured).singleElement()
                .satisfies(p -> assertThat(p.amount()).isEqualByComparingTo("125000"));

        // paid once only
        assertThat(text(mvc.post().uri(path).param("do", "pay").exchange())).contains("can no longer be paid");
        assertThat(text(mvc.get().uri(path).exchange())).contains("This was paid").doesNotContain("<form");
        assertThat(mvc.post().uri(path).param("do", "steal").exchange()).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aLinkItForgotIsOverAndItsPageSaysSo() throws Exception {
        var pretend = new Pretend();
        var mvc = MockMvcTester.of(new PretendPage(pretend));
        assertThat(mvc.get().uri("/api/shop/payments/pretend/plink_pretendFORGOTTEN00").exchange())
                .hasStatus(HttpStatus.NOT_FOUND);
        assertThat(pretend.ask("plink_pretendFORGOTTEN00").state()).isEqualTo(Gateway.State.EXPIRED);
        assertThat(pretend.ask("plink_pretendFORGOTTEN00").payments()).isEmpty();
    }

    @Test
    void aWayBackOnlyToAWebsite() throws Exception {
        var pretend = new Pretend();
        var mvc = MockMvcTester.of(new PretendPage(pretend));
        var made = pretend.make(new Gateway.NewLink("1-1-ABCDEF", "000-000-001", new BigDecimal("49.50"), "Order",
                "A", "9800000001", Instant.now().plus(Duration.ofMinutes(20)), URI.create("javascript:alert(1)")));
        var page = text(mvc.post().uri("/api/shop/payments/pretend/" + made.link()).param("do", "pay").exchange());
        assertThat(page).contains("Paid").doesNotContain("javascript", "Back to the shop");
    }

    private static String text(MvcTestResult answer) throws Exception {
        assertThat(answer).hasStatusOk();
        assertThat(answer.getResponse().getContentType()).isEqualTo("text/html;charset=UTF-8");
        return answer.getResponse().getContentAsString();
    }
}
