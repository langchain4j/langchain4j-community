package dev.langchain4j.community.web.search.tinyfish;

import java.util.List;

/**
 * Response of {@code POST https://api.fetch.tinyfish.ai}. Pages that could not be read are listed in
 * {@code errors} instead of failing the whole request.
 */
class TinyFishFetchResponse {

    private List<Page> results;
    private List<Error> errors;

    TinyFishFetchResponse() {}

    public List<Page> getResults() {
        return results;
    }

    public List<Error> getErrors() {
        return errors;
    }

    static class Page {

        private String url;
        private String finalUrl;
        private String text;

        Page() {}

        public String getUrl() {
            return url;
        }

        public String getFinalUrl() {
            return finalUrl;
        }

        public String getText() {
            return text;
        }
    }

    static class Error {

        private String url;
        private String error;

        Error() {}

        public String getUrl() {
            return url;
        }

        public String getError() {
            return error;
        }
    }
}
