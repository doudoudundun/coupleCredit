package com.example.couplecredit.diary;

/** Identifies one immutable month/filter query while newer user choices supersede it. */
public final class DiaryQueryGate {
    public static final class Query {
        public final String month;
        public final String authorScope;
        private Query(String month, String authorScope) {
            this.month = month;
            this.authorScope = authorScope;
        }
    }

    private Query current;

    public Query begin(String month, String authorScope) {
        current = new Query(month, authorScope);
        return current;
    }

    public Query current() {
        return current;
    }

    public boolean isCurrent(Query query) {
        return query != null && query == current;
    }
}
