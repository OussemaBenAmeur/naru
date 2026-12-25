package net.thevpc.naru.ext.tools.web;

import net.thevpc.naru.api.model.NaruToolDefinition;
import net.thevpc.naru.api.model.NaruToolDefinitionFunction;
import net.thevpc.naru.api.registry.NaruToolCallContext;
import net.thevpc.naru.api.registry.NaruToolParameter;
import net.thevpc.naru.api.registry.NaruToolTags;
import net.thevpc.naru.api.task.NaruTask;
import net.thevpc.naru.api.registry.DefaultNaruTool;
import net.thevpc.nuts.text.NText;

public class WebSearchTool extends DefaultNaruTool {

    public WebSearchTool() {
        super("web_search", new String[]{NaruToolTags.NETWORK});
    }

    @Override
    public NText getDescription(NaruTask task) {
        return NText.ofPlain("Searches the web and returns page titles, addresses and short extracts. Read a page with web_fetch before relying on it.");
    }

    @Override
    public NaruToolDefinition getDefinition(NaruTask task) {
        return new NaruToolDefinitionFunction(
                name(),
                getDescription(task),
                NaruToolParameter.string("query", "A few keywords, not a full sentence", true).build()
        );
    }

    @Override
    public String execute(NaruToolCallContext context) {
        String query = context.stringArg("query").onBlankEmpty().orNull();
        return WebToolHelper.searchWeb(context.task(),query);
    }
}
