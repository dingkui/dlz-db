package com.dlz.db.option.point;

import com.dlz.db.option.point.context.FieldContext;
import com.dlz.db.option.point.context.FieldContribution;

/** UPDATE 及逻辑 DELETE 改写的字段贡献。 */
public interface UpdateFieldPoint extends OptionPoint {
    FieldContribution contributeUpdateFields(FieldContext context);
}
