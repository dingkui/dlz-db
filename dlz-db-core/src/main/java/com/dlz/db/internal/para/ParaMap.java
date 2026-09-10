package com.dlz.db.internal.para;

import com.dlz.db.exception.DbParameterException;
import com.dlz.db.internal.inf.IChained;
import com.dlz.db.internal.inf.ISqlPara;
import com.dlz.db.model.Page;
import com.dlz.db.internal.items.JdbcItem;
import com.dlz.db.internal.items.SqlItem;
import com.dlz.db.internal.holder.PojoCache;
import com.dlz.db.util.SqlUtil;
import com.dlz.kit.fn.DlzFn;
import com.dlz.kit.json.JSONMap;
import com.dlz.db.option.*;
import lombok.Getter;
import lombok.Setter;

import java.io.Serializable;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

public class ParaMap<ME extends ParaMap> implements Serializable , ISqlPara, IChained<ME>, DbOptionAware {
    private static final long serialVersionUID = 8374167270612933157L;
    @Getter
    private final SqlItem sqlItem = new SqlItem();
    @Getter
    @Setter
    private Page page;

    @Getter
    private final JSONMap para = new JSONMap();
    private final Set<String> scopedParaKeys = new HashSet<>();

    @Getter
    private DbOptions dbOptions = DbOptions.EMPTY;

    public ME options(DbOptions options) {
        this.dbOptions = options == null ? DbOptions.EMPTY : options;
        return me();
    }

    public ParaMap() {
    }
    public ParaMap(String sqlKey) {
        sqlItem.setSqlKey(sqlKey);
    }

    /** 用户参数不可占用框架保留前缀；字段名本身不受此限制。 */
    public static void checkUserPara(String key) {
        if (key != null && key.regionMatches(true, 0, "_dlz_", 0, 5)) {
            throw new DbParameterException("参数名不能使用框架保留前缀 _dlz_：" + key);
        }
    }

    /** 同时检查直接放入参数 Map 的用户值，已登记的内部绑定除外。 */
    public void validateUserParas() {
        for (String key : para.keySet()) {
            if (!scopedParaKeys.contains(key)) checkUserPara(key);
        }
    }

    /** 改写或批量构建只复制业务参数，内部绑定在目标构造器中重新生成。 */
    public void copyUserParasTo(ParaMap<?> target) {
        validateUserParas();
        para.forEach((key, value) -> {
            if (!scopedParaKeys.contains(key)) target.addPara(key, value);
        });
    }

    public void addScopedPara(String key, Object value) {
        addScopedParas(java.util.Collections.singletonMap(key, value));
    }

    /** 本次内部绑定独立登记，避免被后续业务参数覆盖。 */
    public void addScopedParas(Map<String, Object> values) {
        for (String key : values.keySet()) {
            if (para.containsKey(key) && !scopedParaKeys.contains(key)) {
                throw new DbParameterException("插件绑定键与已有参数冲突：" + key);
            }
        }
        para.putAll(values);
        scopedParaKeys.addAll(values.keySet());
    }

    /** 每次重建 SQL 前释放上一轮内部绑定，不影响调用方参数。 */
    public void clearScopedParas() {
        scopedParaKeys.forEach(para::remove);
        scopedParaKeys.clear();
    }

    /** 原生 SQL 只清理分页绑定，保留调用者预先组装的条件绑定。 */
    public void clearScopedParas(String prefix) {
        scopedParaKeys.removeIf(key -> {
            if (!key.startsWith(prefix)) return false;
            para.remove(key);
            return true;
        });
    }

    /** 条件绑定同名同值可共用，不同值必须由调用者改名。 */
    public void addConditionParas(Map<String, Object> values) {
        values.forEach((key, value) -> {
            checkUserPara(key);
            if (para.containsKey(key) && !java.util.Objects.deepEquals(para.get(key), value)) {
                throw new DbParameterException("条件参数同名但值不同，请使用不同参数名：" + key);
            }
        });
        values.forEach((key, value) -> {
            // 全局用户参数继续由调用者管理；条件自身的参数随本次构建清理。
            if (!para.containsKey(key)) addScopedPara(key, value);
        });
    }

    public ME addParas(Map<String, Object> map) {
        map.keySet().forEach(ParaMap::checkUserPara);
        for (String key : scopedParaKeys) {
            if (map.containsKey(key)) throw new DbParameterException("参数与本次插件绑定键冲突：" + key);
        }
        para.putAll(map);
        return me();
    }

    /**
     * 添加参数
     *
     * @param key
     * @param value
          */
    public ME addPara(String key, Object value) {
        checkUserPara(key);
        if (scopedParaKeys.contains(key)) throw new DbParameterException("参数与本次插件绑定键冲突：" + key);
		para.put(key, value);
        return (ME)me();
    }
    public <T> ME addPara(DlzFn<T, ?> column, Object value){
        return addPara(PojoCache.fnName(column),value);
    }

    public JdbcItem jdbcSql() {
        if (this.getPage() == null) {
            SqlUtil.dealParm(this,1);
        }else{
            SqlUtil.dealParm(this,3);
        }
        return SqlUtil.dealParmToJdbc(this);
    }
    public JdbcItem jdbcCnt() {
        SqlUtil.dealParm(this,2);
        return SqlUtil.dealParmToJdbc(this);
    }

    @Override
    public ME me() {
        return (ME)this;
    }
}
