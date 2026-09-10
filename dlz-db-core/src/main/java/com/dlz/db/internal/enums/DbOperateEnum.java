package com.dlz.db.internal.enums;

import com.dlz.db.internal.condition.Condition;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.util.DbConvertUtil;
import com.dlz.db.util.SqlUtil;
import com.dlz.kit.exception.SystemException;

import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.util.ValUtil;
import lombok.AllArgsConstructor;

import java.util.regex.Pattern;

@AllArgsConstructor
public enum DbOperateEnum {
    isNull("#n IS NULL"),//为空
    isNotNull("#n IS NOT NULL"),//不为空
    eq("#n = #{#k}"),
    lt("#n < #{#k}"),//小于
    le("#n <= #{#k}"),//小于等于
    gt("#n > #{#k}"),//大于
    ge("#n >= #{#k}"),//大于等于
    ne("#n <> #{#k}"),//不等于
    in("#n IN (${#k})"),
    notIn("#n NOT IN (${#k})"),
    like("#n LIKE #{#k}"),//like:%xxx%
    likeLeft("#n LIKE #{#k}"),//左like:xxx%
    likeRight("#n LIKE #{#k}"),//右like：%xxx
    notLike("#n NOT LIKE #{#k}"),//不like
    between("#n BETWEEN #{#k1} AND #{#k2}"),//BETWEEN 值1 AND 值2
    notBetween("#n NOT BETWEEN #{#k1} AND #{#k2}");//BETWEEN 值1 AND 值2
    public final String _sql;
    private final static Pattern patternKey = Pattern.compile("#k");



    private String mkSql(String dbn, String key, String tableName) {
        String name=tableName==null ? DbConvertUtil.toDbName(dbn) : PojoCache.resolveColumn(tableName,dbn);
        DbConvertUtil.validateDbName(name,"列名");
        final String dbnSql = this._sql.replace("#n",name);
        return key == null ? dbnSql : patternKey.matcher(dbnSql).replaceAll(key);
    }

    private Condition paraZero(String dbn,String tableName) {
        Condition condition = new Condition(tableName);
        condition.setRunSql(mkSql(dbn, null, tableName));
        return condition;
    }

    private Condition paraOne(String dbn, Object value, String tableName) {
        String key = KeyUtil.getKeyName(this + "_");
        Condition condition = new Condition(tableName);
        condition.addScopedPara(key, tableName==null || this==like || this==notLike || this==likeLeft || this==likeRight?value:DbConvertUtil.getVal4Db(tableName, dbn, value));
        condition.setRunSql(mkSql(dbn, key, tableName));
        if (this==eq && value!=null) condition.equalityColumn(tableName==null ? DbConvertUtil.toDbName(dbn) : PojoCache.resolveColumn(tableName,dbn));
        return condition;
    }

    private Condition paraTwo(String dbn, Object value, String tableName) {
        String key = KeyUtil.getKeyName(this + "_");
        Object[] array = ValUtil.toArray(value);
        if (array.length < 2) {
            throw new SystemException("参数有误，需要有2个值：" + this);
        }
        Condition condition = new Condition(tableName);
        String key1 = key + "1";
        String key2 = key + "2";
        condition.addScopedPara(key1, tableName==null?array[0]:DbConvertUtil.getVal4Db(tableName, dbn, array[0]));
        condition.addScopedPara(key2, tableName==null?array[1]:DbConvertUtil.getVal4Db(tableName, dbn, array[1]));
        condition.setRunSql(mkSql(dbn, key, tableName));
        return condition;
    }

    private Condition paraIn(String dbn, Object value,String tableName) {
        String key = KeyUtil.getKeyName(this + "_");
        Condition condition = new Condition(tableName);
        condition.setRunSql(mkSql(dbn, key, tableName));
        if (value instanceof String) {
            String v = (String) value;
            if (v.startsWith("sql:")) {
                condition.addScopedPara(key, DbConvertUtil.requireSqlExpression(v.substring(4)));
                return condition;
            }
        }
        condition.addScopedPara(key, SqlUtil.getSqlInStr(value));
        return condition;
    }


    public <T> Condition mk(DlzFn<T, ?> dbn, Object value, String tableName) {
        return mk(PojoCache.fnName(tableName,dbn), value, tableName);
    }

    public Condition mk(String dbn, Object value, String tableName) {
        switch (this) {
            case like:
            case notLike:
                return paraOne(dbn, "%" + value + "%", tableName);
            case likeLeft:
                return paraOne(dbn, "%" + value, tableName);
            case likeRight:
                return paraOne(dbn, value + "%", tableName);

            case between:
            case notBetween:
                return paraTwo(dbn, value, tableName);
            case isNull:
            case isNotNull:
                return paraZero(dbn,tableName);
            case in:
            case notIn:
                return paraIn(dbn, value,tableName);
            default:
                return paraOne(dbn, value, tableName);
        }
    }
}
