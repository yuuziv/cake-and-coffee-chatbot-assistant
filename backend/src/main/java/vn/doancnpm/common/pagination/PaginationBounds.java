package vn.doancnpm.common.pagination;

/** JPA setFirstResult supports a nonnegative int offset, independently of the page's int type. */
public final class PaginationBounds {
    private PaginationBounds() {}
    public static boolean valid(int page,int size) {
        return page>=0 && size>=1 && size<=100 && (long)page*size<=Integer.MAX_VALUE;
    }
}
