package vn.doancnpm.catalog.domain;

/** Whole VND: never accept floating-point or silently overflow a stored BIGINT. */
public final class Money {
    private Money() {}
    public static long parse(String digits) {
        if(digits==null || !digits.matches("0|[1-9][0-9]{0,18}")) throw new IllegalArgumentException("Invalid VND digits");
        return Long.parseLong(digits);
    }
    public static String format(long value) {
        if(value<0) throw new IllegalArgumentException("Negative VND");
        return Long.toString(value);
    }
    public static long add(long left,long right) {return Math.addExact(left,right);}
    public static long multiply(long value,int quantity) {return Math.multiplyExact(value,quantity);}
}
