package dev.langchain4j.community.web.search.automatio;

class AutomatioSearchRequest {

    private final String query;
    private final String country;
    private final String language;

    AutomatioSearchRequest(String query, String country, String language) {
        this.query = query;
        this.country = country;
        this.language = language;
    }

    public String getQuery() {
        return query;
    }

    public String getCountry() {
        return country;
    }

    public String getLanguage() {
        return language;
    }
}
