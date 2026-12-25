package net.thevpc.naru.ext.tools.web;

import net.thevpc.naru.api.agent.NaruTaskConfig;
import net.thevpc.naru.api.task.NaruTask;
import net.thevpc.nuts.elem.NArrayElement;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.elem.NElementReader;
import net.thevpc.nuts.elem.NElementWriter;
import net.thevpc.nuts.elem.NObjectElement;

import org.jsoup.Jsoup;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * The search services {@code web_search} can ask, each returning ranked links.
 *
 * <p>{@code websearch.engine} names one. When unset, the first configured service is used:
 * {@code websearch.searxng.url}, {@code websearch.tavily.apikey}, {@code websearch.brave.apikey}.
 * With none configured the answer comes from DuckDuckGo's summaries and Wikipedia, which need no key.
 */
enum WebSearchBackend {
    SEARXNG("results", "title", "url", "content") {
        String endpoint(NaruTask task) {
            String base = setting(task, "websearch.searxng.url");
            return base == null ? null : base.replaceAll("/+$", "") + "/search";
        }

        HttpRequest.Builder request(NaruTask task, String endpoint, String query) {
            return HttpRequest.newBuilder(URI.create(endpoint + "?format=json&q=" + encode(query)));
        }
    },
    TAVILY("results", "title", "url", "content") {
        String endpoint(NaruTask task) {
            return setting(task, "websearch.tavily.apikey") == null ? null : "https://api.tavily.com/search";
        }

        HttpRequest.Builder request(NaruTask task, String endpoint, String query) {
            String body = NElementWriter.ofJson().formatPlain(
                    NElement.ofObjectBuilder().set("query", query).set("max_results", MAX_RESULTS).build());
            return HttpRequest.newBuilder(URI.create(endpoint))
                    .header("Authorization", "Bearer " + setting(task, "websearch.tavily.apikey"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body));
        }
    },
    BRAVE("web.results", "title", "url", "description") {
        String endpoint(NaruTask task) {
            return setting(task, "websearch.brave.apikey") == null ? null : "https://api.search.brave.com/res/v1/web/search";
        }

        HttpRequest.Builder request(NaruTask task, String endpoint, String query) {
            return HttpRequest.newBuilder(URI.create(endpoint + "?count=" + MAX_RESULTS + "&q=" + encode(query)))
                    .header("X-Subscription-Token", setting(task, "websearch.brave.apikey"));
        }
    },
    WIKIPEDIA("query.search", "title", null, "snippet") {
        String endpoint(NaruTask task) {
            String url = setting(task, "websearch.wikipedia.url");
            return url == null ? "https://en.wikipedia.org/w/api.php" : url;
        }

        HttpRequest.Builder request(NaruTask task, String endpoint, String query) {
            return HttpRequest.newBuilder(URI.create(endpoint + "?action=query&list=search&format=json&srlimit=" + MAX_RESULTS
                    + "&srsearch=" + encode(query)));
        }

        String link(String endpoint, String title) {
            return URI.create(endpoint).resolve("/wiki/") + encode(title.replace(' ', '_'));
        }
    };

    static final int MAX_RESULTS = 6;
    private static final int MAX_SNIPPET = 400;

    private final String list;
    private final String title;
    private final String url;
    private final String snippet;

    WebSearchBackend(String list, String title, String url, String snippet) {
        this.list = list;
        this.title = title;
        this.url = url;
        this.snippet = snippet;
    }

    /** The address that will be called, or null when this service is not configured. */
    abstract String endpoint(NaruTask task);

    abstract HttpRequest.Builder request(NaruTask task, String endpoint, String query);

    String link(String endpoint, String title) {
        return null;
    }

    /** The configured service, or null when only the keyless ones are available. */
    static WebSearchBackend configured(NaruTask task) {
        String wanted = setting(task, "websearch.engine");
        for (WebSearchBackend b : values()) {
            if (wanted != null ? b.name().equalsIgnoreCase(wanted) : b != WIKIPEDIA && b.endpoint(task) != null) {
                return b;
            }
        }
        if (wanted != null && !"duckduckgo".equalsIgnoreCase(wanted)) {
            throw new IllegalArgumentException("unknown websearch.engine '" + wanted + "'");
        }
        return null;
    }

    String search(NaruTask task, String query) throws Exception {
        String endpoint = endpoint(task);
        if (endpoint == null) {
            throw new IllegalStateException(name().toLowerCase() + " is selected but not configured");
        }
        String body = WebHttp.send(request(task, endpoint, query).timeout(Duration.ofSeconds(30))).body();
        NElement node = NElementReader.ofJson().read(body);
        String[] path = list.split("\\.");
        for (int i = 0; i < path.length - 1; i++) {
            node = node.asObject().get().get(path[i]).get();
        }
        NArrayElement rows = node.asObject().get().getArray(path[path.length - 1]).orNull();
        List<String> lines = new ArrayList<>();
        if (rows != null) {
            for (NElement el : rows) {
                NObjectElement row = el.asObject().orNull();
                if (row == null || lines.size() == MAX_RESULTS) {
                    continue;
                }
                String name = plain(row.getStringValue(title).orElse(""));
                String href = url == null ? link(endpoint, name) : row.getStringValue(url).orElse("");
                String text = plain(row.getStringValue(snippet).orElse(""));
                if (!href.isBlank()) {
                    lines.add((lines.size() + 1) + ". " + name + "\n   " + href + (text.isEmpty() ? "" : "\n   " + text));
                }
            }
        }
        return String.join("\n", lines);
    }

    private static String plain(String html) {
        String text = Jsoup.parse(html).text();
        return text.length() > MAX_SNIPPET ? text.substring(0, MAX_SNIPPET) + "…" : text;
    }

    private static String encode(String text) {
        return URLEncoder.encode(text, StandardCharsets.UTF_8);
    }

    private static String setting(NaruTask task, String key) {
        String value = NaruTaskConfig.getString(task, key, null);
        return value == null || value.isBlank() ? null : value.trim();
    }
}
