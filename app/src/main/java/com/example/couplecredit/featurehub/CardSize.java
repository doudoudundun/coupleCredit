package com.example.couplecredit.featurehub;

public enum CardSize {
    S,
    M,
    L;

    public CardSize next() {
        switch (this) {
            case S:
                return M;
            case M:
                return L;
            default:
                return S;
        }
    }
}
