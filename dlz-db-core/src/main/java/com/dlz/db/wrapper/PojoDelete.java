package com.dlz.db.wrapper;

import com.dlz.db.internal.inf.ICondAddByLambda;
import com.dlz.db.internal.inf.IExecutorDelete;
import com.dlz.db.internal.inf.ISqlQuery;
import com.dlz.db.internal.para.APojoQuery;

import com.dlz.db.internal.condition.Condition;
import com.dlz.db.option.DbOptions;
import com.dlz.db.internal.items.JdbcItem;
import java.util.function.Supplier;


/**
 * 删除语句生成器
 *
 * @author dk
 */
public class PojoDelete<T> extends APojoQuery<PojoDelete<T>,T, TableDelete> implements
        ISqlQuery<PojoDelete<T>>,
        ICondAddByLambda<PojoDelete<T>, T>,
        IExecutorDelete<PojoDelete<T>> {
    public PojoDelete(Class<T> beanClass) {
        super(beanClass);
        setPm(new TableDelete(getTableName()));
    }

    /** Bean 条件只参与本次构建，预览、重复执行和异常均不污染显式条件。 */
    private <R> R withBeanWhere(Supplier<R> action) {
        Condition original = where();
        try {
            getPm().where(original);
            generatWithBean();
            return action.get();
        } finally {
            getPm().where(original);
        }
    }

    @Override
    public JdbcItem jdbcSql() {
        return withBeanWhere(() -> getPm().jdbcSql());
    }

    @Override
    public int execute() {
        return withBeanWhere(() -> getPm().execute());
    }

    @Override
    public PojoDelete<T> me() {
        return this;
    }

    public int physical(){
        DbOptions previous=getDbOptions();
        try { return ignoreLogicDelete(true).execute(); }
        finally { options(previous); }
    }
}
