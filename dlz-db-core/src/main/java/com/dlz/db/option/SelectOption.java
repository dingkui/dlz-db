package com.dlz.db.option;

import com.dlz.db.option.point.DeletedDataPoint;
import com.dlz.db.option.point.SelectLockPoint;
import com.dlz.db.option.point.context.CrudContext;
import com.dlz.db.option.point.context.DeletedDataMode;
import com.dlz.db.option.point.context.SelectLockMode;

/** 查询操作内置选项。 */
public class SelectOption implements DbOption {
    // 保留此前自动计算的序列化版本号。
    private static final long serialVersionUID = 1281712352749651934L;
    public static final SelectOption INCLUDE_DELETED = new IncludeDeletedOption();
    public static final SelectOption FOR_UPDATE = new ForUpdateOption();

    private final String key;
    private final String name;

    private SelectOption(String key, String name) {
        this.key = key;
        this.name = name;
    }

    @Override
    public String key() {
        return key;
    }

    @Override
    public boolean supports(DbOperation operation) {
        return operation == DbOperation.SELECT;
    }

    @Override
    public String toString() {
        return name;
    }

    private static final class IncludeDeletedOption extends SelectOption implements DeletedDataPoint {
        private static final long serialVersionUID = -6526154241376163434L;
        private Object readResolve() { return INCLUDE_DELETED; }
        private IncludeDeletedOption() {
            super("select.deleted", "INCLUDE_DELETED");
        }

        @Override
        public DeletedDataMode chooseDeletedData(CrudContext context) {
            return DeletedDataMode.INCLUDE;
        }
    }

    private static final class ForUpdateOption extends SelectOption implements SelectLockPoint {
        private static final long serialVersionUID = -3443768029217521318L;
        private Object readResolve() { return FOR_UPDATE; }
        private ForUpdateOption() {
            super("select.lock", "FOR_UPDATE");
        }

        @Override
        public SelectLockMode chooseSelectLock(CrudContext context) {
            return SelectLockMode.FOR_UPDATE;
        }
    }
}
