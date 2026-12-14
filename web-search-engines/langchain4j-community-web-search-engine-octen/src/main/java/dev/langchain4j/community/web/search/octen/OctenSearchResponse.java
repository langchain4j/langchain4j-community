package dev.langchain4j.community.web.search.octen;

import java.util.List;

class OctenSearchResponse {

    private Integer code;
    private String msg;
    private String requestId;
    private Data data;

    OctenSearchResponse() {}

    public Integer getCode() {
        return code;
    }

    public String getMsg() {
        return msg;
    }

    public String getRequestId() {
        return requestId;
    }

    public Data getData() {
        return data;
    }

    static class Data {

        private List<OctenSearchResult> results;

        Data() {}

        public List<OctenSearchResult> getResults() {
            return results;
        }
    }
}
