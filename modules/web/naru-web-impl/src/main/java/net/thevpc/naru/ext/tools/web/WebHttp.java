package net.thevpc.naru.ext.tools.web;

import java.io.IOException;
import java.io.InputStream;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded HTTP for the web tools. Redirects are followed here so that every address is checked, not only the first. */
final class WebHttp {
    static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final String USER_AGENT = "Mozilla/5.0 (compatible; naru/1.2; +https://github.com/thevpc/naru)";
    private static final Pattern CHARSET = Pattern.compile("(?i)charset=[\"']?([\\w-]+)");

    record Page(URI uri, int status, String type, String body) {
    }

    private WebHttp() {
    }

    /** One call to a search service. A redirect or an error status is a failure. */
    static Page send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = client(Duration.ofSeconds(30))) {
            HttpResponse<InputStream> response = client.send(request.header("User-Agent", USER_AGENT).build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            Page page = page(response);
            if (page.status() / 100 != 2) {
                throw new IOException("the search service answered with status " + page.status());
            }
            return page;
        }
    }

    /**
     * Reads a page.
     *
     * @param refusal the reason an address may not be opened, or null; asked for every hop
     */
    static Page get(URI uri, Duration timeout, Function<URI, String> refusal) throws IOException, InterruptedException {
        try (HttpClient client = client(timeout)) {
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                String scheme = uri.getScheme();
                if (uri.getHost() == null || !("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme))) {
                    throw new IOException("only http and https addresses can be read");
                }
                String refused = refusal.apply(uri);
                if (refused != null) {
                    throw new RefusedException(refused);
                }
                HttpResponse<InputStream> response = client.send(HttpRequest.newBuilder(uri).timeout(timeout)
                        .header("User-Agent", USER_AGENT).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
                String location = response.headers().firstValue("Location").orElse(null);
                if (response.statusCode() / 100 != 3 || location == null) {
                    return page(response);
                }
                response.body().close();
                uri = uri.resolve(location);
            }
            throw new IOException("too many redirects");
        }
    }

    /** True for addresses that only exist on this machine or its private networks. */
    static boolean isPrivate(String host) throws IOException {
        for (InetAddress address : InetAddress.getAllByName(host)) {
            byte[] b = address.getAddress();
            boolean shared = b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64; // 100.64.0.0/10
            boolean unspecified = b.length == 4 && b[0] == 0;
            boolean unique = address instanceof Inet6Address && (b[0] & 0xfe) == 0xfc; // fc00::/7
            if (shared || unspecified || unique || address.isLoopbackAddress() || address.isAnyLocalAddress()
                    || address.isSiteLocalAddress() || address.isLinkLocalAddress() || address.isMulticastAddress()) {
                return true;
            }
        }
        return false;
    }

    private static HttpClient client(Duration timeout) {
        return HttpClient.newBuilder().connectTimeout(timeout).followRedirects(HttpClient.Redirect.NEVER).build();
    }

    private static Page page(HttpResponse<InputStream> response) throws IOException {
        String type = response.headers().firstValue("Content-Type").orElse("");
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_BYTES);
            Charset charset = StandardCharsets.UTF_8;
            Matcher m = CHARSET.matcher(type);
            if (m.find()) {
                try {
                    charset = Charset.forName(m.group(1));
                } catch (IllegalArgumentException unknown) {
                    // keep UTF-8
                }
            }
            return new Page(response.uri(), response.statusCode(), type.toLowerCase(), new String(bytes, charset));
        }
    }

    static final class RefusedException extends IOException {
        RefusedException(String message) {
            super(message);
        }
    }
}
