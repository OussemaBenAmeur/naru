package net.thevpc.naru.ext.tools.web;

import net.thevpc.naru.api.agent.NaruSession;
import net.thevpc.naru.api.registry.NaruConfigKey;
import net.thevpc.naru.api.registry.NaruConfigKeyProvider;

import java.util.List;

/** The keys read by {@link WebSearchBackend} and {@link WebToolHelper}. */
public class NaruWebConfigKeysProvider implements NaruConfigKeyProvider {

    @Override
    public String name() {
        return "web";
    }

    @Override
    public List<NaruConfigKey> configKeys(NaruSession session) {
        return List.of(
                NaruConfigKey.of("websearch.engine",
                        "search service (default: the first configured one, else DuckDuckGo summaries and Wikipedia)")
                        .withValues("searxng", "tavily", "brave", "wikipedia", "duckduckgo"),
                NaruConfigKey.of("websearch.searxng.url",
                        "root of a SearXNG server with the JSON format enabled"),
                NaruConfigKey.of("websearch.tavily.apikey",
                        "Tavily API key"),
                NaruConfigKey.of("websearch.brave.apikey",
                        "Brave Search API key"),
                NaruConfigKey.of("websearch.wikipedia.url",
                        "MediaWiki API address (default https://en.wikipedia.org/w/api.php)"),
                NaruConfigKey.of(WebToolHelper.PUBLIC_ONLY_KEY,
                        "refuse to fetch this machine and private networks (default false)").withValues("true", "false")
        );
    }
}
