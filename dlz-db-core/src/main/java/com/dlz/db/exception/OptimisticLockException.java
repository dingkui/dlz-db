package com.dlz.db.exception;

/** 乐观更新未命中；可能是版本、权限、租户或其他定位条件不匹配。 */
public class OptimisticLockException extends DbException {
    private static final long serialVersionUID=1L;
    public OptimisticLockException(String table) {
        super("乐观更新未命中，请重新读取并确认数据："+table,1004);
    }
}
