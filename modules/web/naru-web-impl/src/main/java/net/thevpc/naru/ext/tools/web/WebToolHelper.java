package net.thevpc.naru.ext.tools.web;

import net.thevpc.naru.api.access.NaruAccessDecision;
import net.thevpc.naru.api.access.NaruAccessGuard;
import net.thevpc.naru.api.access.NaruAction;
import net.thevpc.naru.api.access.NaruResource;
import net.thevpc.naru.api.agent.NaruTaskConfig;
import net.thevpc.naru.api.task.NaruTask;
import net.thevpc.nuts.net.NHttpClient;
import net.thevpc.nuts.net.NHttpResponse;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.util.NBlankable;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public class WebToolHelper {

    /** The DuckDuckGo endpoint {@link #searchWeb} talks to, named so the guard can name it. */
    public static final String SEARCH_URL = "https://api.duckduckgo.com/";

    /** When true, {@code web_fetch} refuses this machine and private networks. For hosts that serve other people. */
    public static final String PUBLIC_ONLY_KEY = "webfetch.publicOnly";

    public static String searchWeb(NaruTask task, String query) {
        if (NBlankable.isBlank(query)) {
            return "Error: query is required";
        }
        WebSearchBackend backend;
        try {
            backend = WebSearchBackend.configured(task);
        } catch (IllegalArgumentException e) {
            return "Error searching the web: " + e.getMessage();
        }
        if (backend != null) {
            return search(backend, task, query);
        }
        // checked against the endpoint actually called: when the search moved to the API endpoint
        // the check was left behind, and a policy denying the fetch no longer stopped a search
        String denied = deny(task, SEARCH_URL);
        if (denied != null) {
            return denied;
        }

        // Still use the API endpoint to avoid CAPTCHA
        NHttpClient http = NHttpClient.of()
                .connectTimeout(NDuration.ofSeconds(30));

        // an unreachable endpoint is an answer the model can act on, as for a fetch: thrown, it
        // aborted the whole tool call
        String jsonContent = "";
        try {
            NHttpResponse response = http.GET(SEARCH_URL)
                    .parameter("q", query)
                    .parameter("format", "json")
                    .parameter("no_html", "1")
                    .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64)")
                    .run();
            jsonContent = response.contentAsString();
        } catch (Exception e) {
            // Wikipedia may still answer
        }

        // DuckDuckGo only knows well-known names. Wikipedia adds pages that can be fetched.
        String summary = extractTextFromDDGResponse(jsonContent);
        String pages = search(WebSearchBackend.WIKIPEDIA, task, query);
        return summary.isEmpty() ? pages : summary + "\n\n" + pages;
    }

    private static String search(WebSearchBackend backend, NaruTask task, String query) {
        String endpoint = backend.endpoint(task);
        String denied = endpoint == null ? null : deny(task, endpoint);
        if (denied != null) {
            return denied;
        }
        try {
            String found = backend.search(task, query);
            return found.isEmpty() ? "No results. Try fewer or more general words." : found;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Error searching the web: interrupted";
        } catch (Exception e) {
            return "Error searching the web: " + e.getMessage();
        }
    }

    private static String extractTextFromDDGResponse(String json) {
        // Since you prefer avoiding Jackson, here's a simple approach
        // You could also use a lightweight JSON parser

        StringBuilder result = new StringBuilder();


        //TODO replace with Nuts JSON PARSER

        // Extract AbstractText field (main answer)
        String abstractText = extractJsonField(json, "AbstractText");
        if (abstractText != null && !abstractText.isEmpty()) {
            result.append(abstractText).append("\n\n");
        }

        // Extract Heading
        String heading = extractJsonField(json, "Heading");
        if (heading != null && !heading.isEmpty()) {
            result.insert(0, heading + "\n");
        }

        // Extract RelatedTopics
        String relatedTopics = extractRelatedTopics(json);
        if (!NBlankable.isBlank(relatedTopics)) {
            result.append("\nRelated:\n").append(relatedTopics);
        }

        return result.toString().trim();
    }

    // Simple JSON field extractor (avoiding full JSON library)
    private static String extractJsonField(String json, String fieldName) {
        String pattern = "\"" + fieldName + "\":\"";
        int start = json.indexOf(pattern);
        if (start == -1) return null;

        start += pattern.length();
        int end = json.indexOf("\"", start);
        if (end == -1) return null;

        String value = json.substring(start, end);
        // Unescape JSON strings
        return value.replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\\\", "\\");
    }

    private static String extractRelatedTopics(String json) {
        // Simplified extraction - you might want a proper JSON parser for complex structures
        StringBuilder topics = new StringBuilder();
        int pos = 0;
        int count = 0;

        while ((pos = json.indexOf("\"FirstURL\"", pos)) != -1 && count < 5) {
            int urlStart = pos + 11; // length of "FirstURL":"
            int urlEnd = json.indexOf("\"", urlStart);
            if (urlEnd == -1) break;

            String url = json.substring(urlStart, urlEnd);

            // Find corresponding Text
            int textPos = json.indexOf("\"Text\":\"", urlEnd);
            if (textPos != -1) {
                int textStart = textPos + 8;
                int textEnd = json.indexOf("\"", textStart);
                if (textEnd != -1) {
                    String text = json.substring(textStart, textEnd)
                            .replace("\\\"", "\"")
                            .replace("\\n", " ");
                    topics.append("- ").append(text).append("\n  ").append(url).append("\n");
                    count++;
                }
            }
            pos = urlEnd + 1;
        }

        return topics.toString();
    }
//    public static String searchWeb(NaruTask task, String query) {
//        if (query == null) {
//            return "Error: query is required";
//        }
//        String denied = deny(task, SEARCH_URL);
//        if (denied != null) {
//            return denied;
//        }
//
//        NHttpClient http = NHttpClient.of()
//                .connectTimeout(NDuration.ofSeconds(30));
//        NHttpResponse response = http.GET(SEARCH_URL)
//                .parameter("q", query)
//                .header("User-Agent", "Mozilla/5.0")
//                .run();
//        String contentAsString = response.contentAsString();
//        String contentAsString2 = contentAsString.replaceAll("<[^>]*>", "").replace("&nbsp;", " ").replace("&amp;", "&")
//                .replace("&lt;", "<")
//                .replace("&gt;", ">")
//                .replace("&#x27;", "'");
//        List<String> sb = new ArrayList<>();
//        int maxLines = 300;
//        boolean stripped = false;
//        for (String s : contentAsString2.split("\n")) {
//            s = s.trim();
//            if (!s.isEmpty()) {
//                if (stripped) {
//                    sb.add(s);
//                } else {
//                    if (sb.size() > 3 && s.equals("Past Year") && sb.get(sb.size() - 1).equals("Past Month") && sb.get(sb.size() - 2).equals("Past Week")) {
//                        sb.clear();
//                        stripped = true;
//                    } else {
//                        sb.add(s);
//                    }
//                }
//            }
//        }
//        return sb.stream().limit(maxLines).collect(Collectors.joining("\n"));
//    }

    public static String webFetch(NaruTask task, String urlStr, String format, Integer timeoutSec) {
        if (NBlankable.isBlank(urlStr)) {
            return "Error: url is required";
        }
        String denied = deny(task, urlStr);
        if (denied != null) {
            return denied;
        }
        String fmt = (format == null || format.isBlank()) ? "markdown" : format.toLowerCase().trim();
        int tSec = (timeoutSec == null || timeoutSec <= 0) ? 30 : Math.min(timeoutSec, 120);

        boolean publicOnly = NaruTaskConfig.getBoolean(task, PUBLIC_ONLY_KEY, false);
        try {
            WebHttp.Page page = WebHttp.get(URI.create(urlStr.trim()), Duration.ofSeconds(tSec), uri -> {
                String refused = deny(task, uri.toString());
                if (refused == null && publicOnly) {
                    try {
                        if (WebHttp.isPrivate(uri.getHost())) {
                            refused = "Error: " + uri.getHost() + " is on a private network and cannot be read";
                        }
                    } catch (IOException e) {
                        refused = "Error: unknown host " + uri.getHost();
                    }
                }
                return refused;
            });
            if (page.status() < 200 || page.status() >= 300) {
                return String.format("StatusCode: non 2xx status code (%d GET %s)", page.status(), urlStr);
            }
            String body = page.body();
            if (!page.type().isEmpty() && !page.type().contains("html") && !page.type().contains("xml")) {
                return page.type().startsWith("text/") || page.type().contains("json") ? body
                        : "Error fetching " + urlStr + ": " + page.type() + " is not a readable page";
            }

            switch (fmt) {
                case "html":
                    return body;
                case "text":
                    return Parser.unescapeEntities(htmlToText(content(body, page.uri())), false).trim();
                case "markdown":
                default:
                    return Parser.unescapeEntities(htmlToMarkdown(content(body, page.uri())), false)
                            .replaceAll("\n( ?\n){2,}", "\n\n");
            }

        } catch (WebHttp.RefusedException e) {
            return e.getMessage();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Error fetching " + urlStr + ": interrupted";
        } catch (Exception e) {
            return "Error fetching " + urlStr + ": " + e.getMessage();
        }
    }

    /**
     * The web domain's single call into the session access policy (design hooks
     * #7/#8). Both the fetch and the search back end ask before any socket is
     * opened, so a denied URL never leaves the process.
     */
    private static String deny(NaruTask task, String url) {
        NaruResource resource = NaruResource.url(url);
        NaruAccessDecision decision = NaruAccessGuard.check(task, resource, NaruAction.FETCH);
        return decision.allowed() ? null : NaruAccessGuard.denyMessage(task, resource, NaruAction.FETCH, decision);
    }

    /** The page's main text, without the menus, forms and scripts that would use up the model's context. */
    private static String content(String html, URI address) {
        Document doc = Jsoup.parse(html, address.toString());
        doc.select("script,style,noscript,template,svg,nav,footer,form,button,iframe,.mw-editsection,sup.reference,"
                + "[role=navigation],.navbox,.noprint,.vector-dropdown,.vector-page-toolbar").remove();
        Element main = doc.selectFirst("main,[role=main]");
        if (main == null && doc.select("article").size() == 1) {
            main = doc.selectFirst("article");
        }
        if (main != null && main.text().length() > 200) {
            doc.body().empty().appendChild(main);
        }
        for (Element link : doc.select("a[href]")) {
            if (link.attr("href").startsWith("#") || link.text().isBlank()) {
                link.unwrap();
            } else {
                link.attr("href", link.absUrl("href"));
            }
        }
        // code keeps its indentation; elsewhere the source's own spacing means nothing
        for (Element element : doc.getAllElements()) {
            if (element.closest("pre") == null) {
                for (TextNode text : element.textNodes()) {
                    text.text(text.getWholeText().replaceAll("[ \\t\\u00a0]*\\R\\s*", "\n").replaceAll("[ \\t\\u00a0]+", " "));
                }
            }
        }
        doc.outputSettings().prettyPrint(false);
        return doc.outerHtml();
    }

    public static String htmlToText(String html) {
        if (html == null) return "";
        // Remove script and style tags
        String h = html.replaceAll("(?is)<script\\b[^<]*(?:(?!</script>)<[^<]*)*</script>", "");
        h = h.replaceAll("(?is)<style\\b[^<]*(?:(?!</style>)<[^<]*)*</style>", "");
        // Strip tags
        return h.replaceAll("<[^>]+>", "");
    }

    public static String htmlToMarkdown(String html) {
        if (html == null) return "";

        String title = "";
        Matcher mTitle = Pattern.compile("(?is)<title>(.*?)</title>").matcher(html);
        if (mTitle.find()) {
            title = mTitle.group(1).trim();
        }

        // Drop script and style
        String h = html.replaceAll("(?is)<script\\b[^<]*(?:(?!</script>)<[^<]*)*</script>", "");
        h = h.replaceAll("(?is)<style\\b[^<]*(?:(?!</style>)<[^<]*)*</style>", "");

        // Extract body if present
        Matcher mBody = Pattern.compile("(?is)<body[^>]*>(.*?)</body>").matcher(h);
        String body = mBody.find() ? mBody.group(1) : h;

        // Convert headings
        body = body.replaceAll("(?is)<h1[^>]*>(.*?)</h1>", "# $1\n\n");
        body = body.replaceAll("(?is)<h2[^>]*>(.*?)</h2>", "## $1\n\n");
        body = body.replaceAll("(?is)<h3[^>]*>(.*?)</h3>", "### $1\n\n");

        // Convert links <a href="...">text</a> -> [text](href)
        body = body.replaceAll("(?is)<a\\s+[^>]*href=[\"']([^\"']*)[\"'][^>]*>(.*?)</a>", "[$2]($1)");

        // Convert paragraphs
        body = body.replaceAll("(?is)<p(?:\\s[^>]*)?>(.*?)</p>", "$1\n\n");

        // Convert list items
        body = body.replaceAll("(?is)<li>(.*?)</li>", "-   $1\n");
        body = body.replaceAll("(?is)</?[uo]l[^>]*>", "\n");

        // Convert pre
        body = body.replaceAll("(?is)<pre[^>]*>(.*?)</pre>", "$1\n\n");

        // Strip any remaining tags
        body = body.replaceAll("<[^>]+>", "");

        // Format into blocks
        List<String> parts = new ArrayList<>();
        if (!title.isEmpty()) {
            parts.add(title);
        }
        for (String block : body.split("\n\n")) {
            String trimmed = block.trim();
            if (!trimmed.isEmpty()) {
                parts.add(trimmed);
            }
        }

        return String.join("\n\n", parts);
    }
}
