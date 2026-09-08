package com.dlz.db.wrapper;

import com.dlz.db.internal.inf.ICondAddByLambda;
import com.dlz.db.internal.inf.IExecutorDelete;
import com.dlz.db.internal.inf.ISqlQuery;
import com.dlz.db.internal.para.APojoQuery;

import com.dlz.db.internal.condition.Condition;
import com.dlz.db.internal.holder.SqlRunThreadHolder;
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
        try {
            // 内层删除器共享选项及完整条件，逻辑改写与物理执行均只生成一次 Bean 条件。
            return withBeanWhere(() -> getPm().execute());
        } finally {
            // Bean 构建可能在进入内层 execute 前失败，此时也要清理一次性删除设置。
            SqlRunThreadHolder.removeLogicDeleteSetting();
        }
    }

    @Override
    public PojoDelete<T> me() {
        return this;
    }

    public int physical(){
        return this.ignoreLogicDelete(true).execute();
    }
}
