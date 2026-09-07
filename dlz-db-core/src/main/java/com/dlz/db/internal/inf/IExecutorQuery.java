package com.dlz.db.internal.inf;

import com.dlz.db.internal.mapper.name.IConvertorToFieldName;
import com.dlz.db.internal.mapper.name.NameConvertNative;
import com.dlz.db.model.Page;
import com.dlz.db.model.ResultMap;
import com.dlz.db.internal.holder.DBHolder;
import com.dlz.db.internal.holder.SqlRunThreadHolder;

import java.util.List;
import com.dlz.db.option.*;
import java.util.ArrayList;

/**
 * 查询执行器：把构造器渲染出的 SQL 真正交给数据库执行，并按期望类型返回结果。
 *
 * <p><b>命名规则（重要，易错）</b>：
 * <ul>
 *   <li>{@code queryOne / queryList / queryPage}（不带参或带 {@link IConvertorToFieldName}）→ 返回 {@link ResultMap}；</li>
 *   <li>{@code queryXxx(Class)} → 返回指定 Bean 类型；</li>
 *   <li>{@code queryStr / queryLong / queryInt / queryDouble} 及其 List 版本 → 返回单列标量；</li>
 *   <li>{@code count()} → 返回匹配记录数。</li>
 * </ul>
 *
 * <p>{@code IConvertorToFieldName} 参数用于本次查询临时覆盖默认"列名→属性名"转换策略
 * （例如禁用下划线转驼峰），作为 Option 保存在当前查询上，执行期间生效；不会被其他查询消耗。
 */
public interface IExecutorQuery<ME extends IExecutorQuery> extends ISqlPara ,IChained<ME>, DbOptionAware{
    /** 当前绑定的分页对象（由分页构造器设置）。 */
    Page<?> getPage();

    /** 由分页构造器调用，注入分页对象。业务代码通常不直接调用。 */
    void setPage(Page<?> page);

    ME options(DbOptions options);

    default ME options(DbOption... options) {
        return options(DbOptions.resolve(DbOperation.SELECT, options));
    }

    /** 转换规则属于当前查询；重复设置覆盖旧规则，null 恢复默认。 */
    default ME convert(IConvertorToFieldName convertor) {
        List<DbOption> options = new ArrayList<>(getDbOptions().asList());
        options.removeIf(option -> option instanceof ConvertOption);
        if (convertor != null) options.add(new ConvertOption(convertor));
        return options(DbOptions.resolve(DbOperation.SELECT, options.toArray(new DbOption[0])));
    }

    default ME convertNative() {
        return convert(new NameConvertNative());
    }
    /**
     * 查询单条，返回 {@link ResultMap}（支持 {@code getStr("a.b.c")} 深度取值）。
     * <p>严格模式：无结果返回 {@code null}；多条结果抛出非唯一结果异常。</p>
     * <pre>ResultMap row = ...queryOne();</pre>
     */
    default ResultMap queryOne() {
        return DBHolder.doDb(this, s->s.getMap(this, true));
    }

    /**
     * 查询第一条结果，返回 {@link ResultMap}。
     * <p>非严格模式：无结果返回 {@code null}；多条结果返回第一条。</p>
     */
    default ResultMap queryFirst() {
        return DBHolder.doDb(this, s->s.getMap(this, false));
    }

    /** 查询列表，返回 {@link ResultMap} 列表。 */
    default List<ResultMap> queryList() {
        return DBHolder.doDb(this, s->s.getMapList(this));
    }

    /** 分页查询，返回 {@link ResultMap} 分页（附带总数、页号等）。 */
    default Page<ResultMap> queryPage() {
        return DBHolder.doDb(this, s->s.getPage(this));
    }

    /**
     * 查询单条并映射为指定 Bean。
     * <p>严格模式：无结果返回 {@code null}；多条结果抛出非唯一结果异常。</p>
     * <pre>User u = ...queryOne(User.class);</pre>
     */
    default <T> T queryOne(Class<T> tClass) {
        return DBHolder.doDb(this, s->s.getBean(this,tClass, true));
    }

    /**
     * 查询第一条结果并映射为指定 Bean。
     * <p>非严格模式：无结果返回 {@code null}；多条结果返回第一条。</p>
     */
    default <T> T queryFirst(Class<T> tClass) {
        return DBHolder.doDb(this, s->s.getBean(this,tClass, false));
    }

    /** 查询列表并映射为指定 Bean 列表。 */
    default <T> List<T> queryList(Class<T> tClass) {
        return DBHolder.doDb(this, s->s.getBeanList(this,tClass));
    }

    /** 分页查询并映射为指定 Bean 分页。 */
    default <T> Page<T> queryPage(Class<T> tClass) {
        return DBHolder.doDb(this, s->s.getPage(this,tClass));
    }


    /** 使用调用方已经查询的总数分页，适用于特殊 SQL 或专门优化的统计。 */
    default Page<ResultMap> queryPage(long total) {
        if (total < 0) throw new IllegalArgumentException("总数不能小于零");
        return DBHolder.doDb(this, s -> s.getPage(this, total));
    }

    /** 使用显式总数分页并映射为指定 Bean。 */
    default <T> Page<T> queryPage(Class<T> tClass, long total) {
        if (total < 0) throw new IllegalArgumentException("总数不能小于零");
        return DBHolder.doDb(this, s -> s.getPage(this, tClass, total));
    }
    /** 查询单值字符串（通常 SELECT 单列单行）。 */
    default String queryStr() {
        return DBHolder.doDb(this, s->s.getStr(this));
    }

    /** 查询字符串列表（单列多行）。 */
    default List<String> queryStrList() {
        return DBHolder.doDb(this, s->s.getStrList(this));
    }

    /** 查询单值 Long。 */
    default Long queryLong() {
        return DBHolder.doDb(this, s->s.getLong(this));
    }

    /** 查询 Long 列表（单列多行）。 */
    default List<Long> queryLongList() {
        return DBHolder.doDb(this, s->s.getLongList(this));
    }


    /** 查询单值 Double。 */
    default Double queryDouble() {
        return DBHolder.doDb(this, s->s.getDouble(this));
    }

    /** 查询 Double 列表（单列多行）。 */
    default List<Double> queryDoubleList() {
        return DBHolder.doDb(this, s->s.getDoubleList(this));
    }


    /** 查询单值 Integer。 */
    default Integer queryInt() {
        return DBHolder.doDb(this, s->s.getInt(this));
    }

    /** 查询 Integer 列表（单列多行）。 */
    default List<Integer> queryIntList() {
        return DBHolder.doDb(this, s->s.getIntList(this));
    }

    /**
     * 执行 {@code COUNT(*)} 查询，返回匹配记录数。
     * <pre>long n = ...count();</pre>
     */
    default long count() {
        return DBHolder.doDb(this, s->s.getCnt(this));
    }
}
