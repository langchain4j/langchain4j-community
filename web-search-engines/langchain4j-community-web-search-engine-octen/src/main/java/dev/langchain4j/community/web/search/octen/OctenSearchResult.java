package dev.langchain4j.community.web.search.octen;

class OctenSearchResult {

    private String title;
    private String url;
    private String highlight;
    private String fullContent;
    private String authors;
    private String timePublished;

    OctenSearchResult() {}

    public String getTitle() {
        return title;
    }

    public String getUrl() {
        return url;
    }

    public String getHighlight() {
        return highlight;
    }

    public String getFullContent() {
        return fullContent;
    }

    public String getAuthors() {
        return authors;
    }

    public String getTimePublished() {
        return timePublished;
    }
}
