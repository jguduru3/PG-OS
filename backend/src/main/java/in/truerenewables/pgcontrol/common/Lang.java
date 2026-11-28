package in.truerenewables.pgcontrol.common;

public enum Lang {
    en, te, hi;

    public static Lang of(String code) {
        if (code == null) return en;
        try { return Lang.valueOf(code.toLowerCase()); } catch (IllegalArgumentException e) { return en; }
    }
}
