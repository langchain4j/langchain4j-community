package dev.langchain4j.community.web.search.octen;

import java.util.List;

class OctenSearchRequest {

    private final String query;
    private final Integer count;
    private final List<String> language;
    private final String safesearch;
    private final String resultType;
    private final String timeRange;
    private final List<String> includeDomains;
    private final List<String> excludeDomains;
    private final FullContent fullContent;

    private OctenSearchRequest(Builder builder) {
        this.query = builder.query;
        this.count = builder.count;
        this.language = builder.language;
        this.safesearch = builder.safesearch;
        this.resultType = builder.resultType;
        this.timeRange = builder.timeRange;
        this.includeDomains = builder.includeDomains;
        this.excludeDomains = builder.excludeDomains;
        this.fullContent = Boolean.TRUE.equals(builder.fullContent) ? new FullContent(true) : null;
    }

    static Builder builder() {
        return new Builder();
    }

    public String getQuery() {
        return query;
    }

    public Integer getCount() {
        return count;
    }

    public List<String> getLanguage() {
        return language;
    }

    public String getSafesearch() {
        return safesearch;
    }

    public String getResultType() {
        return resultType;
    }

    public String getTimeRange() {
        return timeRange;
    }

    public List<String> getIncludeDomains() {
        return includeDomains;
    }

    public List<String> getExcludeDomains() {
        return excludeDomains;
    }

    public FullContent getFullContent() {
        return fullContent;
    }

    static class FullContent {

        private final Boolean enable;

        FullContent(Boolean enable) {
            this.enable = enable;
        }

        public Boolean getEnable() {
            return enable;
        }
    }

    static class Builder {
        private String query;
        private Integer count;
        private List<String> language;
        private String safesearch;
        private String resultType;
        private String timeRange;
        private List<String> includeDomains;
        private List<String> excludeDomains;
        private Boolean fullContent;

        Builder query(String query) {
            this.query = query;
            return this;
        }

        Builder count(Integer count) {
            this.count = count;
            return this;
        }

        Builder language(List<String> language) {
            this.language = language;
            return this;
        }

        Builder safesearch(String safesearch) {
            this.safesearch = safesearch;
            return this;
        }

        Builder resultType(String resultType) {
            this.resultType = resultType;
            return this;
        }

        Builder timeRange(String timeRange) {
            this.timeRange = timeRange;
            return this;
        }

        Builder includeDomains(List<String> includeDomains) {
            this.includeDomains = includeDomains;
            return this;
        }

        Builder excludeDomains(List<String> excludeDomains) {
            this.excludeDomains = excludeDomains;
            return this;
        }

        Builder fullContent(Boolean fullContent) {
            this.fullContent = fullContent;
            return this;
        }

        OctenSearchRequest build() {
            return new OctenSearchRequest(this);
        }
    }
}
