package dev.langchain4j.community.web.search.automatio;

import java.util.List;

class AutomatioSearchResponse {

    private boolean success;
    private String error;
    private Data data;

    public boolean isSuccess() {
        return success;
    }

    public String getError() {
        return error;
    }

    public Data getData() {
        return data;
    }

    List<Result> results() {
        return data == null || data.getResults() == null ? List.of() : data.getResults();
    }

    static class Data {

        private List<Result> results;

        public List<Result> getResults() {
            return results;
        }
    }

    static class Result {

        private String title;
        private String url;
        private String description;
        private String date;

        public String getTitle() {
            return title;
        }

        public String getUrl() {
            return url;
        }

        public String getDescription() {
            return description;
        }

        public String getDate() {
            return date;
        }
    }
}
