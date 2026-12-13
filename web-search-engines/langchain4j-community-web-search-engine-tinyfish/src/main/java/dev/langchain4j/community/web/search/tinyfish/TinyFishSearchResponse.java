package dev.langchain4j.community.web.search.tinyfish;

import java.util.List;

/**
 * Response of {@code GET https://api.search.tinyfish.ai}.
 */
class TinyFishSearchResponse {

    private String query;
    private List<TinyFishSearchResult> results;
    private Integer totalResults;
    private Integer page;

    TinyFishSearchResponse() {}

    public String getQuery() {
        return query;
    }

    public List<TinyFishSearchResult> getResults() {
        return results;
    }

    public Integer getTotalResults() {
        return totalResults;
    }

    public Integer getPage() {
        return page;
    }
}
