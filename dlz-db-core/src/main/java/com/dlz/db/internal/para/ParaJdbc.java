package com.dlz.db.internal.para;

import com.dlz.db.internal.inf.ISqlPara;
import com.dlz.db.model.Page;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.items.SqlItem;
import com.dlz.db.util.SqlUtil;
import com.dlz.db.option.*;
import lombok.Getter;

import java.io.Serializable;

public class ParaJdbc implements Serializable , ISqlPara, DbOptionAware{
    private static final long serialVersionUID = 8374167270612933157L;
    @Getter
    private final SqlItem sqlItem = new SqlItem();
    @Getter
    private Page<?> page;

    public void setPage(Page<?> page) {
        this.page = page;
    }
    @Getter
    private final Object[] paras;
    @Getter
    private DbOptions dbOptions = DbOptions.EMPTY;
    public ParaJdbc options(DbOptions options) {
        this.dbOptions = options == null ? DbOptions.EMPTY : options;
        return this;
    }

    public ParaJdbc(String sql,Object[] paras) {
        sqlItem.setSqlDeal(sql);
        this.paras = paras;
    }

    public JdbcItem jdbcSql() {
        if (this.getPage() == null) {
            return SqlUtil.dealJdbc(this,1);
        }
        return SqlUtil.dealJdbc(this,3);
    }
    public JdbcItem jdbcCnt() {
        return SqlUtil.dealJdbc(this,2);
    }
}
