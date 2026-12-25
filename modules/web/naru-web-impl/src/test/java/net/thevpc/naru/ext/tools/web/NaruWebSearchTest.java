package net.thevpc.naru.ext.tools.web;

import com.sun.net.httpserver.HttpServer;
import net.thevpc.naru.api.access.NaruAccessEffect;
import net.thevpc.naru.api.access.NaruAction;
import net.thevpc.naru.api.access.NaruPermissionRule;
import net.thevpc.naru.api.access.NaruResourceType;
import net.thevpc.naru.api.agent.NaruSession;
import net.thevpc.naru.api.agent.NaruWorkspace;
import net.thevpc.naru.api.task.NaruTask;
import net.thevpc.naru.api.task.NaruTaskSpec;
import net.thevpc.naru.impl.interaction.NaruStreamInteraction;
import net.thevpc.nuts.Nuts;
import net.thevpc.nuts.elem.NElement;
import net.thevpc.nuts.io.NPath;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

/** Search services and page reading, against a local server. Nothing leaves the machine. */
public class NaruWebSearchTest {
    private final List<String> asked = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private String base;
    private NaruSession session;
    private NaruTask task;

    @BeforeEach
    public void start() throws Exception {
        Nuts.require();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        server.start();
        NPath dir = NPath.ofTempFolder("naru-web-search-" + System.nanoTime());
        NaruWorkspace agent = NaruWorkspace.of();
        agent.projectDirectory(dir);
        session = agent.newSession().sessionDir(dir).interaction(new NaruStreamInteraction(o -> {
        })).build();
        task = session.newTask(NaruTaskSpec.of());
    }

    @AfterEach
    public void stop() {
        server.stop(0);
    }

    private void serve(String path, int status, String type, String body, String... header) {
        server.createContext(path, exchange -> {
            asked.add(exchange.getRequestURI().toString());
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", type);
            if (header.length == 2) {
                exchange.getResponseHeaders().set(header[0], header[1]);
            }
            exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
    }

    @Test
    public void searxngResultsBecomeNumberedLinks() {
        serve("/search", 200, "application/json", "{\"results\":[{\"title\":\"Waves\",\"url\":\"https://a.example/w\",\"content\":\"How <b>waves</b> move\"},"
                + "{\"title\":\"No address\"},{\"title\":\"Sound\",\"url\":\"https://b.example/s\"}]}");
        task.setTaskEnv("websearch.searxng.url", NElement.of(base + "/"));
        assertEquals("1. Waves\n   https://a.example/w\n   How waves move\n2. Sound\n   https://b.example/s", WebToolHelper.searchWeb(task, "sound & waves"));
        assertEquals(List.of("/search?format=json&q=sound+%26+waves"), asked);
    }

    @Test
    public void wikipediaTitlesBecomeAddresses() {
        serve("/w/api.php", 200, "application/json", "{\"query\":{\"search\":[{\"title\":\"Sound wave\",\"snippet\":\"a <span>wave</span>\"}]}}");
        task.setTaskEnv("websearch.engine", NElement.of("wikipedia"));
        task.setTaskEnv("websearch.wikipedia.url", NElement.of(base + "/w/api.php"));
        assertEquals("1. Sound wave\n   " + base + "/wiki/Sound_wave\n   a wave", WebToolHelper.searchWeb(task, "sound"));
    }

    @Test
    public void searchProblemsAreAnswersTheModelCanUse() {
        serve("/search", 500, "text/plain", "broken");
        task.setTaskEnv("websearch.searxng.url", NElement.of(base));
        assertTrue(WebToolHelper.searchWeb(task, "x").startsWith("Error searching the web: "));
        task.setTaskEnv("websearch.engine", NElement.of("tavily"));
        assertTrue(WebToolHelper.searchWeb(task, "x").contains("not configured"));
        task.setTaskEnv("websearch.engine", NElement.of("nonsense"));
        assertTrue(WebToolHelper.searchWeb(task, "x").contains("unknown websearch.engine"));
    }

    @Test
    public void pagesAreReadWithoutMenusAndScripts() {
        serve("/page", 200, "text/html; charset=utf-8", "<html><head><title>T</title><script>bad()</script></head><body><nav>Menu</nav><h1>Caf&eacute;</h1><p>a &lt; b</p></body></html>");
        String page = WebToolHelper.webFetch(task, base + "/page", null, 5);
        assertEquals("T\n\n# Café\n\na < b", page);
        serve("/long", 200, "text/html", "<title>T</title><div>Sidebar</div><main><h2>Waves</h2><p>\n\t <a href='#top'>up</a> See <a href='/s'>sound</a>. "
                + "word ".repeat(60) + "</p></main>");
        String main = WebToolHelper.webFetch(task, base + "/long", null, 5);
        assertTrue(main.startsWith("T\n\n## Waves\n\nup See [sound](" + base + "/s). word"), main);
        assertFalse(main.contains("Sidebar"));
        serve("/code", 200, "text/html", "<p>Run   it:</p><pre>if x:\n    go(1 &lt; 2)</pre><p>end</p>");
        assertEquals("Run it:\n\nif x:\n    go(1 < 2)\n\nend", WebToolHelper.webFetch(task, base + "/code", null, 5));
        serve("/file", 200, "application/zip", "PK");
        assertTrue(WebToolHelper.webFetch(task, base + "/file", null, 5).contains("not a readable page"));
    }

    @Test
    public void redirectsAreCheckedLikeTheFirstAddress() {
        serve("/secret", 200, "text/html", "<p>secret</p>");
        serve("/go", 302, "text/plain", "", "Location", "/secret");
        assertTrue(WebToolHelper.webFetch(task, base + "/go", null, 5).contains("secret"));
        asked.clear();
        session.accessPolicy().putRule(new NaruPermissionRule().id("no-secret").resourceType(NaruResourceType.URL)
                .patterns("**secret**").actions(NaruAction.FETCH).effect(NaruAccessEffect.DENY));
        assertTrue(WebToolHelper.webFetch(task, base + "/go", null, 5).startsWith("ERROR: permission denied"));
        assertEquals(List.of("/go"), asked);
    }

    @Test
    public void publicOnlyRefusesPrivateAddresses() throws Exception {
        serve("/page", 200, "text/html", "<p>local</p>");
        task.setTaskEnv(WebToolHelper.PUBLIC_ONLY_KEY, NElement.of(true));
        assertTrue(WebToolHelper.webFetch(task, base + "/page", null, 5).contains("private network"));
        assertEquals(List.of(), asked);
        for (String host : List.of("10.0.0.1", "192.168.1.1", "172.16.0.1", "169.254.169.254", "100.100.1.1", "0.0.0.0", "::1", "fd00::1", "fe80::1")) {
            assertTrue(WebHttp.isPrivate(host), host);
        }
        for (String host : List.of("93.184.216.34", "100.128.0.1", "2606:4700::1111")) {
            assertFalse(WebHttp.isPrivate(host), host);
        }
        assertTrue(WebToolHelper.webFetch(task, "file:///etc/hostname", null, 5).startsWith("Error fetching"));
    }
}
