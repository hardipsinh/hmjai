package com.hmjai.knowledge;

import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.net.URI;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class NetworkPolicyTest {
    @Test void rejectsIpLiteralsUserInfoAndNonHttpsEvenWhenAllowlisted() {
        NetworkPolicy policy = new NetworkPolicy(Set.of("example.org", "127.0.0.1", "[::1]"));
        for (String url : new String[]{"https://127.0.0.1/x", "https://[::1]/", "http://example.org/", "https://user@example.org/", "https://example.org:444/"}) {
            assertThatThrownBy(() -> policy.validate(URI.create(url))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test void redirectsMustIndependentlyMatchExactAllowlist() {
        NetworkPolicy policy = new NetworkPolicy(Set.of("example.org"));
        assertThat(policy.validate(URI.create("https://example.org/first"))).isEqualTo("example.org");
        assertThatThrownBy(() -> policy.validate(URI.create("https://sub.example.org/next"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.validate(URI.create("https://example.org.evil.test/"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void rejectsPrivateReservedAndMappedAddresses() throws Exception {
        for (String address : new String[]{"0.1.2.3", "10.0.0.1", "100.64.0.1", "127.0.0.1", "169.254.1.1", "172.16.0.1", "192.168.0.1", "192.0.2.1", "198.18.0.1", "198.51.100.1", "203.0.113.1", "224.1.1.1", "255.255.255.255", "::", "::1", "fc00::1", "fe80::1", "2001:db8::1", "::ffff:127.0.0.1", "2002:7f00:1::1"}) {
            assertThat(NetworkPolicy.isPublic(InetAddress.getByName(address))).as(address).isFalse();
        }
        assertThat(NetworkPolicy.isPublic(InetAddress.getByName("93.184.216.34"))).isTrue();
        assertThat(NetworkPolicy.isPublic(InetAddress.getByName("2606:4700:4700::1111"))).isTrue();
    }
}
