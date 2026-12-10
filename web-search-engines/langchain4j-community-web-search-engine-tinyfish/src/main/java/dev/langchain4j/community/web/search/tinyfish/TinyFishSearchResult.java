package dev.langchain4j.community.web.search.tinyfish;

import java.util.List;

/**
 * One entry of {@code results[]}. {@code date} and {@code publisher} come with news results;
 * {@code authors}, {@code venue}, {@code year}, {@code citedByCount} and {@code pdfUrl} with research papers.
 */
class TinyFishSearchResult {

    private Integer position;
    private String siteName;
    private String title;
    private String snippet;
    private String url;
    private String date;
    private String publisher;
    private List<String> authors;
    private String venue;
    private Integer year;
    private Integer citedByCount;
    private String pdfUrl;

    TinyFishSearchResult() {}

    public Integer getPosition() {
        return position;
    }

    public String getSiteName() {
        return siteName;
    }

    public String getTitle() {
        return title;
    }

    public String getSnippet() {
        return snippet;
    }

    public String getUrl() {
        return url;
    }

    public String getDate() {
        return date;
    }

    public String getPublisher() {
        return publisher;
    }

    public List<String> getAuthors() {
        return authors;
    }

    public String getVenue() {
        return venue;
    }

    public Integer getYear() {
        return year;
    }

    public Integer getCitedByCount() {
        return citedByCount;
    }

    public String getPdfUrl() {
        return pdfUrl;
    }
}
