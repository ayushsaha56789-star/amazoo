package app.shop.customer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Where a request came from, read by hand: its network, the networks around it, and the laptop itself. */
class NetworksTests {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "203.0.113.7 | 203.0.113.7",
        "' 203.0.113.7 ' | 203.0.113.7",
        "::ffff:203.0.113.7 | 203.0.113.7",
        "2001:db8:1:2::1 | 2001:db8:1:2::/64",
        "2001:0DB8:0001:0002:aaaa:bbbb:cccc:dddd | 2001:db8:1:2::/64",
        "[2001:db8:1:2::5] | 2001:db8:1:2::/64",
        "fe80::1%eth0 | fe80:0:0:0::/64",
        "2001:db8:: | 2001:db8:0:0::/64",
        "::1 | 0:0:0:0::/64",
        "1:2:3 | 1:2:3",
        "1::2::3 | 1::2::3",
        "1:2:3:4:5:6:7::8 | 1:2:3:4:5:6:7::8",
        "gggg::1 | gggg::1"})
    void aHomeIsOneNetwork(String address, String network) {
        assertThat(Networks.network(address)).isEqualTo(network);
    }

    @Test
    void theLaptopItselfIsKnownByItsAddress() {
        assertThat(Networks.loopback("127.0.0.1")).isTrue();
        assertThat(Networks.loopback("127.8.9.10")).isTrue();
        assertThat(Networks.loopback("::1")).isTrue();
        assertThat(Networks.loopback("[::1]")).isTrue();
        assertThat(Networks.loopback("0:0:0:0:0:0:0:1")).isTrue();
        assertThat(Networks.loopback("::ffff:127.0.0.1")).isTrue();
        assertThat(Networks.loopback("128.0.0.1")).isFalse();
        assertThat(Networks.loopback("1127.0.0.1")).isFalse();
        assertThat(Networks.loopback("203.0.113.7")).isFalse();
        assertThat(Networks.loopback("::2")).isFalse();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "203.0.113.7 | 203.0.113.0/24",
        "203.0.113.250 | 203.0.113.0/24",
        "::ffff:203.0.113.7 | 203.0.113.0/24",
        "2001:db8:1:2::1 | 2001:db8:1::/48",
        "2001:db8:1:ff00::1 | 2001:db8:1::/48",
        "[2001:DB8:0001:2::5] | 2001:db8:1::/48",
        "fe80::1%eth0 | fe80:0:0::/48",
        "999.1.2.3 | 999.1.2.3",
        "010.1.2.3 | 010.1.2.3",
        "1.2.3 | 1.2.3",
        "localhost | localhost",
        "1:2:3 | 1:2:3"})
    void theNetworksAroundOneAreCountedTogether(String address, String wide) {
        assertThat(Networks.wide(address)).isEqualTo(wide);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "127.0.0.1 | true",
        "10.1.2.3 | true",
        "172.16.0.5 | true",
        "172.31.255.1 | true",
        "192.168.1.1 | true",
        "::ffff:172.18.0.4 | true",
        "::1 | true",
        "[::1] | true",
        "fd12:3456::1 | true",
        "FC00::1 | true",
        "203.0.113.7 | false",
        "172.15.0.1 | false",
        "172.32.0.1 | false",
        "192.169.0.1 | false",
        "100.64.0.1 | false",
        "010.1.2.3 | false",
        "10.0.0 | false",
        "10.0.0.256 | false",
        "2001:db8::1 | false",
        "fe00::1 | false",
        "localhost | false"})
    void onlyTheServerAndItsOwnPrivateNetworksAreInside(String address, boolean inside) {
        assertThat(Networks.inside(address)).isEqualTo(inside);
    }
}
