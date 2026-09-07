package com.dlz.db.option;

import com.dlz.db.internal.mapper.name.IConvertorToFieldName;
import java.util.Objects;

/** 当前查询的结果列名转换规则，不参与 SQL 文本构建。 */
public final class ConvertOption implements DbOption {
    private static final long serialVersionUID = 1L;
    private final IConvertorToFieldName convertor;
    public ConvertOption(IConvertorToFieldName convertor) {
        this.convertor = Objects.requireNonNull(convertor, "转换器不能为空");
    }
    public IConvertorToFieldName getConvertor() { return convertor; }
    @Override public boolean supports(DbOperation operation) { return operation == DbOperation.SELECT; }
}