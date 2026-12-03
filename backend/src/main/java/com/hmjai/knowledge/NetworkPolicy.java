package com.hmjai.knowledge;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import java.net.InetAddress;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/** An exact-host allowlist, with a separate public-address check at every connection. */
@Component
public class NetworkPolicy {
    private volatile Set<String> hosts;
    private KnowledgePolicyRepository repository;

    @Autowired
    public NetworkPolicy(@Value("${HMJAI_ALLOWED_HOSTS:}") String hosts,KnowledgePolicyRepository repository) {
        this(Arrays.stream(hosts.split(",")).map(String::strip).filter(s -> !s.isEmpty()).collect(Collectors.toSet()));
        this.repository=repository;
        repository.load().ifPresent(saved -> this.hosts=normalize(saved));
    }

    NetworkPolicy(Set<String> hosts) {
        this.hosts = hosts.stream().map(s -> s.toLowerCase(Locale.ROOT)).collect(Collectors.toUnmodifiableSet());
    }

    public java.util.List<String> hosts() { return hosts.stream().sorted().toList(); }

    public synchronized java.util.List<String> save(java.util.List<String> requested) {
        Set<String> normalized=normalize(requested);
        var ordered=normalized.stream().sorted().toList();
        repository.save(ordered);
        hosts=normalized;
        return ordered;
    }

    private static Set<String> normalize(java.util.List<String> requested) {
        if(requested==null || requested.size()>100)
            throw new IllegalArgumentException("Enter at most 100 exact website hostnames");
        var normalized=new java.util.HashSet<String>();
        for(String value:requested) {
            if(value==null) throw new IllegalArgumentException("Website hostname cannot be null");
            String host=value.strip().toLowerCase(Locale.ROOT);
            if(host.length()>253 || !host.contains(".") || host.matches("[0-9.]+")
                || !Arrays.stream(host.split("\\.",-1)).allMatch(label ->
                    label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")))
                throw new IllegalArgumentException("Enter an exact DNS hostname, such as docs.spring.io, without https://, paths, IP addresses or wildcards");
            normalized.add(host);
        }
        return Set.copyOf(normalized);
    }

    public String validate(URI uri) {
        String host = uri.getHost();
        if (uri.toASCIIString().length()>2048) throw new IllegalArgumentException("Source URL exceeds length limit");
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                || (uri.getPort() != -1 && uri.getPort() != 443) || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Only HTTPS URLs without credentials, fragments or custom ports are allowed");
        }
        host = host.toLowerCase(Locale.ROOT);
        if (!host.matches("(?=.{1,253}$)[a-z0-9](?:[a-z0-9.-]*[a-z0-9])?")
                || !host.contains(".") || host.matches("[0-9.]+") || host.contains("..") || !hosts.contains(host)) {
            throw new IllegalArgumentException("URL host is not an explicitly allowed DNS name");
        }
        return host;
    }

    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) return false;
        byte[] b = address.getAddress();
        int a = Byte.toUnsignedInt(b[0]), c = Byte.toUnsignedInt(b[1]);
        if (b.length == 4) {
            int d = Byte.toUnsignedInt(b[2]);
            return !(a == 0 || a == 10 || a == 127 || a >= 224
                    || (a == 100 && c >= 64 && c <= 127) || (a == 169 && c == 254)
                    || (a == 172 && c >= 16 && c <= 31) || (a == 192 && c == 168)
                    || (a == 192 && c == 0) || (a == 192 && c == 88 && d == 99)
                    || (a == 198 && (c == 18 || c == 19 || (c == 51 && d == 100)))
                    || (a == 203 && c == 0 && d == 113));
        }
        // Only ordinary global-unicast IPv6. Exclude transition/tunneling and reserved allocations.
        if (b.length != 16 || (a & 0xe0) != 0x20) return false;
        if (a == 0x20 && c == 0x02) return false; // 6to4 can encode a private IPv4 destination
        if (a == 0x20 && c == 0x01) {
            int third = Byte.toUnsignedInt(b[2]), fourth = Byte.toUnsignedInt(b[3]);
            if (third < 2 || (third == 0x0d && fourth == 0xb8) || (third >= 0x10 && third <= 0x1f)) return false;
        }
        return !(a == 0x3f && c == 0xff); // documentation 3fff::/20
    }
}
