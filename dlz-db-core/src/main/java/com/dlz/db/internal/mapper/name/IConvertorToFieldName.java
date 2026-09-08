package com.dlz.db.internal.mapper.name;

/** 可作为查询 Option 保存；自定义转换器捕获的对象也需可序列化。 */
public interface IConvertorToFieldName extends java.io.Serializable {
	/**
	 * 数据库字段名转为bean字段名
	 * @param dbKey
	 	 */
	String toFieldName(String dbKey);
}
