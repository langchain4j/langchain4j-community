package dev.langchain4j.community.web.search.tinyfish;

import java.util.List;

/**
 * Body of {@code POST https://api.fetch.tinyfish.ai}.
 */
class TinyFishFetchRequest {

    private final List<String> urls;
    private final String format;

    TinyFishFetchRequest(List<String> urls, String format) {
        this.urls = urls;
        this.format = format;
    }

    public List<String> getUrls() {
        return urls;
    }

    public String getFormat() {
        return format;
    }
}
